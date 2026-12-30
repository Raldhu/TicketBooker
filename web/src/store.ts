import { configureStore, type ThunkAction, type UnknownAction } from '@reduxjs/toolkit'
import { useDispatch, useSelector } from 'react-redux'
import { accountSlice } from './account/accountSlice'
import { bookingApi, feedSlice } from './api/bookingApi'
import { bookingSlice } from './booking/bookingSlice'

export const createStore = () => configureStore({
  reducer: {
    [bookingApi.reducerPath]: bookingApi.reducer,
    feed: feedSlice.reducer,
    account: accountSlice.reducer,
    booking: bookingSlice.reducer,
  },
  middleware: (defaults) =>
    // These development-only checks walk the whole state on every action; with 25,000 seats that's slow.
    defaults({ immutableCheck: false, serializableCheck: false }).concat(bookingApi.middleware),
})

export type Store = ReturnType<typeof createStore>
export type RootState = ReturnType<Store['getState']>
export type AppThunk<Result = void> = ThunkAction<Result, RootState, unknown, UnknownAction>

export const store: Store = createStore()
export const useAppSelector = useSelector.withTypes<RootState>()
export const useAppDispatch = useDispatch.withTypes<Store['dispatch']>()
