import type { SeatClaim, SeatFeedMessage } from './types'

/** How a taken seat looks to the current user. Seats without a status are available. */
export type TakenStatus = 'HELD' | 'BOOKED' | 'MY_HOLD' | 'YOURS'
export type SeatStatus = 'AVAILABLE' | TakenStatus
export type SeatStatuses = Record<string, TakenStatus>

export function statusOf(claim: SeatClaim, me: string): TakenStatus {
  if (claim.userId === me) return claim.state === 'HELD' ? 'MY_HOLD' : 'YOURS'
  return claim.state
}

/** Applies a feed message to [current] in place, and returns what to keep: the same object, or a new one. */
export function applyFeedMessage(current: SeatStatuses, message: SeatFeedMessage, me: string): SeatStatuses {
  if (message.type === 'snapshot') {
    return Object.fromEntries(Object.entries(message.claims).map(([seat, claim]) => [seat, statusOf(claim, me)]))
  }
  for (const [seat, claim] of Object.entries(message.changes)) {
    if (claim) current[seat] = statusOf(claim, me)
    else delete current[seat]
  }
  return current
}
