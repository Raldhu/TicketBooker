import { useEffect, useState } from 'react'

/** The current time, updated every [period] milliseconds so countdowns move. */
export function useNow(period = 30_000): number {
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), period)
    return () => clearInterval(timer)
  }, [period])
  return now
}
