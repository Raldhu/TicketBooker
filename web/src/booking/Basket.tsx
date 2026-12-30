import { useState } from 'react'
import { Link } from 'react-router'
import { Button, TextButton } from '../components/ui'
import { timeLeft } from '../lib/countdown'
import { useNow } from '../lib/useNow'
import { useAppDispatch, useAppSelector } from '../store'
import type { Venue } from '../venue/layout'
import { MAX_SEATS, openCheckout, releaseAll, removeSeat } from './bookingSlice'

/** The held seats as the page shows them. Prices come from the venue; the server sets the real total. */
export function basketSeats(venue: Venue, seatIds: string[]) {
  return seatIds.flatMap((id) => {
    const seat = venue.seatsById.get(id)
    const stand = seat && venue.standsById.get(seat.standId)
    return seat && stand ? [{ id, stand, label: `Row ${seat.row + 1} · Seat ${seat.number + 1}` }] : []
  })
}

export function Countdown({ until }: { until: number }) {
  const left = timeLeft(until, useNow(500))
  return <span className="tabular-nums">{left}</span>
}

/** What you're holding, how long for, and the way to pay. On a phone the list folds away. */
export function Basket({ venue }: { venue: Venue }) {
  const { hold, busy } = useAppSelector((state) => state.booking)
  const dispatch = useAppDispatch()
  const [open, setOpen] = useState(false)
  if (!hold) return null
  const seats = basketSeats(venue, hold.seatIds)
  const total = seats.reduce((sum, s) => sum + s.stand.price, 0)

  return (
    <section aria-label="Your basket" className="shrink-0 rounded-2xl border border-[#A855F7] bg-[#A855F7]/15 p-4">
      <div className="flex items-center justify-between gap-3">
        <div>
          <h2 className="font-bold">{seats.length} of {MAX_SEATS} seats held</h2>
          <p className="text-sm text-text-mid"><Countdown key={hold.id} until={hold.expiresAt} /> left to pay</p>
        </div>
        <TextButton className="text-sm lg:hidden" aria-expanded={open} onClick={() => setOpen(!open)}>{open ? 'Hide seats' : 'Show seats'}</TextButton>
      </div>
      <ul className={`mt-3 divide-y divide-white/10 lg:block ${open ? '' : 'hidden'}`}>
        {seats.map(({ id, stand, label }) => (
          <li key={id} className="flex items-center gap-3 py-2 text-sm">
            <Link to={`?${new URLSearchParams({ seat: id })}`} className="min-w-0 flex-1 hover:underline">
              <span className="block font-semibold">{label}</span>
              <span className="block truncate text-text-mid">{stand.name}</span>
            </Link>
            <span>€{stand.price}</span>
            <button type="button" disabled={busy} aria-label={`Remove ${label}`} onClick={() => void dispatch(removeSeat(id))} className="grid size-8 place-items-center rounded-full hover:bg-white/10 disabled:opacity-50">✕</button>
          </li>
        ))}
      </ul>
      <div className="mt-3 flex items-center gap-4">
        <Button look="gold" className="flex-1" disabled={busy} onClick={() => void dispatch(openCheckout())}>Pay €{total}</Button>
        <TextButton className="text-sm" disabled={busy} onClick={() => void dispatch(releaseAll())}>Release all</TextButton>
      </div>
    </section>
  )
}
