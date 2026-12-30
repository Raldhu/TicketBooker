/** "1:43" until [until]. Rounds up, so it only shows 0:00 once time is really up. */
export function timeLeft(until: number, now: number): string {
  const seconds = Math.ceil(Math.max(0, until - now) / 1000)
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
}
