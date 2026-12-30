import { useMemo, useState } from 'react'
import { Link } from 'react-router'
import { signInEnabled } from '../account/identity'
import type { FeedState } from '../api/seatFeed'
import type { SeatStatus, SeatStatuses } from '../api/seatStatus'
import { Basket } from '../booking/Basket'
import { addSeats, MAX_SEATS, removeSeat } from '../booking/bookingSlice'
import { Button } from '../components/ui'
import { SEAT_COLORS } from '../scene/seatLooks'
import type { View } from '../scene/view'
import { useAppDispatch, useAppSelector } from '../store'
import { standTitle, type Seat, type Stand, type Venue } from '../venue/layout'
import { bestTogether } from '../venue/seatFinder'

interface Props {
  venue: Venue
  view: View
  statuses: SeatStatuses
  feed: FeedState
  highlightedStandId: string | undefined
  onHighlight: (standId: string | undefined) => void
  onOpenStand: (standId: string) => void
  onOpenSeat: (seatId: string) => void
}

/** Details of what's on screen, and a way to reach every stand without the 3D view. */
export function VenuePanel(props: Props) {
  const { venue, view, statuses, feed, highlightedStandId, onOpenStand, onOpenSeat } = props
  const free = useMemo(() => {
    const counts = new Map(venue.stands.map((s) => [s.id, s.seats.length]))
    for (const seatId of Object.keys(statuses)) {
      const stand = venue.seatsById.get(seatId)?.standId
      if (stand) counts.set(stand, counts.get(stand)! - 1)
    }
    return counts
  }, [venue, statuses])
  // Until the first snapshot arrives, every seat would look free.
  const known = feed === 'live' || feed === 'reconnecting' ? free : undefined
  const tapped = venue.standsById.get(highlightedStandId ?? '')

  return (
    <aside className="absolute inset-x-0 bottom-0 flex h-[42dvh] flex-col gap-4 overflow-y-auto border-t border-outline bg-surface p-5 lg:top-0 lg:left-auto lg:h-auto lg:w-104 lg:border-t-0 lg:border-l lg:p-7">
      <FeedStatus feed={feed} />
      {view.mode === 'overview' && (
        <>
          {/* A finger can't hover, so the first tap on a stand shows it here and the button opens it. */}
          {tapped && (
            <div className="pointer-fine:hidden">
              <StandSummary stand={tapped} free={known?.get(tapped.id)} />
              <Button className="mt-4 w-full" onClick={() => onOpenStand(tapped.id)}>View seats</Button>
            </div>
          )}
          <StandList {...props} free={known} />
        </>
      )}
      {view.mode === 'stand' && (
        <>
          <StandSummary stand={view.stand} free={known?.get(view.stand.id)} />
          {known && <FindTogether stand={view.stand} statuses={statuses} onFound={onOpenSeat} />}
          <Legend />
          <p className="text-sm text-text-mid">Or pick a seat yourself to see the view from it. Drag sideways to move along the stand, and scroll or pinch to zoom.</p>
        </>
      )}
      {view.mode === 'seat' && <SeatDetails stand={view.stand} seat={view.seat} status={known && (statuses[view.seat.id] ?? 'AVAILABLE')} />}
      <Basket venue={venue} />
    </aside>
  )
}

function FeedStatus({ feed }: { feed: FeedState }) {
  const text: Record<FeedState, string> = {
    connecting: 'Loading seats…',
    live: 'Live: seats update as people book',
    reconnecting: 'Reconnecting… seats may be out of date',
    'signed-out': signInEnabled
      ? 'The server didn’t accept your sign-in. Check that it uses the same Firebase project as this site.'
      : 'This server asks for sign-in, but this site has no Firebase settings. web/README.md explains both ways to run it.',
  }
  const color = { connecting: 'bg-text-mid', live: 'bg-[#22C55E]', reconnecting: 'bg-[#F59E0B]', 'signed-out': 'bg-[#EF4444]' }[feed]
  return (
    <p role="status" className="flex items-center gap-2 text-sm text-text-mid">
      <span className={`size-2 shrink-0 rounded-full ${color}`} /> {text[feed]}
    </p>
  )
}

function StandList({ venue, free, highlightedStandId, onHighlight, onOpenStand }: Omit<Props, 'free'> & { free: Map<string, number> | undefined }) {
  return (
    <>
      <h2 className="text-xl font-bold">Choose a stand</h2>
      <ul className="-mx-3 min-h-40 flex-1 overflow-y-auto">
        {venue.stands.map((stand) => {
          const left = free?.get(stand.id)
          return (
            <li key={stand.id}>
              <button
                onClick={() => onOpenStand(stand.id)}
                onPointerEnter={(e) => e.pointerType === 'mouse' && onHighlight(stand.id)}
                onPointerLeave={(e) => e.pointerType === 'mouse' && onHighlight(undefined)}
                className={`flex w-full items-center justify-between gap-4 rounded-xl px-3 py-2.5 text-left hover:bg-surface-high ${stand.id === highlightedStandId ? 'bg-surface-high' : ''}`}
              >
                <span>
                  <span className="block font-semibold">{stand.name}</span>
                  <span className="block text-sm text-text-mid tabular-nums">{left === undefined ? '…' : left === 0 ? 'Sold out' : `${left} seats left`}</span>
                </span>
                <span className="font-bold text-gold">€{stand.price}</span>
              </button>
            </li>
          )
        })}
      </ul>
    </>
  )
}

function Title({ stand, detail }: { stand: Stand; detail: string }) {
  return (
    <div className="flex items-start justify-between gap-4">
      <div>
        <h2 className="text-xl font-bold">{standTitle(stand)}</h2>
        <p className="text-sm text-text-mid">{detail}</p>
      </div>
      <p className="text-right">
        <span className="block text-2xl font-bold text-gold">€{stand.price}</span>
        <span className="text-xs text-text-mid">per ticket</span>
      </p>
    </div>
  )
}

