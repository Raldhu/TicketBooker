import { expect, it } from 'vitest'
import type { SeatStatuses } from '../api/seatStatus'
import type { VenueDto } from '../api/types'
import fixture from './__fixtures__/seats.json'
import { buildVenue } from './layout'
import { bestTogether } from './seatFinder'

const venue = buildVenue(fixture[0]!.venue as unknown as VenueDto)
const stand = venue.standsById.get('main-lower')!
const taken = (keep: (row: number, number: number) => boolean): SeatStatuses =>
  Object.fromEntries(stand.seats.filter((s) => !keep(s.row, s.number)).map((s) => [s.id, 'BOOKED' as const]))

it('picks seats side by side near the middle', () => {
  const seats = bestTogether(stand, {}, 4)!
  expect(new Set(seats.map((s) => s.row)).size).toBe(1)
  expect(seats.map((s) => s.number - seats[0]!.number)).toEqual([0, 1, 2, 3])
  expect(Math.abs((seats[0]!.number + seats[3]!.number) / 2 - (stand.seatsPerRow - 1) / 2)).toBeLessThanOrEqual(1)
})

it('skips taken seats, and finds a gap that’s just big enough', () => {
  const seats = bestTogether(stand, taken((row, n) => (row === 7 ? n >= 3 && n <= 5 : n % 2 === 0)), 3)!
  expect(seats.map((s) => [s.row, s.number])).toEqual([[7, 3], [7, 4], [7, 5]])
})

it('finds nothing when no row has enough', () => {
  expect(bestTogether(stand, taken((_, n) => n % 3 !== 0), 3)).toBeUndefined()
})

it('works in corner stands, whose rows differ in length', () => {
  for (const corner of venue.stands.filter((s) => s.side === 'CORNER')) expect(bestTogether(corner, {}, 2)).toHaveLength(2)
})
