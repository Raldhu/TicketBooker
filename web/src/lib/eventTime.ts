/** How event times read, in the reader's own time zone with the zone named (as EventTime.kt does). */

const MINUTE = 60_000
const HOUR = 60 * MINUTE

function zoneName(date: Date, timeZone: string | undefined): string {
  const zone = timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone
  // Browsers have no short English name for India and print "GMT+5:30".
  if (zone === 'Asia/Kolkata' || zone === 'Asia/Calcutta') return 'IST'
  return new Intl.DateTimeFormat('en-GB', { timeZone, timeZoneName: 'short' }).formatToParts(date).find((p) => p.type === 'timeZoneName')?.value ?? ''
}

/** Days since 1970 of the calendar date it is in [timeZone]. */
function calendarDay(date: Date, timeZone: string | undefined): number {
  const [y, m, d] = new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(date).split('-').map(Number)
  return Date.UTC(y!, m! - 1, d) / (24 * HOUR)
}

/** "Today · 21:00 IST", "Tomorrow · 18:30 IST" or "Sat, 19 Dec · 20:00 IST". */
export function eventTimeLabel(startsAt: number, now: number, timeZone?: string): string {
  const start = new Date(startsAt)
  const days = calendarDay(start, timeZone) - calendarDay(new Date(now), timeZone)
  const part = (options: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en-GB', { timeZone, ...options }).format(start)
  const day = days === 0 ? 'Today' : days === 1 ? 'Tomorrow'
    // In two parts: whether there's a comma after the weekday depends on the browser.
    : `${part({ weekday: 'short' })}, ${part({ day: 'numeric', month: 'short' })}`
  const time = part({ hour: '2-digit', minute: '2-digit' })
  return `${day} · ${time} ${zoneName(start, timeZone)}`
}

/** "Starts in 8h 42m", "Starts in 42m", "Live now", or undefined when it's over a day away, or over. */
export function countdown(startsAt: number, now: number): string | undefined {
  const left = startsAt - now
  if (left <= 0) return -left < 3 * HOUR ? 'Live now' : undefined
  if (left < HOUR) return `Starts in ${Math.ceil(left / MINUTE)}m`
  if (left < 24 * HOUR) return `Starts in ${Math.floor(left / HOUR)}h ${Math.floor((left % HOUR) / MINUTE)}m`
  return undefined
}
