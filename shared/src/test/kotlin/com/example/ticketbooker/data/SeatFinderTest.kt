package com.example.ticketbooker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeatFinderTest {

    private val stand = DemoData.demoVenue.stands.first()

    @Test
    fun emptyStand_givesAdjacentSeatsNearTheMiddle() {
        val seats = SeatFinder.bestTogether(stand, emptySet(), 4)!!
        assertEquals(4, seats.size)
        assertEquals(1, seats.map { it.row }.distinct().size)
        assertEquals((seats.first().number until seats.first().number + 4).toList(), seats.map { it.number })
        val center = (seats.first().number + seats.last().number) / 2f
        assertTrue(kotlin.math.abs(center - (stand.seatsPerRow - 1) / 2f) <= 1f)
    }

    @Test
    fun skipsTakenSeats() {
        // Take every other seat in every row except row 0, which is left fully open.
        val taken = stand.seats.filter { it.row != 0 && it.number % 2 == 0 }.map { it.id }.toSet()
        val seats = SeatFinder.bestTogether(stand, taken, 3)!!
        assertTrue(seats.all { it.row == 0 })
        assertTrue(seats.none { it.id in taken })
    }

    @Test
    fun noRowHasEnough_givesNull() {
        val taken = stand.seats.filter { it.number % 3 == 0 }.map { it.id }.toSet()
        assertNull(SeatFinder.bestTogether(stand, taken, 3))
    }
}
