import type { Side, StandDto, StandFrame, VenueDto } from '../api/types'

/**
 * Turns a venue's layout into seats, exactly as Kotlin does (VenueBuilder, StadiumGeometry and
 * BowlGeometry in shared/). The server only knows seats by the IDs made there, so a row with one seat
 * more or less here would be a bug you can't see until a hold is refused.
 *
 * Kotlin uses 32-bit floats and JavaScript 64-bit numbers. To round the same way, every step that
 * decides where a seat goes is wrapped in [f]. seats.test.ts checks the result against Kotlin's.
 */
const f = Math.fround

const HALF_LENGTH = f(52.5)
const HALF_WIDTH = f(34)
export const ROW_DEPTH = f(0.85)
const ROW_RISE = f(0.45)
const SEAT_SPACING = f(0.8)
/** Seat pan height above its terrace step. */
export const SEAT_ABOVE_TREAD = 0.45

export type Point = readonly [x: number, y: number, z: number]

export interface Seat {
  id: string
  standId: string
  /** From 0; add 1 for people. */
  row: number
  number: number
  position: Point
}

export interface Stand extends Omit<StandDto, 'frame'> {
  frame: StandFrame
  seats: Seat[]
}

export interface Venue extends Omit<VenueDto, 'stands'> {
  stands: Stand[]
  standsById: Map<string, Stand>
  seatsById: Map<string, Seat>
}

function sideFrame(side: Side): StandFrame {
  switch (side) {
    case 'SOUTH': return { ox: 0, oz: HALF_WIDTH, ux: 0, uz: 1 }
    case 'NORTH': return { ox: 0, oz: -HALF_WIDTH, ux: 0, uz: -1 }
    case 'EAST': return { ox: HALF_LENGTH, oz: 0, ux: 1, uz: 0 }
    case 'WEST': return { ox: -HALF_LENGTH, oz: 0, ux: -1, uz: 0 }
    case 'CORNER': throw new Error('Corner stands carry their own frame')
  }
}

/** Maps (distance along the stand, height, depth behind its front line) to the world. */
export function standPoint({ frame: { ox, oz, ux, uz } }: Pick<Stand, 'frame'>, along: number, height: number, depth: number): Point {
  return [f(f(ox + f(uz * along)) + f(ux * depth)), f(height), f(f(oz - f(ux * along)) + f(uz * depth))]
}

/** Ends of a row's seating. Corner stands and cricket blocks get wider as they rise. */
export const rowMin = (s: Pick<Stand, 'alongMin' | 'spreadMin'>, row: number) => f(s.alongMin + f(s.spreadMin * row))
export const rowMax = (s: Pick<Stand, 'alongMax' | 'spreadMax'>, row: number) => f(s.alongMax + f(s.spreadMax * row))

function seatsInRow(s: Omit<Stand, 'seats'>, row: number): number {
  if (s.spreadMin === 0 && s.spreadMax === 0) return s.seatsPerRow
  return Math.trunc(f(f(rowMax(s, row) - rowMin(s, row)) / SEAT_SPACING))
}

function buildStand(dto: StandDto): Stand {
  const frame = dto.frame ?? sideFrame(dto.side)
  const base = {
    ...dto,
    alongMin: f(dto.alongMin), alongMax: f(dto.alongMax),
    spreadMin: f(dto.spreadMin), spreadMax: f(dto.spreadMax),
    startDepth: f(dto.startDepth), startHeight: f(dto.startHeight),
    frame: { ox: f(frame.ox), oz: f(frame.oz), ux: f(frame.ux), uz: f(frame.uz) },
  }
  const seats: Seat[] = []
  for (let row = 0; row < dto.rows; row++) {
    const count = seatsInRow(base, row)
    const min = rowMin(base, row)
    const width = f(rowMax(base, row) - min)
    const depth = f(base.startDepth + f(row * ROW_DEPTH))
    const height = f(base.startHeight + f(row * ROW_RISE))
    for (let number = 0; number < count; number++) {
      const along = f(min + f(f(f(number + 0.5) * width) / count))
      seats.push({ id: `${dto.id}-R${row + 1}-S${number + 1}`, standId: dto.id, row, number, position: standPoint(base, along, height, depth) })
    }
  }
  return { ...base, seats }
}

export function buildVenue(dto: VenueDto): Venue {
  const stands = dto.stands.map(buildStand)
  return {
    ...dto,
    stands,
    standsById: new Map(stands.map((s) => [s.id, s])),
    seatsById: new Map(stands.flatMap((s) => s.seats.map((seat) => [seat.id, seat] as const))),
  }
}

// ---- Shape of the bowl. Only used for the picture, so ordinary numbers are fine from here on. ----

const treadHeight = (s: Stand, row: number) => s.startHeight + row * ROW_RISE - SEAT_ABOVE_TREAD
const frontDepth = (s: Stand) => s.startDepth - ROW_DEPTH / 2
const backDepth = (s: Stand) => frontDepth(s) + s.rows * ROW_DEPTH

/** Middle of the stand's seating. */
export function standCenter(s: Stand): Point {
  const mid = (s.rows - 1) / 2
  return standPoint(s, (rowMin(s, mid) + rowMax(s, mid)) / 2, s.startHeight + mid * ROW_RISE, s.startDepth + mid * ROW_DEPTH)
}

/** The seating area at seat-back height, for highlighting and picking: front left, front right, back right, back left. */
export function standOutline(s: Stand): [Point, Point, Point, Point] {
  const last = s.rows - 1
  const front = treadHeight(s, 0) + 0.8
  const back = treadHeight(s, last) + 0.8
  return [
    standPoint(s, rowMin(s, 0), front, frontDepth(s)), standPoint(s, rowMax(s, 0), front, frontDepth(s)),
    standPoint(s, rowMax(s, last), back, backDepth(s)), standPoint(s, rowMin(s, last), back, backDepth(s)),
  ]
}

/** How far the bowl reaches from the middle of the field. */
export function venueExtent(venue: Venue): number {
  return Math.max(HALF_LENGTH, ...venue.stands.map((s) => {
    if (s.side === 'NORTH' || s.side === 'SOUTH') return HALF_WIDTH + backDepth(s)
    if (s.side === 'EAST' || s.side === 'WEST') return HALF_LENGTH + backDepth(s)
    return venue.field.sport === 'CRICKET' ? Math.hypot(s.frame.ox, s.frame.oz) + backDepth(s) : 0
  }))
}

/** Same part of the bowl: the lower and upper tier of one side, corner or block. */
export function sameSection(a: Stand, b: Stand): boolean {
  if (a.side !== b.side) return false
  return a.side !== 'CORNER' || a.frame.ux * b.frame.ux + a.frame.uz * b.frame.uz > 0.99
}

/** "Main Stand · Lower" without the tier. */
export const standTitle = (s: Stand) => s.name.split(' ·')[0]!
