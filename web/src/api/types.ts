/** The server's JSON, as defined in shared/src/main/kotlin/com/ticket/booker3d/api/WireFormat.kt. */

export type Sport = 'FOOTBALL' | 'CRICKET'
export type Side = 'NORTH' | 'SOUTH' | 'EAST' | 'WEST' | 'CORNER'

export interface EventDto {
  id: string
  title: string
  subtitle: string
  dateLabel: string
  venueId: string
  venueName: string
  category: string
  fromPrice: number
  homeTeam: string | null
  awayTeam: string | null
  startsAtMillis: number
}

/** World point = origin + t * along + u * depth, where u = (ux, uz) points away from the pitch and t = (uz, -ux). */
export interface StandFrame {
  ox: number
  oz: number
  ux: number
  uz: number
}

export interface StandDto {
  id: string
  name: string
  side: Side
  /** 0 = lower, 1 = upper. */
  tier: number
  alongMin: number
  alongMax: number
  rows: number
  seatsPerRow: number
  startDepth: number
  startHeight: number
  price: number
  /** Only for corner stands and the blocks of a cricket ground. */
  frame: StandFrame | null
  spreadMin: number
  spreadMax: number
}

export interface VenueDto {
  id: string
  name: string
  stands: StandDto[]
  /** Credit that must be shown with the venue, e.g. for OpenStreetMap data. */
  attribution: string | null
  field: { sport: Sport; eastWest: number; northSouth: number; pitchDegrees: number }
}

export interface SeatClaim {
  state: 'HELD' | 'BOOKED'
  /** "other" for anyone but you. */
  userId: string
  holdId: string | null
}

export type SeatFeedMessage =
  | { type: 'snapshot'; claims: Record<string, SeatClaim> }
  /** null: the seat became available. */
  | { type: 'delta'; changes: Record<string, SeatClaim | null> }

export interface HoldResponse {
  hold: { id: string; eventId: string; seatIds: string[]; userId: string; expiresAtMillis: number }
  /** Counted from now, so a computer with a wrong clock still shows the right countdown. */
  expiresInMillis: number
}

export interface PaymentIntent {
  id: string
  holdId: string
  /** Euros. The server sets it. */
  amount: number
  seatIds: string[]
  status: 'REQUIRES_PAYMENT' | 'REQUIRES_ACTION' | 'SUCCEEDED' | 'FAILED' | 'REFUNDED'
  /** "Visa •••• 4242", once a card was tried. */
  cardLabel: string | null
  failureMessage: string | null
}

export interface Ticket {
  bookingRef: string
  eventId: string
  eventTitle: string
  eventSubtitle: string
  dateLabel: string
  venueName: string
  seats: { seatId: string; standName: string; row: number; number: number; price: number }[]
  totalPrice: number
  bookedAtMillis: number
  paidWith: string | null
  /** 0 for tickets from before dates were kept. */
  startsAtMillis: number
  status: 'ACTIVE' | 'CANCELLED'
  /** When the gate scanned it in. */
  usedAtMillis: number | null
  cancelledAtMillis: number | null
  refundedAmount: number | null
  /** Who sent it to you: their email, or a user ID. */
  transferredFrom: string | null
  /** The signed code the gate scans. A transfer changes it. */
  qr: string | null
}

export interface PaymentResponse {
  payment: PaymentIntent
  ticket: Ticket | null
}

/** firebaseProject: whose sign-ins the server accepts; null: it runs without sign-in. */
export interface ServerInfo {
  firebaseProject?: string | null
}

export interface ErrorResponse {
  code: string
  message: string
  seatIds: string[]
  max: number | null
}
