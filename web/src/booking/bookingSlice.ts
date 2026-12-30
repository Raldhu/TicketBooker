import { createSlice, type PayloadAction } from '@reduxjs/toolkit'
import { bookingApi } from '../api/bookingApi'
import type { ErrorResponse, HoldResponse, PaymentResponse, Ticket } from '../api/types'
import type { AppThunk } from '../store'
import { checkCard, type CardField } from './testCards'

export const MAX_SEATS = 6

/** The seats you're holding: one deadline, paid for together. */
export interface Hold {
  id: string
  seatIds: string[]
  /** By this computer's clock. */
  expiresAt: number
}

export interface Checkout {
  /** card: waiting for a card. verify: the card's issuer wants you to approve (3-D Secure). */
  step: 'starting' | 'card' | 'processing' | 'verify'
  paymentId?: string
  /** Set by the server. */
  amount?: number
  cardLabel?: string
  /** Why the last attempt didn't go through. */
  error?: string
  fieldError?: { field: CardField; message: string }
}

interface BookingState {
  eventId: string | null
  hold: Hold | null
  /** A call that changes the basket is on its way. */
  busy: boolean
  checkout: Checkout | null
  /** Just bought: shown until it's dismissed. */
  ticket: Ticket | null
  /** Something to tell the user once. The number makes the same text count as new. */
  notice: { text: string; id: number } | null
}

const initialState: BookingState = { eventId: null, hold: null, busy: false, checkout: null, ticket: null, notice: null }

/** Booking for the event on screen, with the rules of the Android app's VenueViewModel. */
export const bookingSlice = createSlice({
  name: 'booking',
  initialState,
  reducers: {
    entered: (_, { payload }: PayloadAction<string>) => ({ ...initialState, eventId: payload }),
    busyChanged(state, { payload }: PayloadAction<boolean>) {
      state.busy = payload
    },
    holdChanged(state, { payload }: PayloadAction<Hold | null>) {
      state.hold = payload
    },
    /** The hold is gone. A payment on its way gets the final word from the server, so it stays open. */
    holdEnded(state) {
      state.hold = null
      if (state.checkout?.step !== 'processing') state.checkout = null
    },
    checkoutChanged(state, { payload }: PayloadAction<Checkout | null>) {
      state.checkout = payload
    },
    booked(state, { payload }: PayloadAction<Ticket>) {
      state.hold = null
      state.checkout = null
      state.ticket = payload
    },
    ticketShown(state) {
      state.ticket = null
    },
    noticed(state, { payload }: PayloadAction<string>) {
      state.notice = { text: payload, id: (state.notice?.id ?? 0) + 1 }
    },
    noticeShown(state) {
      state.notice = null
    },
  },
})

const { entered, busyChanged, holdChanged, holdEnded, checkoutChanged, booked, noticed } = bookingSlice.actions
export const { ticketShown, noticeShown } = bookingSlice.actions

const { activeHold, holdSeats, releaseSeat, releaseHold, startPayment, confirmPayment, authenticatePayment } = bookingApi.endpoints

const toHold = (response: HoldResponse | null | undefined): Hold | null =>
  response ? { id: response.hold.id, seatIds: response.hold.seatIds, expiresAt: Date.now() + response.expiresInMillis } : null

const seatCount = (n: number) => (n === 1 ? 'your seat' : `your ${n} seats`)

interface Failure {
  /** The HTTP status; 0 when the server couldn't be reached. */
  status: number
  body?: Partial<ErrorResponse>
}

function failure(error: unknown): Failure {
  const { status, data } = error as { status?: unknown; data?: unknown }
  return typeof status === 'number' ? { status, body: (data ?? undefined) as Failure['body'] } : { status: 0 }
}

function explain({ status, body }: Failure): string {
  if (status === 0 || status >= 502) return 'Can’t reach the booking server. Check your connection and try again.'
  if (status === 401) return 'The server didn’t accept your sign-in. Sign out, then sign in again.'
  return body?.message ?? 'That didn’t work. Try again.'
}

