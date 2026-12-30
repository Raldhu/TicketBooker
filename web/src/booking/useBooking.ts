import { useEffect } from 'react'
import type { FeedState } from '../api/seatFeed'
import type { SeatStatuses } from '../api/seatStatus'
import { useAppDispatch, useAppSelector } from '../store'
import { enterEvent, holdTimedOut, syncHold } from './bookingSlice'

/** Keeps the basket right while an event is on screen: its countdown, and changes made elsewhere. */
export function useBooking(eventId: string, seats: SeatStatuses, feed: FeedState | undefined) {
  const dispatch = useAppDispatch()
  const { hold, busy } = useAppSelector((state) => state.booking)

  useEffect(() => {
    void dispatch(enterEvent(eventId))
  }, [dispatch, eventId])

  const holdId = hold?.id
  const expiresAt = hold?.expiresAt
  useEffect(() => {
    if (!holdId || !expiresAt) return
    const timer = setTimeout(() => dispatch(holdTimedOut(holdId)), Math.max(0, expiresAt - Date.now()))
    return () => clearTimeout(timer)
  }, [dispatch, holdId, expiresAt])

  // The live seats should show exactly the basket as ours. After a click they trail it for a moment,
  // so only a difference that lasts is worth asking the server about.
  const inFeed = Object.keys(seats).filter((seat) => seats[seat] === 'MY_HOLD').sort().join()
  const inBasket = [...(hold?.seatIds ?? [])].sort().join()
  const paid = Boolean(hold?.seatIds.every((seat) => seats[seat] === 'YOURS'))
  useEffect(() => {
    if (feed !== 'live' || busy || inFeed === inBasket) return
    const timer = setTimeout(() => void dispatch(syncHold(paid)), 1000)
    return () => clearTimeout(timer)
  }, [dispatch, feed, busy, inFeed, inBasket, paid])
}
