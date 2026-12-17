package com.example.ticketbooker.osm

import com.example.ticketbooker.model.Side
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StadiumAnalysisTest {

    private fun rect(cx: Double, cy: Double, w: Double, h: Double, deg: Double = 0.0): Ring =
        listOf(P(-w / 2, -h / 2), P(w / 2, -h / 2), P(w / 2, h / 2), P(-w / 2, h / 2))
            .map { StadiumAnalysis.rotate(it, deg) + P(cx, cy) }

    @Test
    fun outlineOnly_givesFourSidesWithTwoTiersOnDeepSides() {
        for (deg in listOf(0.0, 25.0, 90.0, 160.0)) {
            val map = StadiumMap(
                pitches = listOf(Shape(rect(0.0, 0.0, 105.0, 68.0, deg))),
                grandstands = emptyList(),
                outlines = listOf(Shape(rect(0.0, 0.0, 230.0, 200.0, deg))),
            )
            val plan = StadiumAnalysis.plan(map)
            println("$deg°: " + plan.sides.map { "${it.side} ${it.compass} %.0f..%.0f".format(it.front, it.back) })
            assertEquals((Side.entries - Side.CORNER).toSet(), plan.sides.map { it.side }.toSet(), "sides at $deg°")
            assertTrue(plan.stands.count { it.tier == 1 } >= 2, "upper tiers at $deg°")
        }
    }

    @Test
    fun compassNamesFollowTheMap() {
        // Pitch running east-west: the long stands are north and south of it.
        val map = StadiumMap(listOf(Shape(rect(0.0, 0.0, 105.0, 68.0))), emptyList(), listOf(Shape(rect(0.0, 0.0, 200.0, 160.0))))
        val bySide = StadiumAnalysis.plan(map).sides.associate { it.side to it.compass }
        assertEquals("South", bySide[Side.SOUTH])
        assertEquals("North", bySide[Side.NORTH])
        assertEquals("East", bySide[Side.EAST])
        assertEquals("West", bySide[Side.WEST])
    }

    @Test
    fun grandstands_onlyMappedSidesGetStands_andKeepTheirNames() {
        val map = StadiumMap(
            pitches = listOf(Shape(rect(0.0, 0.0, 105.0, 68.0))),
            grandstands = listOf(
                Shape(rect(0.0, -34.0 - 6 - 10, 100.0, 20.0), "Main Stand"), // south of the pitch
                Shape(rect(0.0, 34.0 + 6 + 15, 100.0, 30.0), "Kop"), // north
            ),
            outlines = emptyList(),
        )
        val plan = StadiumAnalysis.plan(map)
        assertEquals(setOf(Side.SOUTH, Side.NORTH), plan.sides.map { it.side }.toSet())
        assertTrue(plan.stands.any { it.name.startsWith("Main Stand") && it.side == Side.SOUTH })
        assertTrue(plan.stands.any { it.name.startsWith("Kop") && it.side == Side.NORTH })
        val main = plan.sides.first { it.side == Side.SOUTH }
        assertEquals(6.0, main.front, 1.0)
        assertEquals(26.0, main.back, 1.0)
    }
}
