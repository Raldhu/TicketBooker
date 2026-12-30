import { beforeEach, expect, it, vi } from 'vitest'
import type { Ticket } from '../api/types'
import { forgetTickets, savedTickets, saveTickets } from './savedTickets'

const tickets = [{ bookingRef: 'TB-1' }] as Ticket[]

beforeEach(() => {
  const items = new Map<string, string>()
  vi.stubGlobal('localStorage', { getItem: (k: string) => items.get(k) ?? null, setItem: (k: string, v: string) => items.set(k, v), removeItem: (k: string) => items.delete(k) })
})

it('keeps tickets for the account they belong to, until it signs out', () => {
  expect(savedTickets('me')).toBeUndefined()
  saveTickets('me', tickets)
  expect(savedTickets('me')).toEqual(tickets)
  expect(savedTickets('someone else')).toBeUndefined()
  forgetTickets()
  expect(savedTickets('me')).toBeUndefined()
})

it('does without when the browser blocks storage, or what’s there is broken', () => {
  localStorage.setItem('ticketbooker.tickets', '{half')
  expect(savedTickets('me')).toBeUndefined()
  vi.stubGlobal('localStorage', undefined)
  expect(() => { saveTickets('me', tickets); forgetTickets() }).not.toThrow()
  expect(savedTickets('me')).toBeUndefined()
})