const tierName = (stand: Stand) => (stand.tier === 0 ? 'Lower tier' : 'Upper tier')

function StandSummary({ stand, free }: { stand: Stand; free: number | undefined }) {
  const total = stand.seats.length
  const share = (free ?? 0) / total
  const color = share < 0.15 ? SEAT_COLORS.BOOKED : share < 0.4 ? SEAT_COLORS.HELD : SEAT_COLORS.AVAILABLE
  return (
    <div>
      <Title stand={stand} detail={tierName(stand)} />
      <div className="mt-4 h-1.5 overflow-hidden rounded-full bg-white/10">
        <div className="h-full rounded-full" style={{ width: `${share * 100}%`, background: color }} />
      </div>
      <p className="mt-2 text-sm text-text-mid tabular-nums">
        {free === undefined ? 'Counting seats…' : free === 0 ? 'Sold out' : `${free} of ${total} seats available`}
      </p>
    </div>
  )
}

/** Finds seats side by side, holds them and shows the view from the middle one. */
function FindTogether({ stand, statuses, onFound }: { stand: Stand; statuses: SeatStatuses; onFound: (seatId: string) => void }) {
  const { hold, busy } = useAppSelector((state) => state.booking)
  const dispatch = useAppDispatch()
  const [wanted, setWanted] = useState(2)
  const room = MAX_SEATS - (hold?.seatIds.length ?? 0)
  if (room === 0) return <p className="text-text-mid">Your basket is full.</p>
  const count = Math.min(wanted, room)
  const seats = bestTogether(stand, statuses, count)

  async function find() {
    if (seats && (await dispatch(addSeats(seats.map((s) => s.id))))) onFound(seats[Math.floor((seats.length - 1) / 2)]!.id)
  }
  const step = 'grid size-11 place-items-center rounded-full text-xl hover:bg-white/10 disabled:opacity-40'
  return (
    <div>
      <div className="flex gap-3">
        <div role="group" aria-label="Number of seats" className="flex h-12 items-center rounded-full border border-white/25">
          <button type="button" aria-label="Fewer seats" disabled={count <= 1} onClick={() => setWanted(count - 1)} className={step}>−</button>
          <span aria-live="polite" className="w-5 text-center font-bold">{count}</span>
          <button type="button" aria-label="More seats" disabled={count >= room} onClick={() => setWanted(count + 1)} className={step}>+</button>
        </div>
        <Button className="flex-1" disabled={busy || !seats} onClick={() => void find()}>{count === 1 ? 'Hold the best seat' : `Hold ${count} together`}</Button>
      </div>
      {!seats && <p className="mt-2 text-sm text-text-mid">{count === 1 ? 'No seats left here.' : `No ${count} seats together left here. Try fewer, or another stand.`}</p>}
    </div>
  )
}

function SeatDetails({ stand, seat, status }: { stand: Stand; seat: Seat; status: SeatStatus | undefined }) {
  const { hold, busy } = useAppSelector((state) => state.booking)
  const dispatch = useAppDispatch()
  const held = hold?.seatIds.length ?? 0
  // The basket knows a moment before the live seats do.
  const inBasket = hold?.seatIds.includes(seat.id)
  const shown = inBasket ? 'MY_HOLD' : status === 'MY_HOLD' && !hold ? 'AVAILABLE' : status
  const text: Record<SeatStatus, string> = {
    AVAILABLE: held === 0 ? 'Available. Holding it keeps it yours while you pay.' : 'Available',
    HELD: 'Someone is checking out with this seat. It may free up soon.',
    BOOKED: 'Already booked',
    MY_HOLD: 'In your basket',
    YOURS: 'Booked by you',
  }
  return (
    <>
      <Title stand={stand} detail={`${tierName(stand)} · Row ${seat.row + 1} · Seat ${seat.number + 1}`} />
      {shown && (
        <p className="flex items-center gap-2">
          <span className="size-2.5 shrink-0 rounded-sm" style={{ background: SEAT_COLORS[shown] }} /> {text[shown]}
        </p>
      )}
      {shown === 'AVAILABLE' && (held < MAX_SEATS
        ? <Button className="shrink-0" disabled={busy} onClick={() => void dispatch(addSeats([seat.id]))}>{held === 0 ? 'Hold this seat' : 'Add this seat'}</Button>
        : <p className="text-text-mid">Your basket is full.</p>)}
      {shown === 'YOURS' && <Link to="/tickets" className="font-semibold text-electric hover:underline">Show my tickets</Link>}
      {inBasket && <Button look="outline" className="shrink-0" disabled={busy} onClick={() => void dispatch(removeSeat(seat.id))}>Remove from basket</Button>}
      <p className="text-sm text-text-mid">
        Drag to look around, or <Link to={`?${new URLSearchParams({ stand: stand.id })}`} className="font-semibold text-electric hover:underline">choose another seat</Link>.
      </p>
    </>
  )
}

function Legend() {
  const items: [SeatStatus, string][] = [['AVAILABLE', 'Available'], ['HELD', 'Held'], ['BOOKED', 'Booked'], ['MY_HOLD', 'Your hold'], ['YOURS', 'Yours']]
  return (
    <ul className="flex flex-wrap gap-x-4 gap-y-1.5 text-sm text-text-mid">
      {items.map(([status, label]) => (
        <li key={status} className="flex items-center gap-1.5">
          <span className="size-2.5 rounded-sm" style={{ background: SEAT_COLORS[status] }} /> {label}
        </li>
      ))}
    </ul>
  )
}
