import { BoxGeometry, type BufferGeometry } from 'three'
import { mergeGeometries } from 'three/examples/jsm/utils/BufferGeometryUtils.js'
import type { TakenStatus } from '../api/seatStatus'
import type { Seat, Stand } from '../venue/layout'

/** Colours of the seat map; the legend and seat details use them too. */
export const SEAT_COLORS = {
  AVAILABLE: '#22C55E',
  HELD: '#F59E0B',
  BOOKED: '#EF4444',
  MY_HOLD: '#A855F7',
  YOURS: '#3B82F6',
} as const

/**
 * What seats and people are made of (from SeatModelBuilder.kt). Each part is drawn for all seats of a
 * stand in one go. Boxes are [x0, x1, y0, y1, z0, z1] in metres around the seat's spot on its step:
 * x along the row, y up, z away from the pitch.
 */
const PARTS = {
  // Seen from afar: a box or two per seat.
  block: [[-0.24, 0.24, 0.36, 0.9, -0.12, 0.26]],
  chair: [[-0.23, 0.23, 0.38, 0.47, -0.15, 0.22], [-0.23, 0.23, 0.42, 0.88, 0.18, 0.26]],
  body: [[-0.21, 0.21, 0.42, 1.08, -0.06, 0.2]],
  face: [[-0.11, 0.11, 1.1, 1.36, -0.03, 0.17]],
  // Close up: a moulded seat…
  bucket: [[-0.22, 0.22, 0.4, 0.47, -0.17, 0.18], [-0.22, 0.22, 0.47, 0.55, 0.12, 0.2], [-0.22, 0.22, 0.55, 0.95, 0.17, 0.25]],
  bucketFrame: [[-0.27, -0.23, 0.58, 0.62, -0.1, 0.2], [0.23, 0.27, 0.58, 0.62, -0.1, 0.2], [-0.04, 0.04, 0, 0.4, 0.02, 0.1]],
  // …and seated people.
  backrest: [[-0.22, 0.22, 0.55, 0.95, 0.17, 0.25]],
  legs: [[-0.19, -0.02, 0.44, 0.6, -0.3, 0.12], [0.02, 0.19, 0.44, 0.6, -0.3, 0.12], [-0.18, -0.04, 0.06, 0.46, -0.36, -0.22], [0.04, 0.18, 0.06, 0.46, -0.36, -0.22]],
  shoes: [[-0.18, 0.18, 0, 0.07, -0.44, -0.2]],
  torso: [[-0.19, 0.19, 0.58, 1.16, -0.02, 0.2]],
  sleevesDown: [[-0.27, -0.19, 0.78, 1.14, 0, 0.16], [0.19, 0.27, 0.78, 1.14, 0, 0.16]],
  handsDown: [[-0.26, -0.1, 0.64, 0.76, -0.24, 0.04], [0.1, 0.26, 0.64, 0.76, -0.24, 0.04]],
  sleevesUp: [[-0.28, -0.19, 0.95, 1.55, 0, 0.12], [0.19, 0.28, 0.95, 1.55, 0, 0.12]],
  handsUp: [[-0.28, -0.19, 1.55, 1.68, 0, 0.12], [0.19, 0.28, 1.55, 1.68, 0, 0.12]],
  scarf: [[-0.17, 0.17, 1.1, 1.19, -0.04, 0.22]],
  head: [[-0.1, 0.1, 1.19, 1.44, 0, 0.19]],
  hair: [[-0.11, 0.11, 1.4, 1.49, 0, 0.21]],
} satisfies Record<string, [number, number, number, number, number, number][]>

export type Part = keyof typeof PARTS

const geometries = new Map<Part, BufferGeometry>()

/** Made once and shared by every stand, for as long as the page is open. */
export function partGeometry(part: Part): BufferGeometry {
  let geometry = geometries.get(part)
  if (!geometry) {
    const boxes = PARTS[part].map(([x0, x1, y0, y1, z0, z1]) =>
      new BoxGeometry(x1 - x0, y1 - y0, z1 - z0).translate((x0 + x1) / 2, (y0 + y1) / 2, (z0 + z1) / 2))
    geometry = mergeGeometries(boxes)
    geometries.set(part, geometry)
  }
  return geometry
}

const LOWER_PLASTIC = '#2D5BA8'
const UPPER_PLASTIC = '#3B4352'
const SHIRTS = ['#E53935', '#1E88E5', '#FDD835', '#F5F5F5', '#263238', '#43A047', '#8E24AA', '#FB8C00', '#90A4AE', '#0D47A1']
const SKIN = ['#F1C27D', '#E0AC69', '#C68642', '#8D5524', '#FFDBAC']
const HAIR = ['#1B1B1B', '#3B2A1E', '#6B4423', '#C9A66B', '#8C8C8C']
const TROUSERS = ['#1F2937', '#334155', '#1E3A5F', '#3F3F46']
const SCARVES = ['#C8102E', '#F2F2F2', '#1D4ED8', '#FACC15']

function hashOf(text: string): number {
  let h = 0
  for (let i = 0; i < text.length; i++) h = (Math.imul(h, 31) + text.charCodeAt(i)) | 0
  return h
}

export interface LookOptions {
  /** The seat map's colours, rather than what you'd really see: empty seats and people. */
  asMap: boolean
  /** Close enough to show armrests, arms and hair. */
  detailed: boolean
}

/** Calls [add] for each part of one seat. [lean] moves a part towards the pitch, in metres. */
export function describeSeat(
  stand: Stand, seat: Seat, status: TakenStatus | undefined, { asMap, detailed }: LookOptions,
  add: (part: Part, color: string, lean?: number) => void,
) {
  const emptySeat = (color: string) => {
    if (!detailed) return add(asMap ? 'block' : 'chair', color)
    add('bucket', color)
    add('bucketFrame', '#4B5563')
  }
  if (asMap) return emptySeat(SEAT_COLORS[status ?? 'AVAILABLE'])
  if (!status) return emptySeat(stand.tier === 0 ? LOWER_PLASTIC : UPPER_PLASTIC)

  // Someone's there. The same seat always gets the same person.
  const variant = Math.abs(Math.imul(seat.number, 73856093) ^ Math.imul(seat.row, 19349663) ^ hashOf(stand.id))
  const pick = (colors: string[], divisor: number) => colors[Math.floor(variant / divisor) % colors.length]!
  const shirt = pick(SHIRTS, 1)
  const skin = pick(SKIN, 7)
  if (!detailed) {
    add('body', shirt)
    add('face', skin)
    return
  }
  const v = Math.floor(variant / 37)
  const choose = (colors: string[], divisor: number) => colors[Math.floor(v / divisor) % colors.length]!
  const lean = v % 5 === 0 ? 0.07 : 0
  const cheering = v % 13 === 0
  add('backrest', '#2D3748')
  add('legs', choose(TROUSERS, 3))
  add('shoes', '#111111')
  add('torso', shirt, lean)
  add(cheering ? 'sleevesUp' : 'sleevesDown', shirt, lean)
  add(cheering ? 'handsUp' : 'handsDown', skin, cheering ? lean : 0)
  if (v % 3 === 1) add('scarf', choose(SCARVES, 7), lean)
  add('head', skin, lean)
  if (v % 7 !== 0) add('hair', choose(HAIR, 11), lean)
}
