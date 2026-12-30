import { beforeEach, expect, it, vi } from 'vitest'

vi.hoisted(() => { (globalThis as { location?: unknown }).location = { origin: 'http://test' } })

import { createStore, type Store } from '../store'
import { addSeats, closeCheckout, enterEvent, holdTimedOut, openCheckout, payWithCard, releaseAll, removeSeat, syncHold, verifyPayment } from './bookingSlice'

/** Answers in order; each test says what the server replies. "offline" fails like a dropped connection. */
type Reply = [status: number, body?: unknown] | 'offline'
let replies: Reply[]
let calls: string[]
let store: Store
const state = () => store.getState().booking

const hold = (...seatIds: string[]) => ({ hold: { id: 'H-1', eventId: 'ev', seatIds, userId: 'me', expiresAtMillis: 0 }, expiresInMillis: 60_000 })
const payment = (status: string, more = {}) => ({ id: 'pay-1', holdId: 'H-1', amount: 170, seatIds: ['a', 'b'], status, cardLabel: null, failureMessage: null, ...more })
const ticket = { bookingRef: 'TB-1', eventId: 'ev', seats: [], totalPrice: 170, paidWith: 'Visa •••• 4242' }
const card = { number: '4242424242424242', expiry: '12/99', cvc: '123' }

beforeEach(() => {
  replies = []
  calls = []
  vi.stubGlobal('fetch', async (request: Request) => {
    const body = await request.text()
    calls.push(`${request.method} ${new URL(request.url).pathname}${body && ` ${body}`}`)
    const reply = replies.shift()
    if (!reply) throw new Error('Unexpected call: ' + calls.at(-1))
    if (reply === 'offline') throw new TypeError('Failed to fetch')
    return new Response(reply[1] === undefined ? null : JSON.stringify(reply[1]), { status: reply[0] })
  })
  store = createStore()
})

/** On the event's page, holding [seatIds]. */
async function holding(...seatIds: string[]) {
  replies.push([200, hold(...seatIds)])
  await store.dispatch(enterEvent('ev'))
}
async function atCheckout() {
  await holding('a', 'b')
  replies.push([201, payment('REQUIRES_PAYMENT')])
  await store.dispatch(openCheckout())
}

it('picks up seats held earlier', async () => {
  await holding('a')
  expect(state().hold?.seatIds).toEqual(['a'])
  expect(state().hold!.expiresAt - Date.now()).toBeGreaterThan(59_000)
})

it('starts empty when nothing is held', async () => {
  replies.push([204])
  await store.dispatch(enterEvent('ev'))
  expect(state().hold).toBeNull()
})

it('adds only new seats, up to six', async () => {
  await holding('a', 'b')
  replies.push([201, hold('a', 'b', 'c')])
  expect(await store.dispatch(addSeats(['b', 'c']))).toBe(true)
  expect(calls.at(-1)).toBe('POST /events/ev/holds {"seatIds":["c"]}')
  expect(await store.dispatch(addSeats(['d', 'e', 'f', 'g']))).toBe(false)
  expect(state().notice?.text).toBe('You can book up to 6 seats at once.')
  expect(calls).toHaveLength(2)
})

it('says so when someone else was faster', async () => {
  await holding('a')
  replies.push([409, { code: 'SEAT_UNAVAILABLE', message: '', seatIds: ['c'] }])
  expect(await store.dispatch(addSeats(['c']))).toBe(false)
  expect(state()).toMatchObject({ busy: false, hold: { seatIds: ['a'] }, notice: { text: 'Someone else just took this seat.' } })
})

it('ignores a second click while the first is on its way', async () => {
  await holding('a')
  replies.push([201, hold('a', 'b')])
  const results = await Promise.all([store.dispatch(addSeats(['b'])), store.dispatch(addSeats(['b']))])
  expect(results).toEqual([true, false])
})

it('takes seats out one by one, or all at once', async () => {
  await holding('a', 'b')
  replies.push([200, hold('a')], [204])
  await store.dispatch(removeSeat('b'))
  expect(state().hold?.seatIds).toEqual(['a'])
  await store.dispatch(removeSeat('a'))
  expect(state().hold).toBeNull()

  await holding('a', 'b')
  replies.push([204])
  await store.dispatch(releaseAll())
  expect(state().hold).toBeNull()
})

it('keeps the basket when the server can’t be reached', async () => {
  await holding('a')
  replies.push('offline')
  await store.dispatch(releaseAll())
  expect(state()).toMatchObject({ busy: false, hold: { seatIds: ['a'] } })
  expect(state().notice?.text).toContain('Can’t reach the booking server')
})

