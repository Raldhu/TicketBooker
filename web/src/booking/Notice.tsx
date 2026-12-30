import { useEffect } from 'react'
import { useAppDispatch, useAppSelector } from '../store'
import { noticeShown } from './bookingSlice'

/** Something to know, once: a seat that was just taken, a hold that ran out. */
export function Notice() {
  const notice = useAppSelector((state) => state.booking.notice)
  const dispatch = useAppDispatch()
  useEffect(() => {
    if (!notice) return
    const timer = setTimeout(() => dispatch(noticeShown()), 8000)
    return () => clearTimeout(timer)
  }, [notice, dispatch])
  return (
    // Always on the page, so screen readers announce what appears in it.
    <div role="status" className="pointer-events-none absolute inset-x-4 top-24 z-20 flex justify-center lg:right-108">
      {notice && (
        <p className="pointer-events-auto flex items-center gap-4 rounded-2xl border border-outline bg-surface-high py-3 pr-3 pl-5 shadow-lg shadow-black/40">
          {notice.text}
          <button type="button" aria-label="Dismiss" onClick={() => dispatch(noticeShown())} className="grid size-8 shrink-0 place-items-center rounded-full hover:bg-white/10">✕</button>
        </p>
      )}
    </div>
  )
}
