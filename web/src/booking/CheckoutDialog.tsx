import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { Button, TextButton, TextField } from '../components/ui'
import { useAppDispatch, useAppSelector } from '../store'
import type { Venue } from '../venue/layout'
import { basketSeats, Countdown } from './Basket'
import { closeCheckout, payWithCard, ticketShown, verifyPayment, type Checkout } from './bookingSlice'
import { cardBrand, digits, TEST_CARDS } from './testCards'

/** Paying for the basket, then the confirmation. */
export function CheckoutDialog({ venue }: { venue: Venue }) {
  const { checkout, hold, ticket } = useAppSelector((state) => state.booking)
  const dispatch = useAppDispatch()

  if (ticket) {
    return (
      <Dialog title={ticket.seats.length === 1 ? 'Your seat is booked' : `Your ${ticket.seats.length} seats are booked`} onClose={() => dispatch(ticketShown())}>
        <p className="text-text-mid">Booking reference <strong className="text-text-high">{ticket.bookingRef}</strong></p>
        <ul className="my-4 divide-y divide-white/10">
          {ticket.seats.map((s) => <Line key={s.seatId} label={`Row ${s.row} · Seat ${s.number}`} detail={s.standName} price={s.price} />)}
        </ul>
        <p className="mb-5 text-text-mid">€{ticket.totalPrice} paid{ticket.paidWith && ` with ${ticket.paidWith}`} in test mode. Nothing was charged.</p>
        <Button className="w-full" onClick={() => dispatch(ticketShown())}>Done</Button>
      </Dialog>
    )
  }
  if (!checkout) return null

  const processing = checkout.step === 'processing'
  return (
    <Dialog title="Pay for your seats" badge="Test mode" onClose={processing ? undefined : () => dispatch(closeCheckout())}>
      <ul className="divide-y divide-white/10">
        {basketSeats(venue, hold?.seatIds ?? []).map((s) => <Line key={s.id} label={s.label} detail={s.stand.name} price={s.stand.price} />)}
      </ul>
      <p className="mt-2 flex items-baseline justify-between border-t border-white/10 pt-3 font-bold">
        Total <span className="text-2xl text-gold">{checkout.amount === undefined ? '…' : `€${checkout.amount}`}</span>
      </p>
      {hold && <p className="mb-5 text-sm text-text-mid">Seats held for <Countdown until={hold.expiresAt} /></p>}

      {checkout.step === 'starting' && <p role="status" className="py-8 text-center">Preparing checkout…</p>}
      {/* Kept while paying, so a declined card can be corrected rather than typed again. */}
      <div hidden={checkout.step !== 'card'}><CardForm checkout={checkout} /></div>
      {processing && <p role="status" className="py-8 text-center">Processing payment…</p>}
      {checkout.step === 'verify' && (
        <div className="rounded-2xl bg-surface-high p-4">
          <h3 className="font-bold">Verify this payment</h3>
          <p className="mt-1 mb-4 text-sm text-text-mid">
            {checkout.cardLabel ?? 'Your card'} needs an extra check. A real bank would ask you in its app or with a code. In test mode, you choose what happens.
          </p>
          <ErrorText text={checkout.error} />
          <div className="flex flex-wrap gap-3">
            <Button className="flex-1" onClick={() => void dispatch(verifyPayment(true))}>Approve payment</Button>
            <Button look="outline" className="flex-1" onClick={() => void dispatch(verifyPayment(false))}>Fail the check</Button>
          </div>
        </div>
      )}
      {!processing && <TextButton className="mt-5 w-full text-sm" onClick={() => dispatch(closeCheckout())}>Back to seats (your hold keeps running)</TextButton>}
    </Dialog>
  )
}

