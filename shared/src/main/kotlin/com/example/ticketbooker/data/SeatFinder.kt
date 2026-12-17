package com.example.ticketbooker.data

import com.example.ticketbooker.model.Seat
import com.example.ticketbooker.model.Stand
import kotlin.math.abs

/** Suggests seats, like a box office would. */
object SeatFinder {

    /**
     * The best [count] seats side by side in one row of [stand] that aren't in [taken], or null
     * if no row has that many together. "Best" means near the middle of the stand and about a
     * third of the way up: close enough to see faces, high enough to read the play.
     */
    fun bestTogether(stand: Stand, taken: Set<String>, count: Int): List<Seat>? {
        if (count < 1) return null
        val idealRow = (stand.rows - 1) * 0.35f
        var best: List<Seat>? = null
        var bestScore = Float.MAX_VALUE
        for (row in stand.seats.groupBy { it.row }.toSortedMap().values) {
            val seats = row.sortedBy { it.number }
            val mid = (seats.size - 1) / 2f // rows can differ in length (corner stands)
            var runStart = 0
            for (i in seats.indices) {
                if (seats[i].id in taken) { runStart = i + 1; continue }
                if (i - runStart + 1 < count) continue
                val window = seats.subList(i - count + 1, i + 1)
                val center = (window.first().number + window.last().number) / 2f
                val score = abs(center - mid) / seats.size + abs(window.first().row - idealRow) / stand.rows * 0.8f
                if (score < bestScore) { bestScore = score; best = window.toList() }
            }
        }
        return best
    }
}
