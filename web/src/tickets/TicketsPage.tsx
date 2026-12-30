import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { AccountMenu } from '../account/AccountMenu'
import type { User } from '../account/accountSlice'
import { signInEnabled } from '../account/identity'
import { SignIn } from '../account/SignIn'
import { useTicketsQuery } from '../api/bookingApi'
import { explain, failure } from '../api/failure'
import type { Ticket } from '../api/types'
import { Message } from '../components/Message'
import { TextButton } from '../components/ui'
import { useNow } from '../lib/useNow'
import { useAppSelector } from '../store'
import { CancelDialog, TransferDialog } from './ChangeTicket'
import { TicketCard } from './TicketCard'
import { savedTickets, saveTickets } from './savedTickets'
import { groupTickets } from './ticketList'

export function TicketsPage() {
  const user = useAppSelector((state) => state.account.user)
  if (user === undefined) return <Message title="Loading…" />
  if (!user) return <SignIn title="Sign in to see your tickets" />
  return <Tickets key={user.uid} user={user} />
}

function Tickets({ user }: { user: User }) {
  // Asked again now and then, so a ticket a friend sends, or the gate scans, shows by itself.
  const { data, error, isLoading, refetch } = useTicketsQuery(user.uid, {
    refetchOnMountOrArgChange: true, refetchOnFocus: true, refetchOnReconnect: true, pollingInterval: 30_000, skipPollingIfUnfocused: true,
  })
  const [saved] = useState(() => savedTickets(user.uid))
  useEffect(() => {
    if (data) saveTickets(user.uid, data)
  }, [data, user.uid])
  const tickets = data ?? saved
  const now = useNow()
  const [params, setParams] = useSearchParams()
  const [changing, setChanging] = useState<{ ticket: Ticket; how: 'cancel' | 'transfer' }>()
  const [done, setDone] = useState<string>()
  const { upcoming, cancelled, past } = groupTickets(tickets ?? [], now)

  // One code at a time, so the gate can't scan the wrong one.
  const openRef = upcoming.find((t) => t.bookingRef === params.get('ticket'))?.bookingRef ?? upcoming[0]?.bookingRef
  const close = () => setChanging(undefined)
  const onDone = (text: string) => {
    close()
    setDone(text)
  }

  return (
    <main className="mx-auto max-w-3xl px-5 py-10 sm:py-14">
      <title>My tickets · TicketBooker</title>
      <div className="flex items-center justify-between gap-6">
        <Link to="/" className="flex items-center gap-2 text-sm font-semibold text-gold">
          <img src="/icon.png" alt="" className="size-7 rounded-lg" /> TicketBooker
        </Link>
        <AccountMenu />
      </div>
      <h1 className="mt-6 text-3xl font-bold sm:text-4xl">My tickets</h1>
      <Receiving user={user} />

      <div role="status">
        {done && (
          <p className="mt-6 flex items-center justify-between gap-4 rounded-2xl border border-outline bg-surface-high py-3 pr-3 pl-5">
            {done}
            <button type="button" aria-label="Dismiss" onClick={() => setDone(undefined)} className="grid size-8 shrink-0 place-items-center rounded-full hover:bg-white/10">✕</button>
          </p>
        )}
      </div>
      {error && (
        <div role="alert" className="mt-6 rounded-2xl border border-coral bg-coral/15 px-5 py-3">
          <p>{explain(failure(error))}{tickets && ' These are your tickets from the last time it answered.'}</p>
          <TextButton className="mt-1" onClick={() => void refetch()}>Try again</TextButton>
        </div>
      )}
      {isLoading && !tickets && <p role="status" className="mt-10 text-text-mid">Loading your tickets…</p>}
      {tickets?.length === 0 && (
        <div className="mt-10">
          <h2 className="text-xl font-bold">No tickets yet</h2>
          <p className="mt-2 text-text-mid">Seats you pay for show up here, with a QR code for the gate.</p>
          <Link to="/" className="mt-4 inline-block font-semibold text-electric hover:underline">Browse events</Link>
        </div>
      )}

      {upcoming.length > 0 && (
        <ul className="mt-8 grid gap-4">
          {upcoming.map((ticket) => (
            <TicketCard
              key={ticket.bookingRef}
              ticket={ticket}
              now={now}
              state={ticket.bookingRef === openRef ? 'open' : 'closed'}
              onOpen={() => setParams({ ticket: ticket.bookingRef }, { replace: true })}
              // Only with the server's word on it: a saved ticket may have changed since.
              onChange={!data || error ? undefined : (how) => {
                setDone(undefined)
                setChanging({ ticket, how })
              }}
            />
          ))}
        </ul>
      )}
      <Finished title="Cancelled" tickets={cancelled} state="cancelled" now={now} />
      <Finished title="Past events" tickets={past} state="past" now={now} />

      {changing?.how === 'cancel' && <CancelDialog ticket={changing.ticket} uid={user.uid} onClose={close} onDone={onDone} />}
      {changing?.how === 'transfer' && <TransferDialog ticket={changing.ticket} user={user} onClose={close} onDone={onDone} />}
    </main>
  )
}

function Finished({ title, tickets, state, now }: { title: string; tickets: Ticket[]; state: 'cancelled' | 'past'; now: number }) {
  if (tickets.length === 0) return null
  return (
    <section className="mt-10">
      <h2 className="text-xl font-bold">{title}</h2>
      <ul className="mt-4 grid gap-4">
        {tickets.map((ticket) => <TicketCard key={ticket.bookingRef} ticket={ticket} now={now} state={state} />)}
      </ul>
    </section>
  )
}

/** What a friend needs to send you a ticket. */
function Receiving({ user }: { user: User }) {
  const text = 'mt-2 text-text-mid'
  if (!signInEnabled) return <p className={text}>To get a ticket from a friend, give them your user ID: <strong className="text-text-high select-all">{user.uid}</strong></p>
  if (user.guest) return <p className={text}>You’re a guest, so these only show in this browser, and friends can’t send you tickets.</p>
  return <p className={text}>Friends can send you tickets at <strong className="break-words text-text-high">{user.email}</strong></p>
}