function CardForm({ checkout }: { checkout: Checkout }) {
  const dispatch = useAppDispatch()
  const [number, setNumber] = useState('')
  const [expiry, setExpiry] = useState('')
  const [cvc, setCvc] = useState('')
  const problem = (field: string) => (checkout.fieldError?.field === field ? checkout.fieldError.message : undefined)

  function submit(e: FormEvent) {
    e.preventDefault()
    void dispatch(payWithCard({ number, expiry, cvc }))
  }
  function fill(card: string) {
    setNumber(card)
    setExpiry(`12${String((new Date().getFullYear() + 2) % 100).padStart(2, '0')}`)
    setCvc('123')
  }
  // The browser mustn't offer a real, saved card: only test cards work here.
  const input = { inputMode: 'numeric', autoComplete: 'off' } as const
  return (
    <form onSubmit={submit} noValidate>
      <ErrorText text={checkout.error} />
      <TextField
        {...input}
        label={number ? `Card number (${cardBrand(number)})` : 'Card number'}
        value={number.replace(/(.{4})(?=.)/g, '$1 ')}
        onChange={(e) => setNumber(digits(e.target.value).slice(0, 19))}
        error={problem('number')}
      />
      <div className="mt-4 flex gap-4">
        <TextField
          {...input}
          className="flex-1"
          label="Expiry (MM/YY)"
          value={expiry.length > 2 ? `${expiry.slice(0, 2)}/${expiry.slice(2)}` : expiry}
          onChange={(e) => setExpiry(digits(e.target.value).slice(0, 4))}
          error={problem('expiry')}
        />
        <TextField {...input} className="flex-1" label="Security code" value={cvc} onChange={(e) => setCvc(digits(e.target.value).slice(0, 4))} error={problem('cvc')} />
      </div>
      <Button type="submit" look="gold" className="mt-5 w-full">Pay €{checkout.amount}</Button>

      <h3 className="mt-6 text-sm text-text-mid">Test cards: choose one to fill the form</h3>
      <ul className="mt-1">
        {TEST_CARDS.map((card) => (
          <li key={card.number}>
            <button type="button" onClick={() => fill(card.number)} className="flex w-full justify-between gap-3 rounded-lg px-2 py-2 text-left text-sm hover:bg-surface-high">
              <span className="tabular-nums">{card.number.replace(/(.{4})(?=.)/g, '$1 ')}</span>
              <span className="text-text-mid">{card.description}</span>
            </button>
          </li>
        ))}
      </ul>
      <p className="mt-2 text-sm text-text-mid">Nothing is ever charged. Real card numbers are refused.</p>
    </form>
  )
}

const ErrorText = ({ text }: { text: string | undefined }) =>
  text ? <p role="alert" className="mb-4 rounded-xl border border-coral bg-coral/15 p-3 text-sm">{text}</p> : null

function Line({ label, detail, price }: { label: string; detail: string; price: number }) {
  return (
    <li className="flex items-center justify-between gap-4 py-2 text-sm">
      <span>
        <span className="block font-semibold">{label}</span>
        <span className="block text-text-mid">{detail}</span>
      </span>
      €{price}
    </li>
  )
}

/** Without [onClose] it can't be closed for now. */
function Dialog({ title, badge, onClose, children }: { title: string; badge?: string; onClose?: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = ref.current
    dialog?.showModal()
    return () => dialog?.close()
  }, [])
  return (
    <dialog
      ref={ref}
      aria-labelledby="dialog-title"
      onCancel={(e) => {
        e.preventDefault() // the store decides whether it closes
        onClose?.()
      }}
      // Chrome closes on a second Esc whatever onCancel says; if it still belongs on screen, open it again.
      onClose={(e) => e.currentTarget.isConnected && e.currentTarget.showModal()}
      className="m-auto max-h-[92dvh] w-full max-w-md overflow-y-auto rounded-3xl border border-outline bg-surface p-6 text-text-high backdrop:bg-black/70"
    >
      <div className="mb-4 flex items-center justify-between gap-3">
        <h2 id="dialog-title" className="text-xl font-bold">{title}</h2>
        {badge && <span className="shrink-0 rounded-full bg-gold px-3 py-1 text-xs font-bold text-night">{badge}</span>}
      </div>
      {children}
    </dialog>
  )
}
