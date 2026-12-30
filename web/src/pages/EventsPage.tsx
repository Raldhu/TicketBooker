import { useState } from 'react'
import { AccountMenu } from '../account/AccountMenu'
import { useEventsQuery } from '../api/bookingApi'
import { matchesSearch } from '../lib/search'
import { useNow } from '../lib/useNow'
import { EventPoster } from './EventPoster'

export function EventsPage() {
  const { data: events, isError, isLoading, refetch } = useEventsQuery()
  const [search, setSearch] = useState('')
  const now = useNow()
  const found = events?.filter((e) => matchesSearch(e, search)) ?? []

  return (
    <main className="mx-auto max-w-6xl px-5 py-6 sm:py-10">
      <title>TicketBooker: book stadium seats in 3D</title>
      <div className="flex items-center justify-between gap-6">
        <p className="flex items-center gap-2 text-sm font-semibold text-gold">
          <img src="/icon.png" alt="" className="size-8 rounded-lg" /> TicketBooker
        </p>
        <AccountMenu />
      </div>
      <header className="mt-8 flex flex-wrap items-end justify-between gap-5 sm:mt-10">
        <div>
          <h1 className="text-4xl font-bold sm:text-5xl">Upcoming events</h1>
          <p className="mt-2 text-text-mid sm:text-lg">Pick an event, then choose your seat in 3D.</p>
        </div>
        <input
          type="search"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          aria-label="Search events"
          placeholder="Search teams or venues"
          className="h-12 w-full rounded-full border border-outline bg-surface px-5 placeholder:text-text-mid sm:w-72"
        />
      </header>

      {isError && (
        <div role="alert" className="mt-12">
          <p>Can’t reach the booking server.</p>
          <button onClick={() => void refetch()} className="mt-2 font-semibold text-electric hover:underline">Try again</button>
        </div>
      )}
      {events && found.length === 0 && <p role="status" className="mt-12 text-text-mid">No events match “{search.trim()}”.</p>}

      {isLoading && <p role="status" className="sr-only">Loading events…</p>}
      <ul className="mt-8 grid gap-5 sm:grid-cols-2 lg:grid-cols-3">
        {isLoading && [0, 1, 2, 3].map((i) => <li key={i} className="h-64 rounded-[28px] bg-surface-high motion-safe:animate-pulse" />)}
        {found.map((event, i) => <EventPoster key={event.id} event={event} index={events!.indexOf(event)} large={i % 4 === 0 || i % 4 === 3} now={now} />)}
      </ul>
      <p className="mt-10 text-sm text-text-mid">Demo project: team and stadium names are placeholders, and nothing is ever charged.</p>
    </main>
  )
}
