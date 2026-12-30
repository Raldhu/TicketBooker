import { QRCodeSVG } from 'qrcode.react'
import { Link } from 'react-router'
import { signInEnabled } from '../account/identity'
import type { Ticket } from '../api/types'
import { Button } from '../components/ui'
import { eventTimeLabel } from '../lib/eventTime'
import { canChange } from './ticketList'

interface Props {
  ticket: Ticket
  now: number
  /** Only an open ticket shows its code. */
  state: 'open' | 'closed' | 'cancelled' | 'past'
  onOpen?: () => void
  onChange?: (how: 'cancel' | 'transfer') => void
}

const clock = (millis: number) => new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit' }).format(millis)

export function TicketCard({ ticket, now, state, onOpen, onChange }: Props) {
  const finished = state === 'cancelled' || state === 'past'
  const { seats, transferredFrom: from } = ticket
  return (
    <li className={`rounded-3xl border border-outline bg-surface p-5 sm:p-6 ${finished ? 'text-text-mid' : ''}`}>
      <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 text-sm">
        <p className={finished ? '' : 'font-semibold text-gold'}>{ticket.startsAtMillis > 0 ? eventTimeLabel(ticket.startsAtMillis, now) : ticket.dateLabel}</p>
        <p className="text-text-mid">Booking {ticket.bookingRef}</p>
      </div>
      <h3 className="mt-1 text-xl font-bold">{ticket.eventTitle}</h3>
      <p className="mt-1 text-sm text-text-mid">{[ticket.venueName, ticket.eventSubtitle].filter(Boolean).join(' · ')}</p>

      <div className="mt-4 flex flex-col gap-6 sm:flex-row sm:items-start">
        {/* First on a phone, where it's what you came for. */}
        {state === 'open' && ticket.qr && (
          <figure className="mx-auto w-full max-w-72 shrink-0 sm:order-last sm:mx-0 sm:w-60">
            {/* Black on white with a white edge, whatever the theme: that's what scanners read. */}
            <QRCodeSVG value={ticket.qr} level="M" marginSize={4} title={`QR code for booking ${ticket.bookingRef}`} className="h-auto w-full rounded-2xl" />
            <figcaption className="mt-2 text-center text-sm text-text-mid">
              Show this at the gate. {seats.length === 1 ? 'It admits 1 person.' : `It admits all ${seats.length} people at once.`}
            </figcaption>
          </figure>
        )}
        <div className="min-w-0 flex-1">
          <ul className="divide-y divide-white/10">
            {seats.map((s) => (
              <li key={s.seatId} className="flex items-center justify-between gap-4 py-2 text-sm">
                <span>
                  <span className="block font-semibold">Row {s.row} · Seat {s.number}</span>
                  <span className="block text-text-mid">{s.standName}</span>
                </span>
                {finished ? `€${s.price}` : <Link to={`/book/${ticket.eventId}?${new URLSearchParams({ seat: s.seatId })}`} className="shrink-0 font-semibold text-electric hover:underline">See the view</Link>}
              </li>
            ))}
          </ul>
          <p className="mt-2 text-sm text-text-mid">€{ticket.totalPrice} paid{ticket.paidWith && ` with ${ticket.paidWith}`}</p>
          {/* A guest or a no-sign-in user has only an ID, which says nothing to a person. */}
          {from && <p className="mt-1 text-sm break-words text-text-mid">Sent to you by {signInEnabled && !from.includes('@') ? 'a guest' : from}</p>}
          {ticket.usedAtMillis && <p className="mt-2 font-semibold text-available">✓ Scanned in at {clock(ticket.usedAtMillis)}</p>}
          {state === 'cancelled' && <p className="mt-1 text-sm">€{ticket.refundedAmount ?? ticket.totalPrice} refunded</p>}
          {state === 'closed' && <Button look="outline" className="mt-4" onClick={onOpen}>Show QR code</Button>}
          {state === 'open' && onChange && canChange(ticket, now) && (
            <div className="mt-5 flex flex-wrap gap-3">
              <Button look="outline" onClick={() => onChange('transfer')}>Send to a friend</Button>
              <Button look="danger" onClick={() => onChange('cancel')}>Cancel and refund</Button>
            </div>
          )}
        </div>
      </div>
    </li>
  )
}