/** Runs [action] with the page marked busy, unless something else already is. */
const whileBusy = (action: AppThunk<Promise<void>>): AppThunk<Promise<void>> => async (dispatch, getState) => {
  const { busy, eventId } = getState().booking
  if (busy) return
  dispatch(busyChanged(true))
  try {
    await dispatch(action)
  } finally {
    if (getState().booking.eventId === eventId) dispatch(busyChanged(false))
  }
}

/** Opens an event's page. Seats held earlier, here or on a phone, are picked back up. */
export const enterEvent = (eventId: string): AppThunk<Promise<void>> => async (dispatch, getState) => {
  dispatch(entered(eventId))
  const { data } = await dispatch(activeHold.initiate(eventId, { track: false }))
  const { booking } = getState()
  if (data && booking.eventId === eventId && !booking.hold && !booking.busy) dispatch(holdChanged(toHold(data)))
}

/** Adds seats to the basket, all or none. Resolves to whether that worked. */
export const addSeats = (seatIds: string[]): AppThunk<Promise<boolean>> => async (dispatch, getState) => {
  const { eventId, hold, busy } = getState().booking
  const fresh = seatIds.filter((seat) => !hold?.seatIds.includes(seat))
  if (!eventId || busy || fresh.length === 0) return false
  if ((hold?.seatIds.length ?? 0) + fresh.length > MAX_SEATS) {
    dispatch(noticed(`You can book up to ${MAX_SEATS} seats at once.`))
    return false
  }
  let held = false
  await dispatch(whileBusy(async (dispatch, getState) => {
    const { data, error } = await dispatch(holdSeats.initiate({ eventId, seatIds: fresh }, { track: false }))
    if (getState().booking.eventId !== eventId) return // moved on to another event
    if (data) {
      dispatch(holdChanged(toHold(data)))
      held = true
      return
    }
    const failed = failure(error)
    const lost = failed.body?.seatIds?.length ?? 0
    dispatch(noticed(
      failed.body?.code === 'SEAT_UNAVAILABLE'
        ? fresh.length === 1 ? 'Someone else just took this seat.' : `Someone else just took ${lost} of those seats. Try again.`
        : explain(failed),
    ))
  }))
  return held
}

export const removeSeat = (seatId: string): AppThunk<Promise<void>> => whileBusy(async (dispatch, getState) => {
  const { hold } = getState().booking
  if (!hold?.seatIds.includes(seatId)) return
  const { data, error } = await dispatch(releaseSeat.initiate({ holdId: hold.id, seatId }, { track: false }))
  if (getState().booking.hold?.id !== hold.id) return
  if (error) dispatch(noticed(explain(failure(error))))
  else dispatch(holdChanged(toHold(data))) // null: that was the last one
})

export const releaseAll = (): AppThunk<Promise<void>> => whileBusy(async (dispatch, getState) => {
  const { hold } = getState().booking
  if (!hold) return
  const { error } = await dispatch(releaseHold.initiate(hold.id, { track: false }))
  if (getState().booking.hold?.id !== hold.id) return
  if (error) dispatch(noticed(explain(failure(error))))
  else dispatch(holdEnded())
})

/** The countdown reached zero. */
export const holdTimedOut = (holdId: string): AppThunk => (dispatch, getState) => {
  const { hold, checkout } = getState().booking
  if (hold?.id !== holdId) return
  dispatch(holdEnded())
  // A payment on its way may still have made it; its answer says which.
  if (checkout?.step !== 'processing') dispatch(noticed(`Your hold on ${seatCount(hold.seatIds.length)} expired.`))
}

/**
 * The live seats and the basket disagree: seats were added, paid for or lost somewhere else, say in
 * the Android app. The server knows. [paid]: the live seats show the whole basket as sold to you.
 */
export const syncHold = (paid: boolean): AppThunk<Promise<void>> => async (dispatch, getState) => {
  const { eventId, hold: before } = getState().booking
  if (!eventId) return
  const { data, error } = await dispatch(activeHold.initiate(eventId, { track: false }))
  const { booking } = getState()
  // If the basket changed meanwhile, this answer is old.
  if (error || booking.busy || booking.eventId !== eventId || booking.hold !== before) return
  if (data) {
    dispatch(holdChanged(toHold(data)))
  } else if (before) {
    dispatch(holdEnded())
    dispatch(noticed(paid ? 'Your payment went through: these seats are booked.' : `Your hold on ${seatCount(before.seatIds.length)} expired.`))
  }
}

