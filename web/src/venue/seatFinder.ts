import type { SeatStatuses } from '../api/seatStatus'
import type { Seat, Stand } from './layout'

/**
 * The best [count] free seats side by side in one row, or undefined if no row has that many together
 * (as SeatFinder.kt does). Best is near the middle of the stand and about a third of the way up: close
 * enough to see faces, high enough to read the play.
 */
export function bestTogether(stand: Stand, taken: SeatStatuses, count: number): Seat[] | undefined {
  const idealRow = (stand.rows - 1) * 0.35
  let best: Seat[] | undefined
  let bestScore = Infinity
  // Seats are in order: row by row, and along each row.
  for (let row = 0, start = 0; row < stand.rows; row++) {
    let end = start
    while (stand.seats[end]?.row === row) end++
    const seats = stand.seats.slice(start, end)
    start = end
    const middle = (seats.length - 1) / 2
    let runStart = 0
    for (const [i, seat] of seats.entries()) {
      if (taken[seat.id]) runStart = i + 1
      const first = i - count + 1
      if (first < runStart) continue
      const score = Math.abs((first + i) / 2 - middle) / seats.length + (Math.abs(row - idealRow) / stand.rows) * 0.8
      if (score < bestScore) [best, bestScore] = [seats.slice(first, i + 1), score]
    }
  }
  return best
}
