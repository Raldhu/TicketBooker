import { useState, type FormEvent } from 'react'
import type { User } from '../account/accountSlice'
import { signInEnabled } from '../account/identity'
import { useCancelBookingMutation, useTransferTicketMutation } from '../api/bookingApi'
import { explain, failure } from '../api/failure'
import type { Ticket } from '../api/types'
import { Dialog } from '../components/Dialog'
import { Button, TextField } from '../components/ui'
import { recipientProblem } from './ticketList'

interface Props {
  ticket: Ticket
  onClose: () => void
  /** It worked; says what happened. */
  onDone: (text: string) => void
}

export function CancelDialog({ ticket, uid, onClose, onDone }: Props & { uid: string }) {
  const [cancel, { isLoading, error }] = useCancelBookingMutation()
  const one = ticket.seats.length === 1
  const card = ticket.paidWith ? ` to ${ticket.paidWith}` : ''

  async function confirm() {
    const { data } = await cancel({ ref: ticket.bookingRef, uid })
    if (data) onDone(`Booking ${ticket.bookingRef} is cancelled, and €${data.refundedAmount ?? data.totalPrice} was refunded${card}.`)
  }
  return (
    <Dialog title="Cancel this booking?" onClose={isLoading ? undefined : onClose}>
      <p>{ticket.eventTitle}, {one ? '1 seat' : `${ticket.seats.length} seats`}</p>
      <p className="mt-2 text-text-mid">
        €{ticket.totalPrice} goes back{card}, and {one ? 'the seat goes' : 'the seats go'} back on sale. This can’t be undone.
      </p>
      {error && <p role="alert" className="mt-4 text-coral">{explain(failure(error))}</p>}
      <div className="mt-6 flex flex-wrap gap-3">
        <Button look="danger" className="flex-1" disabled={isLoading} onClick={() => void confirm()}>{isLoading ? 'Cancelling…' : 'Cancel booking'}</Button>
        <Button look="outline" className="flex-1" disabled={isLoading} onClick={onClose}>Keep it</Button>
      </div>
    </Dialog>
  )
}

export function TransferDialog({ ticket, user, onClose, onDone }: Props & { user: User }) {
  const [transfer, { isLoading, error, reset }] = useTransferTicketMutation()
  const [typed, setTyped] = useState('')
  const [problem, setProblem] = useState<string>()

  async function send(e: FormEvent) {
    e.preventDefault()
    const to = typed.trim()
    const wrong = recipientProblem(to, user, signInEnabled)
    setProblem(wrong)
    if (wrong) return
    const { data } = await transfer({ ref: ticket.bookingRef, to, uid: user.uid })
    if (data) onDone(`Booking ${ticket.bookingRef} was sent to ${to}. It’s in their tickets now.`)
  }
  return (
    <Dialog title="Send this ticket to a friend" onClose={isLoading ? undefined : onClose}>
      <p className="text-text-mid">
        {ticket.seats.length > 1 && `All ${ticket.seats.length} seats go to them. `}
        It moves to their tickets, and your QR code stops working. Only they can send it back.
      </p>
      <form noValidate onSubmit={(e) => void send(e)} className="mt-5">
        <TextField
          label={signInEnabled ? 'The email they sign in to TicketBooker with' : 'Their user ID, shown on their tickets page'}
          type={signInEnabled ? 'email' : 'text'}
          autoComplete="off"
          autoFocus
          value={typed}
          onChange={(e) => {
            setTyped(e.target.value)
            setProblem(undefined)
            reset()
          }}
          error={problem ?? (error && explain(failure(error)))}
        />
        <div className="mt-6 flex flex-wrap gap-3">
          <Button type="submit" className="flex-1" disabled={isLoading}>{isLoading ? 'Sending…' : 'Send ticket'}</Button>
          <Button look="outline" className="flex-1" disabled={isLoading} onClick={onClose}>Keep it</Button>
        </div>
      </form>
    </Dialog>
  )
}
