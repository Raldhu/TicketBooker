import { expect, it } from 'vitest'
import type { Ticket } from '../api/types'
import { canChange, groupTickets, recipientProblem, ticketPath } from './ticketList'

const NOW = Date.UTC(2026, 11, 19, 12)
const HOUR = 3_600_000
const ticket = (bookingRef: string, more: Partial<Ticket> = {}): Ticket => ({
  bookingRef, eventId: 'ev', eventTitle: '', eventSubtitle: '', dateLabel: '', venueName: '', seats: [], totalPrice: 85, bookedAtMillis: 0, paidWith: null,
  startsAtMillis: NOW + HOUR, status: 'ACTIVE', usedAtMillis: null, cancelledAtMillis: null, refundedAmount: null, transferredFrom: null, qr: 'TB1|…', ...more,
})
const refs = (tickets: Ticket[]) => tickets.map((t) => t.bookingRef)

it('puts the next event first, and what’s cancelled or over apart', () => {
  const groups = groupTickets([
    ticket('undated', { startsAtMillis: 0 }), ticket('later', { startsAtMillis: NOW + 5 * HOUR }), ticket('next'),
    ticket('long ago', { startsAtMillis: NOW - 90 * HOUR }), ticket('just over', { startsAtMillis: NOW - 3 * HOUR }), ticket('playing', { startsAtMillis: NOW - 3 * HOUR + 1 }),
    ticket('cancelled first', { status: 'CANCELLED', cancelledAtMillis: 1 }), ticket('cancelled last', { status: 'CANCELLED', cancelledAtMillis: 2, startsAtMillis: NOW - 90 * HOUR }),
  ], NOW)
  expect(refs(groups.upcoming)).toEqual(['playing', 'next', 'later', 'undated'])
  expect(refs(groups.past)).toEqual(['just over', 'long ago'])
  expect(refs(groups.cancelled)).toEqual(['cancelled last', 'cancelled first'])
})

it('allows changes until kick-off, or until the gate scans it', () => {
  expect(canChange(ticket('a'), NOW)).toBe(true)
  expect(canChange(ticket('a', { startsAtMillis: 0 }), NOW)).toBe(true)
  expect(canChange(ticket('a', { startsAtMillis: NOW }), NOW)).toBe(false)
  expect(canChange(ticket('a', { usedAtMillis: NOW - 1 }), NOW)).toBe(false)
  expect(canChange(ticket('a', { status: 'CANCELLED' }), NOW)).toBe(false)
})

it('only sends to a whole email address that isn’t yours', () => {
  const me = { uid: 'uid-1', email: 'me@example.com' }
  expect(recipientProblem('friend@example.com', me, true)).toBeUndefined()
  for (const bad of ['', 'friend', 'friend@example', 'a friend@example.com']) expect(recipientProblem(bad, me, true), bad).toBeDefined()
  expect(recipientProblem('Me@Example.com', me, true)).toMatch('your own')
  expect(recipientProblem('friend@example.com', { uid: 'guest', email: null }, true)).toBeUndefined()
})

it('takes a user ID when there’s no sign-in', () => {
  const me = { uid: 'web-1', email: null }
  expect(recipientProblem('web-2', me, false)).toBeUndefined()
  expect(recipientProblem('web-1', me, false)).toMatch('your own')
})

it('links to a ticket', () => expect(ticketPath('TB-1217-18')).toBe('/tickets?ticket=TB-1217-18'))
