import { useMemo, type ReactNode } from 'react'
import { Link } from 'react-router'
import type { FeedState } from '../api/seatFeed'
import type { SeatStatus, SeatStatuses } from '../api/seatStatus'
import { SEAT_COLORS } from '../scene/seatLooks'
import type { View } from '../scene/view'
import { standTitle, type Seat, type Stand, type Venue } from '../venue/layout'

interface Props {
  venue: Venue
  view: View
  statuses: SeatStatuses
  feed: FeedState
  highlightedStandId: string | undefined
  onHighlight: (standId: string | undefined) => void
  onOpenStand: (standId: string) => void
}

/** Details of what's on screen, and a way to reach every stand without the 3D view. */
export function VenuePanel(props: Props) {
  const { venue, view, statuses, feed, highlightedStandId, onOpenStand } = props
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
              <button onClick={() => onOpenStand(tapped.id)} className="mt-4 h-12 w-full rounded-full bg-electric font-bold text-night">View seats</button>
            </div>
          )}
          <StandList {...props} free={known} />
        </>
      )}
      {view.mode === 'stand' && (
        <>
          <StandSummary stand={view.stand} free={known?.get(view.stand.id)} />
          <Legend />
          <p className="text-sm text-text-mid">Pick a seat to see the view from it. Drag sideways to move along the stand, and scroll or pinch to zoom.</p>
        </>
      )}
      {view.mode === 'seat' && <SeatDetails stand={view.stand} seat={view.seat} status={known && (statuses[view.seat.id] ?? 'AVAILABLE')} />}
    </aside>
  )
}

function FeedStatus({ feed }: { feed: FeedState }) {
  const text: Record<FeedState, ReactNode> = {
    connecting: 'Loading seats…',
    live: 'Live: seats update as people book',
    reconnecting: 'Reconnecting… seats may be out of date',
    'signed-out': 'This server asks for sign-in, which the web app doesn’t have yet. Start it with --no-sign-in.',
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

function SeatDetails({ stand, seat, status }: { stand: Stand; seat: Seat; status: SeatStatus | undefined }) {
  const text: Record<SeatStatus, string> = {
    AVAILABLE: 'Available',
    HELD: 'Someone is checking out with this seat. It may free up soon.',
    BOOKED: 'Already booked',
    MY_HOLD: 'In your basket',
    YOURS: 'Booked by you',
  }
  return (
    <>
      <Title stand={stand} detail={`${tierName(stand)} · Row ${seat.row + 1} · Seat ${seat.number + 1}`} />
      {status && (
        <p className="flex items-center gap-2">
          <span className="size-2.5 shrink-0 rounded-sm" style={{ background: SEAT_COLORS[status] }} /> {text[status]}
        </p>
      )}
      <p className="text-sm text-text-mid">Drag to look around.</p>
      <Link to={`?${new URLSearchParams({ stand: stand.id })}`} className="font-semibold text-electric hover:underline">Choose another seat</Link>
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
