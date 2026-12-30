import { createSlice, type PayloadAction } from '@reduxjs/toolkit'
import { createApi, fetchBaseQuery } from '@reduxjs/toolkit/query/react'
import { currentUserId, socketHello } from './identity'
import { followSeats, type FeedState } from './seatFeed'
import { applyFeedMessage, type SeatStatuses } from './seatStatus'
import type { EventDto, VenueDto } from './types'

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

export const bookingApi = createApi({
  reducerPath: 'api',
  baseQuery: fetchBaseQuery({ baseUrl: '/' }),
  endpoints: (build) => ({
    events: build.query<EventDto[], void>({ query: () => 'events' }),
    event: build.query<EventDto, string>({ query: (id) => `events/${encodeURIComponent(id)}` }),
    venue: build.query<VenueDto, string>({ query: (id) => `venues/${encodeURIComponent(id)}` }),

    /** Every taken seat of an event, kept up to date over a WebSocket for as long as a page shows it. */
    seats: build.query<SeatStatuses, string>({
      queryFn: () => ({ data: {} }), // the feed starts with a full snapshot
      keepUnusedDataFor: 0,
      async onCacheEntryAdded(eventId, { updateCachedData, cacheDataLoaded, cacheEntryRemoved, dispatch }) {
        try {
          await cacheDataLoaded
        } catch {
          return // left the page before it started
        }
        const stop = followSeats({
          url: `${location.origin.replace(/^http/, 'ws')}/events/${encodeURIComponent(eventId)}/seats/live`,
          hello: socketHello,
          onMessage: (message) => updateCachedData((seats) => applyFeedMessage(seats, message, currentUserId())),
          onState: (state) => dispatch(feedSlice.actions.feedStateChanged({ eventId, state })),
        })
        await cacheEntryRemoved
        stop()
      },
    }),
  }),
})

export const { useEventsQuery, useEventQuery, useVenueQuery, useSeatsQuery } = bookingApi
