package com.ticket.booker3d.osm

import com.ticket.booker3d.data.RingStands
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.Sport
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StadiumAnalysisTest {

    private fun rect(cx: Double, cy: Double, w: Double, h: Double, deg: Double = 0.0): Ring =
        listOf(P(-w / 2, -h / 2), P(w / 2, -h / 2), P(w / 2, h / 2), P(-w / 2, h / 2))
            .map { StadiumAnalysis.rotate(it, deg) + P(cx, cy) }

    @Test
    fun outlineOnly_givesFourSidesWithTwoTiersOnDeepSides() {
        for (deg in listOf(0.0, 25.0, 90.0, 160.0)) {
            val map = StadiumMap(
                pitch = Shape(rect(0.0, 0.0, 105.0, 68.0, deg)),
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
        val map = StadiumMap(Shape(rect(0.0, 0.0, 105.0, 68.0)), emptyList(), listOf(Shape(rect(0.0, 0.0, 200.0, 160.0))))
        val bySide = StadiumAnalysis.plan(map).sides.associate { it.side to it.compass }
        assertEquals("South", bySide[Side.SOUTH])
        assertEquals("North", bySide[Side.NORTH])
        assertEquals("East", bySide[Side.EAST])
        assertEquals("West", bySide[Side.WEST])
    }

    @Test
    fun grandstands_onlyMappedSidesGetStands_andKeepTheirNames() {
        val map = StadiumMap(
            pitch = Shape(rect(0.0, 0.0, 105.0, 68.0)),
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

    // ---------- choosing the stadium's own field ----------

    private fun field(ref: String, cx: Double, cy: Double, w: Double, h: Double, sport: String? = "soccer") =
        Shape(rect(cx, cy, w, h), ref = ref, sport = sport)

    private val here = P(0.0, 0.0)
    private val stadium = rect(0.0, 0.0, 230.0, 200.0)

    private fun stopped(block: () -> Unit) = assertFailsWith<IllegalStateException> { block() }.message!!

    /** Wankhede: the cricket ground is bigger than a football pitch, the hockey pitch next door isn't. */
    @Test
    fun ownField_isChosenOverABetterSizedNeighbour() {
        val own = field("way/1", 5.0, 5.0, 140.0, 130.0, "cricket")
        val neighbour = field("way/2", 170.0, 0.0, 91.0, 55.0, "field_hockey")
        assertEquals("way/1", StadiumAnalysis.chooseField(listOf(neighbour, own), stadium, here).ref)
    }

    @Test
    fun fieldOutsideTheStadium_stopsAndListsIt() {
        val message = stopped { StadiumAnalysis.chooseField(listOf(field("way/2", 300.0, 0.0, 105.0, 68.0)), stadium, here) }
        assertTrue("--pitch way/2" in message, message)
        assertTrue("No field" in stopped { StadiumAnalysis.chooseField(emptyList(), stadium, here) })
        // No outline to go by: only a field right at that position will do.
        assertEquals("way/3", StadiumAnalysis.chooseField(listOf(field("way/3", 20.0, 0.0, 105.0, 68.0)), null, here).ref)
        stopped { StadiumAnalysis.chooseField(listOf(field("way/2", 100.0, 0.0, 105.0, 68.0)), null, here) }
    }

    @Test
    fun twoEquallyLikelyFields_stopUntilOneIsNamed() {
        val site = rect(0.0, 0.0, 400.0, 300.0)
        val two = listOf(field("way/1", -70.0, 0.0, 105.0, 68.0), field("way/2", 80.0, 0.0, 105.0, 68.0))
        assertTrue("--pitch way/1" in stopped { StadiumAnalysis.chooseField(two, site, here) })
        assertEquals("way/2", StadiumAnalysis.chooseField(two, site, here, wanted = "way/2").ref)
        stopped { StadiumAnalysis.chooseField(two, site, here, wanted = "way/9") }
        // A training pitch far from the centre doesn't make the main one unclear.
        val clear = listOf(field("way/1", 5.0, 0.0, 105.0, 68.0), field("way/2", 140.0, 0.0, 105.0, 68.0))
        assertEquals("way/1", StadiumAnalysis.chooseField(clear, site, here).ref)
        // The same ground mapped once per sport.
        val shared = listOf(field("way/1", 0.0, 0.0, 140.0, 130.0, "cricket"), field("way/2", 3.0, 0.0, 105.0, 68.0))
        assertEquals("way/2", StadiumAnalysis.chooseField(shared, site, here).ref)
    }

    @Test
    fun sportIsReadFromTheFieldsSizeAndTag() {
        fun sport(w: Double, h: Double, tag: String?) = StadiumAnalysis.sportOf(field("way/1", 0.0, 0.0, w, h, tag))
        assertEquals(Sport.FOOTBALL, sport(115.0, 69.0, "soccer"))
        assertEquals(Sport.FOOTBALL, sport(105.0, 68.0, null))
        assertEquals(Sport.FOOTBALL, sport(105.0, 68.0, "soccer;athletics"))
        assertEquals(Sport.CRICKET, sport(141.0, 140.0, "cricket"))
        assertEquals(Sport.CRICKET, sport(150.0, 130.0, "soccer;cricket"))
        assertNull(sport(91.0, 55.0, "field_hockey"))
        assertNull(sport(139.0, 139.0, null))
        assertNull(sport(60.0, 60.0, "cricket"))
    }

    // ---------- cricket grounds ----------

    private fun circle(r: Double, cx: Double = 0.0, cy: Double = 0.0) =
        (0 until 72).map { val a = Math.toRadians(it * 5.0); P(cx + r * kotlin.math.sin(a), cy + r * kotlin.math.cos(a)) }

    @Test
    fun cricketGround_isMeasuredAllTheWayRound() {
        // Off the map's origin, with a building whose open middle is 6 m outside the boundary.
        val map = StadiumMap(
            Shape(circle(70.0, 30.0, -20.0), sport = "cricket"), emptyList(),
            listOf(Shape(circle(116.0, 30.0, -20.0), holes = listOf(circle(76.0, 30.0, -20.0)))),
        )
        val plan = StadiumAnalysis.planRing(map)
        assertEquals(140f, plan.field.eastWest, 0.5f)
        assertEquals(140f, plan.field.northSouth, 0.5f)
        val lower = plan.ring.filter { it.tier == 0 }
        assertEquals(8, lower.size)
        assertEquals(8, plan.ring.count { it.tier == 1 })
        assertEquals(360f, lower.sumOf { RingStands.span(it).toDouble() }.toFloat(), 0.01f)
        lower.forEach { assertEquals(6f, it.startDepth, 0.5f) }
        val north = lower.first { it.name.startsWith("North Stand") }
        assertEquals(337.5f, north.fromDegrees, 0.01f)
        assertEquals(22.5f, north.toDegrees, 0.01f)
    }

    @Test
    fun cricketGrandstands_keepTheirNamesAndPlaces() {
        val map = StadiumMap(
            Shape(circle(70.0), sport = "cricket"),
            listOf(Shape(rect(0.0, 90.0, 120.0, 25.0), "Pavilion"), Shape(rect(90.0, 0.0, 25.0, 120.0), "Hill Stand"), Shape(rect(0.0, -90.0, 120.0, 25.0), "Pavilion")),
            emptyList(),
        )
        val ring = StadiumAnalysis.planRing(map).ring
        assertEquals(setOf("Pavilion", "Hill Stand"), ring.map { it.name }.toSet())
        assertEquals(ring.size, ring.map { it.id }.toSet().size)
        val hill = ring.first { it.name == "Hill Stand" }
        assertTrue(hill.fromDegrees in 45f..75f && hill.toDegrees in 105f..135f, "$hill")
        assertTrue(ring.none { it.fromDegrees in 230f..310f }, "nothing is mapped in the west")
    }

    /** One mapped stand around three sides, or names in another script, must not repeat an ID. */
    @Test
    fun standIds_areAlwaysDifferent() {
        for (name in listOf("Horseshoe", "Трибуна")) {
            val map = StadiumMap(
                Shape(rect(0.0, 0.0, 105.0, 68.0)),
                listOf(
                    Shape(rect(0.0, 55.0, 105.0, 30.0), name), Shape(rect(0.0, -55.0, 105.0, 30.0), name),
                    Shape(rect(75.0, 0.0, 30.0, 68.0), name), Shape(rect(-75.0, 0.0, 30.0, 68.0), name),
                ),
                emptyList(),
            )
            val ids = StadiumAnalysis.plan(map).stands.map { it.id }
            assertTrue(ids.size >= 4)
            assertEquals(ids.distinct(), ids)
            assertTrue(ids.all { Regex("[a-z0-9]+(-[a-z0-9]+)*").matches(it) }, "$ids")
        }
    }
}