// ---- Checkout (test payments) ----

const NOT_CHARGED = 'You weren’t charged.'

/** Starts a payment for the basket; the server sets the price. */
export const openCheckout = (): AppThunk<Promise<void>> => whileBusy(async (dispatch, getState) => {
  const { hold } = getState().booking
  if (!hold) return
  dispatch(checkoutChanged({ step: 'starting' }))
  const { data, error } = await dispatch(startPayment.initiate(hold.id, { track: false }))
  if (!getState().booking.checkout) return // closed, or the hold ran out
  if (data) return void dispatch(checkoutChanged({ step: 'card', paymentId: data.id, amount: data.amount }))
  dispatch(checkoutChanged(null))
  const failed = failure(error)
  if (failed.status === 410) dispatch(holdEnded())
  dispatch(noticed(failed.status === 410 ? `Your hold expired before checkout. ${NOT_CHARGED}` : explain(failed)))
})

export const closeCheckout = (): AppThunk => (dispatch, getState) => {
  if (getState().booking.checkout?.step !== 'processing') dispatch(checkoutChanged(null))
}

export const payWithCard = (card: Record<CardField, string>): AppThunk<Promise<void>> => async (dispatch, getState) => {
  const { checkout } = getState().booking
  if (checkout?.step !== 'card' || !checkout.paymentId) return
  const check = checkCard(card, new Date())
  if (!check.ok) return void dispatch(checkoutChanged({ ...checkout, error: undefined, fieldError: check }))
  const request = { paymentId: checkout.paymentId, cardToken: check.token }
  await dispatch(settle(checkout, (dispatch) => dispatch(confirmPayment.initiate(request, { track: false }))))
}

/** Answers the card's verification step. */
export const verifyPayment = (approve: boolean): AppThunk<Promise<void>> => async (dispatch, getState) => {
  const { checkout } = getState().booking
  if (checkout?.step !== 'verify' || !checkout.paymentId) return
  const request = { paymentId: checkout.paymentId, approve }
  await dispatch(settle(checkout, (dispatch) => dispatch(authenticatePayment.initiate(request, { track: false }))))
}

const settle = (checkout: Checkout, send: AppThunk<Promise<{ data?: PaymentResponse; error?: unknown }>>): AppThunk<Promise<void>> =>
  whileBusy(async (dispatch, getState) => {
    const { eventId } = getState().booking
    const retry: Checkout = { ...checkout, error: undefined, fieldError: undefined }
    dispatch(checkoutChanged({ ...retry, step: 'processing' }))
    const { data, error } = await dispatch(send)
    if (getState().booking.eventId !== eventId) return
    if (data) {
      const { payment, ticket } = data
      if (ticket) return void dispatch(booked(ticket))
      return void dispatch(checkoutChanged(
        payment.status === 'REQUIRES_ACTION'
          ? { ...retry, step: 'verify', cardLabel: payment.cardLabel ?? undefined }
          : { ...retry, step: 'card', error: payment.failureMessage ?? 'The payment didn’t go through. Try another card.' },
      ))
    }
    const failed = failure(error)
    if (failed.status === 410) {
      dispatch(checkoutChanged(null))
      dispatch(holdEnded())
      dispatch(noticed(`Your hold expired before the payment went through. ${NOT_CHARGED}`))
    } else if (failed.status === 409) {
      dispatch(checkoutChanged(null))
      dispatch(noticed(`Your seats changed during checkout. ${NOT_CHARGED} Check your basket and pay again.`))
    } else if (getState().booking.hold) {
      // The same payment is sent again on a retry, and the server only ever charges it once.
      dispatch(checkoutChanged({ ...retry, step: checkout.step, error: 'Can’t reach the payment server. Try again; you won’t be charged twice.' }))
    } else {
      dispatch(checkoutChanged(null))
      dispatch(noticed('Lost the connection while paying, and your hold has ended. Check whether your seats turned blue before booking again.'))
    }
  })
