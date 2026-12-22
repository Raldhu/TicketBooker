package com.ticket.booker3d.data

import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.Sport
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CornerStandsTest {

    @Test
    fun everyFootballVenueGetsFourCornersPerTier_insideTheBowl_withoutOverlappingSeats() {
        for (venue in DemoData.venues.filter { it.field.sport == Sport.FOOTBALL }) {
            val corners = venue.stands.filter { it.side == Side.CORNER }
            val tiers = venue.stands.filter { it.side != Side.CORNER }.map { it.tier }.distinct()
            println("${venue.name}: " + corners.joinToString { "${it.name} ${it.rows}x${it.seatsPerRow} €${it.price}" })
            assertEquals(venue.name, tiers.size * 4, corners.size)
            assertEquals("unique ids", venue.stands.size, venue.stands.map { it.id }.toSet().size)

            for (c in corners) {
                val others = venue.stands.filter { it.side != Side.CORNER && it.tier == c.tier }
                for (seat in c.seats) {
                    // A corner seat is never closer than 0.5 m to a seat of a neighbouring stand.
                    val nearest = others.flatMap { it.seats }.minOf {
                        hypot(it.position.x - seat.position.x, it.position.z - seat.position.z)
                    }
                    assertTrue("${c.id} ${seat.id} overlaps ($nearest m)", nearest > 0.5f)
                    // Seats face the pitch: further out than the pitch corner.
                    assertTrue(hypot(seat.position.x, seat.position.z) > hypot(StadiumGeometry.HALF_LENGTH, StadiumGeometry.HALF_WIDTH))
                }
            }
        }
    }

    @Test
    fun runningTwiceAddsNothing() {
        val once = DemoData.demoVenueDto.stands
        assertEquals(once, CornerStands.addTo(once))
    }
}