it('ends the hold, and checkout with it, when time runs out', async () => {
  await atCheckout()
  store.dispatch(holdTimedOut('H-1'))
  expect(state()).toMatchObject({ hold: null, checkout: null, notice: { text: 'Your hold on your 2 seats expired.' } })
})

it('books the seats when the payment succeeds', async () => {
  await atCheckout()
  expect(state().checkout).toMatchObject({ step: 'card', amount: 170 })
  replies.push([200, { payment: payment('SUCCEEDED'), ticket }])
  await store.dispatch(payWithCard(card))
  expect(calls.at(-1)).toBe('POST /payments/pay-1/confirm {"cardToken":"tok_test_approve_visa_4242"}')
  expect(calls.join()).not.toContain('4242424242424242')
  expect(state()).toMatchObject({ hold: null, checkout: null, ticket: { bookingRef: 'TB-1' } })
})

it('checks the card before sending anything', async () => {
  await atCheckout()
  await store.dispatch(payWithCard({ ...card, cvc: '1' }))
  expect(state().checkout).toMatchObject({ step: 'card', fieldError: { field: 'cvc' } })
  expect(calls).toHaveLength(2)
})

it('lets you try another card after a decline', async () => {
  await atCheckout()
  replies.push([200, { payment: payment('FAILED', { failureMessage: 'Your card was declined.' }), ticket: null }])
  await store.dispatch(payWithCard(card))
  expect(state()).toMatchObject({ hold: { id: 'H-1' }, checkout: { step: 'card', error: 'Your card was declined.' } })
})

it('asks to verify when the card wants it', async () => {
  await atCheckout()
  replies.push([200, { payment: payment('REQUIRES_ACTION', { cardLabel: 'Visa •••• 3220' }), ticket: null }], [200, { payment: payment('SUCCEEDED'), ticket }])
  await store.dispatch(payWithCard({ ...card, number: '4000000000003220' }))
  expect(state().checkout).toMatchObject({ step: 'verify', cardLabel: 'Visa •••• 3220' })
  await store.dispatch(verifyPayment(true))
  expect(calls.at(-1)).toBe('POST /payments/pay-1/authenticate {"approve":true}')
  expect(state().ticket).not.toBeNull()
})

it('retries the same payment after losing the connection', async () => {
  await atCheckout()
  replies.push('offline', [200, { payment: payment('SUCCEEDED'), ticket }])
  await store.dispatch(payWithCard(card))
  expect(state().checkout).toMatchObject({ step: 'card', paymentId: 'pay-1', error: expect.stringContaining('won’t be charged twice') })
  await store.dispatch(payWithCard(card))
  expect(state().ticket).not.toBeNull()
})

it('doesn’t charge when the hold expired or the basket changed', async () => {
  await atCheckout()
  replies.push([409, { code: 'BASKET_CHANGED', message: '' }])
  await store.dispatch(payWithCard(card))
  expect(state()).toMatchObject({ checkout: null, hold: { id: 'H-1' } })

  await atCheckout()
  replies.push([410, { code: 'HOLD_EXPIRED', message: '' }])
  await store.dispatch(payWithCard(card))
  expect(state()).toMatchObject({ checkout: null, hold: null })
  expect(state().notice?.text).toContain('You weren’t charged')
})

it('can’t be closed, or timed out, in the middle of a payment', async () => {
  await atCheckout()
  replies.push([200, { payment: payment('SUCCEEDED'), ticket }])
  const paying = store.dispatch(payWithCard(card))
  store.dispatch(closeCheckout())
  store.dispatch(holdTimedOut('H-1'))
  expect(state()).toMatchObject({ checkout: { step: 'processing' }, notice: null })
  await paying
  expect(state().ticket).not.toBeNull()
})

it('follows changes made on another device', async () => {
  await holding('a')
  replies.push([200, hold('a', 'b')])
  await store.dispatch(syncHold(false))
  expect(state().hold?.seatIds).toEqual(['a', 'b'])
  replies.push([204])
  await store.dispatch(syncHold(true))
  expect(state()).toMatchObject({ hold: null, notice: { text: 'Your payment went through: these seats are booked.' } })
  await holding('a')
  replies.push([204])
  await store.dispatch(syncHold(false))
  expect(state()).toMatchObject({ hold: null, notice: { text: 'Your hold on your seat expired.' } })
})
