import { configureStore } from '@reduxjs/toolkit'
import { useSelector } from 'react-redux'
import { bookingApi, feedSlice } from './api/bookingApi'

export const store = configureStore({
  reducer: { [bookingApi.reducerPath]: bookingApi.reducer, feed: feedSlice.reducer },
  middleware: (defaults) =>
    // These development-only checks walk the whole state on every action; with 25,000 seats that's slow.
    defaults({ immutableCheck: false, serializableCheck: false }).concat(bookingApi.middleware),
})

export type RootState = ReturnType<typeof store.getState>
export const useAppSelector = useSelector.withTypes<RootState>()
