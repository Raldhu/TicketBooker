import { useMemo, useState } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router'
import { SignIn } from '../account/SignIn'
import { useEventQuery, useSeatsQuery, useVenueQuery } from '../api/bookingApi'
import type { SeatStatuses } from '../api/seatStatus'
import type { EventDto } from '../api/types'
import { CheckoutDialog } from '../booking/CheckoutDialog'
import { Notice } from '../booking/Notice'
import { useBooking } from '../booking/useBooking'
import { ErrorBoundary } from '../components/ErrorBoundary'
import { Message } from '../components/Message'
import { eventTimeLabel } from '../lib/eventTime'
import { useNow } from '../lib/useNow'
import { Stadium } from '../scene/Stadium'
import { viewFromParams, type View } from '../scene/view'
import { useAppSelector } from '../store'
import { buildVenue, type Venue } from '../venue/layout'
import { VenuePanel } from './VenuePanel'

const ALL_EVENTS = { to: '/', label: 'See all events' }
const NO_SEATS: SeatStatuses = {}

export function VenuePage() {
  const { eventId = '' } = useParams()
  const event = useEventQuery(eventId)
  const layout = useVenueQuery(event.data?.venueId ?? '', { skip: !event.data })
  const venue = useMemo(() => layout.data && buildVenue(layout.data), [layout.data])
  const user = useAppSelector((state) => state.account.user)

  if (event.error && 'status' in event.error && event.error.status === 404) {
    return <Message title="This event isn’t on sale" action={ALL_EVENTS}>It may have finished, or the link may be mistyped.</Message>
  }
  if (event.isError || layout.isError) {
    return <Message title="Can’t reach the booking server" action={ALL_EVENTS}>Check that it’s running, then reload this page.</Message>
  }
  if (user === null) return <SignIn />
  if (!event.data || !venue || !user) return <Message title="Loading the stadium…" />
  // The key starts afresh for another event, or another person.
  return <VenueView key={`${event.data.id} ${user.uid}`} event={event.data} venue={venue} uid={user.uid} />
}

function VenueView({ event, venue, uid }: { event: EventDto; venue: Venue; uid: string }) {
  const [params] = useSearchParams()
  const navigate = useNavigate()
  const view = useMemo(() => viewFromParams(venue, params), [venue, params])
  const { data: statuses = NO_SEATS } = useSeatsQuery({ eventId: event.id, uid })
  const feed = useAppSelector((state) => state.feed[event.id])
  const [highlighted, setHighlighted] = useState<string>()
  useBooking(event.id, statuses, feed)

  const openSeat = (id: string) => void navigate({ search: `?${new URLSearchParams({ seat: id })}` })
  const openStand = (id: string) => {
    setHighlighted(undefined)
    void navigate({ search: `?${new URLSearchParams({ stand: id })}` })
  }

  return (
    <main className="fixed inset-0 overflow-hidden">
      <title>{`${event.title} · TicketBooker`}</title>
      {/* The panel sits beside the stadium on wide screens and below it on phones, never on top of it. */}
      <div className="absolute inset-x-0 top-0 bottom-[42dvh] lg:right-104 lg:bottom-0">
        <ErrorBoundary fallback={<Message title="The 3D view couldn’t start">It needs WebGL, which this browser has turned off or doesn’t support. You can still choose and book seats in the list.</Message>}>
          <Stadium
            venue={venue}
            view={view}
            statuses={statuses}
            highlightedStandId={highlighted}
            onHoverStand={(stand) => setHighlighted(stand?.id)}
            onPickStand={(stand, touch) => (stand && !touch ? openStand(stand.id) : setHighlighted(stand?.id))}
            onPickSeat={(seat) => openSeat(seat.id)}
          />
        </ErrorBoundary>
      </div>

      <Header event={event} venue={venue} view={view} />
      <VenuePanel
        venue={venue}
        view={view}
        statuses={statuses}
        feed={feed ?? 'connecting'}
        highlightedStandId={highlighted}
        onHighlight={setHighlighted}
        onOpenStand={openStand}
        onOpenSeat={openSeat}
      />
      <Notice />
      <CheckoutDialog venue={venue} />
    </main>
  )
}

function Header({ event, venue, view }: { event: EventDto; venue: Venue; view: View }) {
  const now = useNow()
  const back = view.mode === 'overview' ? { to: '/', label: 'Back to events' }
    : view.mode === 'stand' ? { to: '?', label: 'Back to the whole stadium' }
    : { to: `?${new URLSearchParams({ stand: view.stand.id })}`, label: 'Back to the stand' }
  const where = view.mode === 'overview' ? `${venue.name} · ${eventTimeLabel(event.startsAtMillis, now)}`
    : view.mode === 'stand' ? view.stand.name : 'View from this seat'
  return (
    <header className="pointer-events-none absolute inset-x-0 top-0 flex items-center gap-4 bg-linear-to-b from-black/75 to-transparent p-4 pb-12 lg:right-104">
      <Link to={back.to} aria-label={back.label} className="pointer-events-auto grid size-11 shrink-0 place-items-center rounded-full border border-white/15 bg-glass text-xl hover:border-electric">←</Link>
      <div className="min-w-0">
        <h1 className="truncate font-bold">{event.title}</h1>
        <p className="truncate text-sm text-text-mid">{where}</p>
        {venue.attribution && <p className="truncate text-xs text-text-mid">{venue.attribution}</p>}
      </div>
    </header>
  )
}
