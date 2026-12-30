import type { Ticket } from '../api/types'

/** How long after kick-off a ticket still admits; the server's EventSchedule.EVENT_LENGTH_MILLIS. */
const EVENT_LENGTH = 3 * 60 * 60_000

/** The address of a ticket, with its code showing. */
export const ticketPath = (ref: string) => `/tickets?${new URLSearchParams({ ticket: ref })}`

const isOver = (ticket: Ticket, now: number) => ticket.startsAtMillis > 0 && now >= ticket.startsAtMillis + EVENT_LENGTH

/** The next event first; what's cancelled or over, latest first. */
export function groupTickets(tickets: Ticket[], now: number) {
  const active = tickets.filter((t) => t.status === 'ACTIVE')
  return {
    upcoming: active.filter((t) => !isOver(t, now)).sort((a, b) => (a.startsAtMillis || Infinity) - (b.startsAtMillis || Infinity) || b.bookedAtMillis - a.bookedAtMillis),
    cancelled: tickets.filter((t) => t.status === 'CANCELLED').sort((a, b) => (b.cancelledAtMillis ?? 0) - (a.cancelledAtMillis ?? 0)),
    past: active.filter((t) => isOver(t, now)).sort((a, b) => b.startsAtMillis - a.startsAtMillis),
  }
}

/** Whether it can still be cancelled or sent on. The server decides; this only hides buttons that can't work. */
export const canChange = (ticket: Ticket, now: number) =>
  ticket.status === 'ACTIVE' && ticket.usedAtMillis === null && (ticket.startsAtMillis === 0 || now < ticket.startsAtMillis)

/** What's wrong with [to] as the person to send a ticket to, if anything. */
export function recipientProblem(to: string, me: { uid: string; email: string | null }, byEmail: boolean): string | undefined {
  if (!to) return byEmail ? 'Enter their email address.' : 'Enter their user ID.'
  // The server takes anything without an @ for a user ID, and a ticket sent to a mistyped one is lost.
  if (byEmail && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(to)) return 'That isn’t a complete email address.'
  if (to.toLowerCase() === (byEmail ? me.email : me.uid)?.toLowerCase()) return byEmail ? 'That’s your own email address.' : 'That’s your own user ID.'
  return undefined
}
