import { describe, expect, it } from 'vitest'
import type { VenueDto } from '../api/types'
import fixture from './__fixtures__/seats.json'
import { buildVenue, type Stand } from './layout'

/** Written by WebSeatFixtureTest.kt from the seats Kotlin generates. */
const venues = fixture as unknown as {
  venue: VenueDto
  stands: { id: string; rows: number[]; first: number[]; last: number[]; checksum: number }[]
}[]

/** FNV-1a over every seat's ID and the exact 32-bit position, as in WebSeatFixtureTest.kt. */
function checksum(stand: Stand): number {
  const view = new DataView(new ArrayBuffer(4))
  let hash = 0x811c9dc5 | 0
  const add = (byte: number) => { hash = Math.imul(hash ^ byte, 16777619) }
  for (const seat of stand.seats) {
    for (let i = 0; i < seat.id.length; i++) add(seat.id.charCodeAt(i))
    for (const v of seat.position) {
      view.setFloat32(0, v + 0, true) // + 0 turns -0 into 0
      for (let i = 0; i < 4; i++) add(view.getUint8(i))
    }
  }
  return hash
}

describe.each(venues.map((v) => [v.venue.id, v] as const))('%s', (_, { venue, stands }) => {
  const built = buildVenue(venue)

  it('has the seats Kotlin generates, to the last bit', () => {
    expect(built.stands.map((s) => s.id)).toEqual(stands.map((s) => s.id))
    for (const [i, stand] of built.stands.entries()) {
      const expected = stands[i]!
      const rows = expected.rows.map((_, row) => stand.seats.filter((seat) => seat.row === row).length)
      expect(rows, `${stand.id}: seats per row`).toEqual(expected.rows)
      expect(stand.seats[0]!.position.map((v) => v + 0), `${stand.id}: first seat`).toEqual(expected.first.map((v) => Math.fround(v) + 0))
      expect(stand.seats.at(-1)!.position.map((v) => v + 0), `${stand.id}: last seat`).toEqual(expected.last.map((v) => Math.fround(v) + 0))
      expect(checksum(stand), `${stand.id}: every seat`).toBe(expected.checksum)
    }
  })

  it('has no duplicate seat IDs', () => {
    expect(built.seatsById.size).toBe(built.stands.reduce((n, s) => n + s.seats.length, 0))
  })
})
