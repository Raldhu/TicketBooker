import type { Seat, Stand, Venue } from '../venue/layout'

/** What the stadium page is showing. It comes from the address, so links and the back button work. */
export type View =
  | { mode: 'overview' }
  | { mode: 'stand'; stand: Stand }
  | { mode: 'seat'; stand: Stand; seat: Seat }

/** An unknown stand or seat (an old or mistyped link) falls back to the step before it. */
export function viewFromParams(venue: Venue, params: URLSearchParams): View {
  const seat = venue.seatsById.get(params.get('seat') ?? '')
  if (seat) return { mode: 'seat', seat, stand: venue.standsById.get(seat.standId)! }
  const stand = venue.standsById.get(params.get('stand') ?? '')
  return stand ? { mode: 'stand', stand } : { mode: 'overview' }
}
