import { useState } from 'react'
import { Link } from 'react-router'
import { AccountMenu } from '../account/AccountMenu'
import { useEventsQuery } from '../api/bookingApi'
import type { EventDto } from '../api/types'
import { countdown, eventTimeLabel } from '../lib/eventTime'
import { useNow } from '../lib/useNow'

const matches = (event: EventDto, search: string) =>
  [event.title, event.subtitle, event.venueName, event.category].join(' ').toLowerCase().includes(search.trim().toLowerCase())

export function EventsPage() {
  const { data: events, isError, isLoading, refetch } = useEventsQuery()
  const [search, setSearch] = useState('')
  const now = useNow()
  const found = events?.filter((e) => matches(e, search)) ?? []

  return (
    <main className="mx-auto max-w-5xl px-5 py-10 sm:py-14">
      <title>TicketBooker: book stadium seats in 3D</title>
      <div className="flex items-center justify-between gap-6">
        <p className="flex items-center gap-2 text-sm font-semibold text-gold">
          <img src="/icon.png" alt="" className="size-7 rounded-lg" /> TicketBooker
        </p>
        <AccountMenu />
      </div>
      <header className="mt-6 flex flex-wrap items-end justify-between gap-6">
        <h1 className="text-3xl font-bold text-balance sm:text-4xl">See the pitch from your seat before you book</h1>
        <input
          type="search"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          aria-label="Search events"
          placeholder="Team, stadium or sport"
          className="h-12 w-full rounded-full border border-outline bg-surface px-5 placeholder:text-text-mid sm:w-72"
        />
      </header>

      {isLoading && <p role="status" className="mt-12 text-text-mid">Loading events…</p>}
      {isError && (
        <div role="alert" className="mt-12">
          <p>Can’t reach the booking server.</p>
          <button onClick={() => void refetch()} className="mt-2 font-semibold text-electric hover:underline">Try again</button>
        </div>
      )}
      {events && found.length === 0 && <p role="status" className="mt-12 text-text-mid">No events match “{search.trim()}”.</p>}

      <ul className="mt-10 grid gap-4 sm:grid-cols-2">
        {found.map((event) => <EventCard key={event.id} event={event} now={now} />)}
      </ul>
      <p className="mt-10 text-sm text-text-mid">Demo project: team and stadium names are placeholders, and nothing is ever charged.</p>
    </main>
  )
}

function EventCard({ event, now }: { event: EventDto; now: number }) {
  const soon = countdown(event.startsAtMillis, now)
  return (
    <li>
      <Link
        to={`/book/${event.id}`}
        className="flex h-full gap-5 rounded-3xl border border-outline bg-surface p-5 transition-colors hover:border-electric hover:bg-surface-high"
      >
        <Field cricket={event.category === 'Cricket'} />
        <div className="flex min-w-0 flex-1 flex-col">
          <p className="text-sm text-text-mid">{eventTimeLabel(event.startsAtMillis, now)}</p>
          <h2 className="mt-1 text-lg leading-snug font-bold">{event.title}</h2>
          <p className="mt-1 text-sm text-text-mid">{event.venueName} · {event.subtitle}</p>
          <p className="mt-auto flex items-baseline justify-between gap-3 pt-4 text-sm">
            <span className="text-text-mid">From <strong className="text-lg text-gold">€{event.fromPrice}</strong></span>
            {soon && <span className="font-semibold">{soon}</span>}
          </p>
        </div>
      </Link>
    </li>
  )
}

/** The field from above: a football pitch, or a cricket oval with its strip. */
function Field({ cricket }: { cricket: boolean }) {
  return (
    <svg viewBox="0 0 68 105" aria-hidden className="h-28 shrink-0" fill="none" stroke="#ffffffb3" strokeWidth="1.5">
      {cricket ? (
        <>
          <ellipse cx="34" cy="52.5" rx="33" ry="40" fill="#338B3E" />
          <ellipse cx="34" cy="52.5" rx="17" ry="22" strokeDasharray="3 3" />
          <rect x="31" y="42" width="6" height="21" fill="#C9A66B" stroke="none" />
        </>
      ) : (
        <>
          <rect x="1" y="1" width="66" height="103" rx="2" fill="#338B3E" />
          <path d="M1 52.5h66M14 1v16h40V1M14 104V88h40v16" />
          <circle cx="34" cy="52.5" r="9" />
        </>
      )}
    </svg>
  )
}
