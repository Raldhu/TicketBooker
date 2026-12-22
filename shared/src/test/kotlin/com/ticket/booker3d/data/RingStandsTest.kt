package com.ticket.booker3d.data

import com.ticket.booker3d.api.RingStandDto
import com.ticket.booker3d.api.VenueDto
import com.ticket.booker3d.geometry.BowlGeometry
import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.model.Field
import com.ticket.booker3d.model.Sport
import com.ticket.booker3d.model3d.StadiumModelBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

class RingStandsTest {
    private val oval = Field(Sport.CRICKET, eastWest = 150f, northSouth = 130f)

    private fun stand(id: String, from: Float, to: Float, tier: Int = 0, depth: Float = 5f, blocks: Int = 0) =
        RingStandDto(id, "Stand $id", tier, from, to, 12, depth, 2.2f + tier * 9f, 80, blocks)

    private fun venue(field: Field = oval, vararg ring: RingStandDto) = VenueBuilder.buildComplete(VenueDto("t", "T", field = field, ring = ring.toList()))

    private fun degrees(x: Float, z: Float) = (Math.toDegrees(atan2(x.toDouble(), -z.toDouble())) + 360) % 360

    @Test
    fun radiusFollowsTheOval() {
        assertEquals(65f, oval.radius(0f), 0.01f)
        assertEquals(75f, oval.radius(90f), 0.01f)
        assertEquals(65f, oval.radius(180f), 0.01f)
        assertTrue(oval.radius(45f) in 65f..75f)
    }

    @Test
    fun seatsAreInsideTheirStandsArc_andOutsideTheBoundary() {
        val v = venue(oval, stand("a", 330f, 30f), stand("b", 60f, 150f)) // a crosses north
        assertTrue(v.stands.size > 2)
        assertEquals("Stand a Block 1", v.stands.first().name)
        assertEquals("North Stand Block 2 · Lower", DemoData.venue("eden-gardens")!!.stands.first { it.id == "north-stand-lower-2" }.name)
        for (s in v.stands) for (seat in s.seats) {
            val d = degrees(seat.position.x, seat.position.z)
            if (s.id.startsWith("a")) assertTrue("$d", d >= 330 || d <= 30) else assertTrue("$d", d in 60.0..150.0)
            val beyond = hypot(seat.position.x, seat.position.z) - oval.radius(d.toFloat())
            assertTrue("${seat.id} is $beyond m from the boundary", beyond > 2.8f)
        }
    }

    /** All the way round in two tiers: no seat may touch one in the next block. */
    @Test
    fun blocksNeverOverlap_andRowsGetLonger() {
        val v = venue(oval, stand("low", 0f, 360f), stand("up", 0f, 360f, tier = 1, depth = 18f))
        for (tier in 0..1) {
            val stands = v.stands.filter { it.tier == tier }
            // Only seats in neighbouring 1 m squares can be too close.
            val grid = stands.flatMap { s -> s.seats.map { s.id to it.position } }.groupBy { (_, p) -> floor(p.x).toInt() to floor(p.z).toInt() }
            for ((cell, here) in grid) for (dx in -1..1) for (dz in -1..1) for ((idB, b) in grid[cell.first + dx to cell.second + dz].orEmpty()) for ((idA, a) in here) {
                if (idA != idB) assertTrue("$idA and $idB", hypot(a.x - b.x, a.z - b.z) > 0.6f)
            }
            stands.forEach { assertTrue(StadiumGeometry.seatsInRow(it, it.rows - 1) > StadiumGeometry.seatsInRow(it, 0)) }
        }
        val ids = v.stands.flatMap { s -> s.seats.map { it.id } }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun tiersBelongTogether_butNeighbouringBlocksDoNot() {
        for (v in DemoData.venues) for (s in v.stands) {
            val section = v.stands.filter { BowlGeometry.sameSection(it, s) }
            assertTrue("${v.id} ${s.id}: ${section.map { it.id }}", section.map { it.tier }.toSet().size == section.size)
        }
        val eden = DemoData.venue("eden-gardens")!!
        assertTrue(eden.stands.filter { it.tier == 0 }.all { s -> eden.stands.any { it.tier == 1 && BowlGeometry.sameSection(it, s) } })
    }

    @Test
    fun floodlightsStandOutsideTheGround() {
        for (v in DemoData.venues.filter { it.field.sport == Sport.CRICKET }) {
            val furthest = v.stands.flatMap { it.seats }.maxOf { hypot(it.position.x, it.position.z) }
            StadiumModelBuilder.mastBases(v).forEach { assertTrue(hypot(it.x, it.z) > furthest + 5f) }
        }
        assertEquals(86.5f, abs(StadiumModelBuilder.mastBases(DemoData.demoVenue).first().x), 0.01f)
    }

    @Test
    fun mistakesInCricketGrounds_areExplained() {
        fun file(field: String, ring: String, stands: String = "") = VenueCheck.check(
            "t",
            """{"venue": {"id": "t", "name": "T", "field": $field, "ring": [$ring], "stands": [$stands]},
                "events": [{"id": "ev-t", "title": "T", "subtitle": ""}], "source": {"url": "", "license": "", "fetchedAt": "", "modelledSeats": 0}}""",
            buildModel = true,
        )
        fun ring(name: String = "Pavilion", from: Int = 0, to: Int = 90, depth: Int = 5, extra: String = "") =
            """{"id": "${name.lowercase()}", "name": "$name", "fromDegrees": $from, "toDegrees": $to, "rows": 10, "startDepth": $depth, "startHeight": 2, "price": 50 $extra}"""
        val cricket = """{"sport": "CRICKET", "eastWest": 140, "northSouth": 135}"""

        assertTrue(file(cricket, ring()).ok)
        assertTrue(file(cricket, ring()).warnings.isEmpty())
        fun wrong(expected: String, report: VenueReport) {
            assertFalse(report.ok)
            assertTrue("wanted \"$expected\" in ${report.errors}", report.errors.any { expected in it })
        }
        wrong("Ring \"Pavilion\": startDepth must be between 3", file(cricket, ring(depth = 0)))
        wrong("Ring \"Pavilion\": toDegrees must be between 0 and 360", file(cricket, ring(to = 400)))
        wrong("it needs at least 5", file(cricket, ring(from = 10, to = 12)))
        wrong("blocks is too many", file(cricket, ring(extra = ", \"blocks\": 30")))
        wrong("eastWest must be between 90 and 200", file("""{"sport": "CRICKET", "eastWest": 40, "northSouth": 135}""", ring()))
        wrong("ring is for cricket grounds", file("{}", ring()))
        wrong("sport must be one of FOOTBALL, CRICKET", file("""{"sport": "TENNIS"}""", ring()))
        val side = """{"id": "e", "name": "East", "side": "EAST", "tier": 0, "alongMin": -9, "alongMax": 9, "rows": 5, "seatsPerRow": 20, "startDepth": 5, "startHeight": 1, "price": 9}"""
        wrong("describe it under ring", file(cricket, ring(), side))
        assertTrue(file(cricket, ring() + "," + ring("Hill", 80, 120)).warnings.any { "overlap" in it })
        assertTrue(file(cricket, ring() + "," + ring("Hill", 90, 120)).warnings.isEmpty())
    }
}
