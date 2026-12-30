import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { followSeats, type FeedState } from './seatFeed'
import { applyFeedMessage, type SeatStatuses } from './seatStatus'
import type { SeatFeedMessage } from './types'

class FakeSocket {
  sent: string[] = []
  closed = false
  readyState = 1
  onopen?: () => void
  onmessage?: (e: { data: string }) => void
  onclose?: (e: { code: number }) => void
  send(data: string) { this.sent.push(data) }
  close() { this.closed = true }
  receive(message: SeatFeedMessage) { this.onmessage?.({ data: JSON.stringify(message) }) }
}

let sockets: FakeSocket[]
let states: FeedState[]
let messages: SeatFeedMessage[]
const start = () => followSeats({
  url: 'ws://test', hello: () => Promise.resolve({ userId: 'me' }),
  onMessage: (m) => messages.push(m), onState: (s) => states.push(s),
  createSocket: () => { const s = new FakeSocket(); sockets.push(s); return s as unknown as WebSocket },
})

beforeEach(() => { vi.useFakeTimers(); vi.stubGlobal('WebSocket', { OPEN: 1 }); sockets = []; states = []; messages = [] })
afterEach(() => { vi.useRealTimers() })

it('says who it is, then goes live with the snapshot', async () => {
  start()
  sockets[0]!.onopen!()
  await vi.advanceTimersByTimeAsync(0)
  expect(sockets[0]!.sent).toEqual(['{"userId":"me"}'])
  sockets[0]!.receive({ type: 'snapshot', claims: {} })
  expect(states).toEqual(['connecting', 'live'])
  expect(messages).toHaveLength(1)
})

it('reconnects after a drop, waiting longer each time until it works again', () => {
  start()
  sockets[0]!.onclose!({ code: 1006 })
  vi.advanceTimersByTime(1000)
  expect(sockets).toHaveLength(2)
  sockets[1]!.onclose!({ code: 1006 })
  vi.advanceTimersByTime(1999)
  expect(sockets).toHaveLength(2)
  vi.advanceTimersByTime(1)
  expect(sockets).toHaveLength(3)
  sockets[2]!.receive({ type: 'snapshot', claims: {} })
  sockets[2]!.onclose!({ code: 1006 })
  vi.advanceTimersByTime(1000)
  expect(sockets).toHaveLength(4)
  expect(states).toEqual(['connecting', 'reconnecting', 'reconnecting', 'live', 'reconnecting'])
})

it('gives up when the server refuses the sign-in', () => {
  start()
  sockets[0]!.onclose!({ code: 1008 })
  vi.advanceTimersByTime(60_000)
  expect(sockets).toHaveLength(1)
  expect(states.at(-1)).toBe('signed-out')
})

it('stops for good when the page is left', () => {
  const stop = start()
  sockets[0]!.onclose!({ code: 1006 })
  stop()
  vi.advanceTimersByTime(60_000)
  expect(sockets).toHaveLength(1)
})

it('turns claims into what the user sees', () => {
  const claim = (state: 'HELD' | 'BOOKED', userId: string) => ({ state, userId, holdId: null })
  let seats: SeatStatuses = { old: 'BOOKED' }
  seats = applyFeedMessage(seats, { type: 'snapshot', claims: { a: claim('HELD', 'other'), b: claim('BOOKED', 'me'), c: claim('HELD', 'me') } }, 'me')
  expect(seats).toEqual({ a: 'HELD', b: 'YOURS', c: 'MY_HOLD' })
  seats = applyFeedMessage(seats, { type: 'delta', changes: { a: null, d: claim('BOOKED', 'other') } }, 'me')
  expect(seats).toEqual({ b: 'YOURS', c: 'MY_HOLD', d: 'BOOKED' })
})
