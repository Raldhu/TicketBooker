import { expect, it } from 'vitest'
import { countdown, eventTimeLabel } from './eventTime'

const at = (iso: string) => Date.parse(iso)
const now = at('2026-12-18T10:00:00Z')

it('names the day in the reader’s time zone', () => {
  expect(eventTimeLabel(at('2026-12-18T15:30:00Z'), now, 'Asia/Kolkata')).toBe('Today · 21:00 IST')
  expect(eventTimeLabel(at('2026-12-19T13:00:00Z'), now, 'Asia/Kolkata')).toBe('Tomorrow · 18:30 IST')
  expect(eventTimeLabel(at('2026-12-20T20:00:00Z'), now, 'Europe/London')).toBe('Sun, 20 Dec · 20:00 GMT')
  // 23:00 in London is already tomorrow in India.
  expect(eventTimeLabel(at('2026-12-18T23:00:00Z'), now, 'Europe/London')).toBe('Today · 23:00 GMT')
  expect(eventTimeLabel(at('2026-12-18T23:00:00Z'), now, 'Asia/Kolkata')).toBe('Tomorrow · 04:30 IST')
})

it('counts down on the day', () => {
  expect(countdown(now + 8 * 3_600_000 + 42 * 60_000, now)).toBe('Starts in 8h 42m')
  expect(countdown(now + 41.5 * 60_000, now)).toBe('Starts in 42m')
  expect(countdown(now - 60_000, now)).toBe('Live now')
  expect(countdown(now + 30 * 3_600_000, now)).toBeUndefined()
  expect(countdown(now - 4 * 3_600_000, now)).toBeUndefined()
})
