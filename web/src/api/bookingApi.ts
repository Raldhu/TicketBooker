import { createSlice, type PayloadAction } from '@reduxjs/toolkit'
import { createApi, fetchBaseQuery } from '@reduxjs/toolkit/query/react'
import { addIdentity, socketHello } from '../account/identity'
import { followSeats, type FeedState } from './seatFeed'
import { applyFeedMessage, type SeatStatuses } from './seatStatus'
import type { EventDto, HoldResponse, PaymentIntent, PaymentResponse, VenueDto } from './types'

/** Whether each event's live seat feed is up. Kept apart from the seats, which stay on screen when it drops. */
export const feedSlice = createSlice({
  name: 'feed',
  initialState: {} as Record<string, FeedState>,
  reducers: {
    feedStateChanged(state, { payload }: PayloadAction<{ eventId: string; state: FeedState }>) {
      state[payload.eventId] = payload.state
    },
  },
})

/** Answered the same for everyone, so they needn't wait for sign-in. */
const PUBLIC = new Set(['events', 'event', 'venue'])
const id = encodeURIComponent

export const bookingApi = createApi({
  reducerPath: 'api',
  baseQuery: fetchBaseQuery({
    baseUrl: `${location.origin}/`,
    prepareHeaders: async (headers, { endpoint }) => {
      if (!PUBLIC.has(endpoint)) await addIdentity(headers)
    },
  }),
  endpoints: (build) => ({
    events: build.query<EventDto[], void>({ query: () => 'events' }),
    event: build.query<EventDto, string>({ query: (eventId) => `events/${id(eventId)}` }),
    venue: build.query<VenueDto, string>({ query: (venueId) => `venues/${id(venueId)}` }),

    /**
     * Every taken seat of an event as [uid] sees it, kept up to date over a WebSocket for as long as
     * a page shows it.
     */
    seats: build.query<SeatStatuses, { eventId: string; uid: string }>({
      queryFn: () => ({ data: {} }), // the feed starts with a full snapshot
      keepUnusedDataFor: 0,
      async onCacheEntryAdded({ eventId, uid }, { updateCachedData, cacheDataLoaded, cacheEntryRemoved, dispatch }) {
        try {
          await cacheDataLoaded
        } catch {
          return // left the page before it started
        }
        const stop = followSeats({
          url: `${location.origin.replace(/^http/, 'ws')}/events/${id(eventId)}/seats/live`,
          hello: socketHello,
          onMessage: (message) => updateCachedData((seats) => applyFeedMessage(seats, message, uid)),
          onState: (state) => dispatch(feedSlice.actions.feedStateChanged({ eventId, state })),
        })
        await cacheEntryRemoved
        stop()
      },
    }),

    // What booking/bookingSlice.ts asks for. Its state is the page's one copy, so nothing here is cached.
    activeHold: build.mutation<HoldResponse | null, string>({ query: (eventId) => `events/${id(eventId)}/holds/active` }),
    holdSeats: build.mutation<HoldResponse, { eventId: string; seatIds: string[] }>({
      query: ({ eventId, seatIds }) => ({ url: `events/${id(eventId)}/holds`, method: 'POST', body: { seatIds } }),
    }),
    releaseSeat: build.mutation<HoldResponse | null, { holdId: string; seatId: string }>({
      query: ({ holdId, seatId }) => ({ url: `holds/${id(holdId)}/seats/${id(seatId)}`, method: 'DELETE' }),
    }),
    releaseHold: build.mutation<null, string>({ query: (holdId) => ({ url: `holds/${id(holdId)}`, method: 'DELETE' }) }),
    startPayment: build.mutation<PaymentIntent, string>({ query: (holdId) => ({ url: `holds/${id(holdId)}/payments`, method: 'POST' }) }),
    confirmPayment: build.mutation<PaymentResponse, { paymentId: string; cardToken: string }>({
      query: ({ paymentId, cardToken }) => ({ url: `payments/${id(paymentId)}/confirm`, method: 'POST', body: { cardToken } }),
    }),
    authenticatePayment: build.mutation<PaymentResponse, { paymentId: string; approve: boolean }>({
      query: ({ paymentId, approve }) => ({ url: `payments/${id(paymentId)}/authenticate`, method: 'POST', body: { approve } }),
    }),
  }),
})

export const { useEventsQuery, useEventQuery, useVenueQuery, useSeatsQuery } = bookingApi
