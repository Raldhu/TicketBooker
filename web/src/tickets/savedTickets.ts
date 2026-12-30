import type { Ticket } from '../api/types'

/**
 * The last tickets the server listed, kept in this browser so they open at a gate with no signal. Only
 * one account's, and gone when it signs out. As in the Android app's TicketStore, the server's next
 * answer replaces them, so a ticket sent to someone else doesn't linger.
 */
const KEY = 'ticketbooker.tickets'

export function saveTickets(uid: string, tickets: Ticket[]) {
  try {
    localStorage.setItem(KEY, JSON.stringify({ uid, tickets }))
  } catch {
    // Storage can be blocked or full; the tickets are still on screen.
  }
}

export function savedTickets(uid: string): Ticket[] | undefined {
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) ?? 'null') as { uid: string; tickets: Ticket[] } | null
    return saved?.uid === uid ? saved.tickets : undefined
  } catch {
    return undefined
  }
}

export function forgetTickets() {
  try {
    localStorage.removeItem(KEY)
  } catch {
    // As above.
  }
}
