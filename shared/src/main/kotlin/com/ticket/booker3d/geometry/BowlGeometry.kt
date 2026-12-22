package com.ticket.booker3d.geometry

import com.ticket.booker3d.geometry.StadiumGeometry.ROW_DEPTH
import com.ticket.booker3d.geometry.StadiumGeometry.ROW_RISE
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.Sport
import com.ticket.booker3d.model.Stand
import com.ticket.booker3d.model.Venue
import com.ticket.booker3d.data.CornerStands
import kotlin.math.hypot

/** Derived structure around the stands: corner sections that close the bowl, roofs and terrace steps. */
object BowlGeometry {

    /** Seat pan height above its terrace step. */
    const val SEAT_ABOVE_TREAD = 0.45f
    /** How far the facade rises above the top row of an upper tier, up to the roof. */
    const val FACADE_ABOVE_TOP = 5.2f

    /** Cosine of about 8 degrees: tiers above each other face the same way, neighbouring blocks don't. */
    private const val SAME_DIRECTION = 0.99f

    /** How far the bowl reaches from the centre: pitch half-size plus the deepest stand behind it. */
    fun extent(venue: Venue): Float = venue.stands.maxOfOrNull { s ->
        when {
            isLong(s.side) -> StadiumGeometry.HALF_WIDTH + backDepth(s)
            isEnd(s.side) -> StadiumGeometry.HALF_LENGTH + backDepth(s)
            venue.field.sport == Sport.CRICKET -> StadiumGeometry.frame(s).let { hypot(it.ox, it.oz) } + backDepth(s)
            else -> 0f // corners sit inside the bowl the sides already span
        }
    } ?: StadiumGeometry.HALF_LENGTH

    class Corner(
        val tier: Int,
        /** Sloped seating surface: front A, back A, back B, front B. */
        val surface: List<Vec3>,
    ) {
        val center = surface.reduce(Vec3::plus) * (1f / surface.size)
    }

    class Roof(val quad: List<Vec3>, val stand: Stand?) {
        val center = quad.reduce(Vec3::plus) * (1f / quad.size)
    }

    fun isLong(side: Side) = side == Side.NORTH || side == Side.SOUTH
    fun isEnd(side: Side) = side == Side.EAST || side == Side.WEST

    /** Same part of the bowl (the lower and upper tier of one side or one corner). */
    fun sameSection(a: Stand, b: Stand): Boolean {
        if (a.side != b.side) return false
        if (a.side != Side.CORNER) return true
        val fa = StadiumGeometry.frame(a); val fb = StadiumGeometry.frame(b)
        return fa.ux * fb.ux + fa.uz * fb.uz > SAME_DIRECTION
    }

    /** Height of the terrace step under row [row]. */
    fun tread(stand: Stand, row: Int) = stand.startHeight + row * ROW_RISE - SEAT_ABOVE_TREAD
    fun rowFront(stand: Stand, row: Int) = stand.startDepth + row * ROW_DEPTH - ROW_DEPTH / 2
    fun rowBack(stand: Stand, row: Int) = rowFront(stand, row) + ROW_DEPTH
    fun backDepth(stand: Stand) = rowBack(stand, stand.rows - 1)
    fun topTread(stand: Stand) = tread(stand, stand.rows - 1)

    /** Local stand frame (x = along, y = height, z = depth behind the touchline) to world. */
    fun local(stand: Stand): (Float, Float, Float) -> Vec3 = { x, y, z -> StadiumGeometry.point(StadiumGeometry.frame(stand), x, z, y) }

    /** Cantilevered roof from the top of an upper stand, reaching most of the way to the front row. */
    fun roofQuad(stand: Stand, ring: Boolean = false): List<Vec3> {
        val p = local(stand)
        val backZ = backDepth(stand)
        val backY = topTread(stand) + FACADE_ABOVE_TOP
        val frontZ = backZ - (stand.startDepth + stand.rows * ROW_DEPTH) * 0.8f
        val frontY = backY + 3f
        if (ring) {
            // Blocks in a ring narrow towards the middle; reach over the stairs so the roofs join up.
            val backRow = stand.rows - 0.5f
            val frontRow = backRow - (backZ - frontZ) / ROW_DEPTH
            fun edges(row: Float) = StadiumGeometry.rowMin(stand, row) - CornerStands.AISLE to StadiumGeometry.rowMax(stand, row) + CornerStands.AISLE
            val (b0, b1) = edges(backRow)
            val (f0, f1) = edges(frontRow)
            return listOf(p(b0, backY, backZ), p(b1, backY, backZ), p(f1, frontY, frontZ), p(f0, frontY, frontZ))
        }
        return listOf(
            p(StadiumGeometry.rowMin(stand, stand.rows - 1f), backY, backZ), p(StadiumGeometry.rowMax(stand, stand.rows - 1f), backY, backZ),
            p(StadiumGeometry.rowMax(stand, stand.rows - 1f), frontY, frontZ), p(StadiumGeometry.rowMin(stand, stand.rows - 1f), frontY, frontZ),
        )
    }

    /** Pairs each long stand with each neighbouring end stand of the same tier and fills the gap. */
    fun corners(venue: Venue): List<Corner> {
        val out = ArrayList<Corner>()
        for (a in venue.stands.filter { isLong(it.side) }) for (b in venue.stands.filter { isEnd(it.side) }) {
            if (a.tier != b.tier) continue
            val (ea, eb) = nearestEnds(a, b) ?: continue
            out += Corner(a.tier, listOf(ea.first, ea.second, eb.second, eb.first))
        }
        return out
    }

    /** Corner roofs joining neighbouring upper-tier roofs, plus each upper stand's own roof. */
    fun roofs(venue: Venue): List<Roof> {
        val out = ArrayList<Roof>()
        val uppers = venue.stands.filter { it.tier == 1 }
        uppers.forEach { out += Roof(roofQuad(it, ring = venue.field.sport == Sport.CRICKET), it) }
        for (a in uppers.filter { isLong(it.side) }) for (b in uppers.filter { isEnd(it.side) }) {
            nearestEnds(a, b) ?: continue
            val ra = roofQuad(a); val rb = roofQuad(b)
            fun nearEnd(r: List<Vec3>, other: Vec3) =
                if ((r[0] - other).length() < (r[1] - other).length()) r[0] to r[3] else r[1] to r[2]
            val (aBack, aFront) = nearEnd(ra, (rb[0] + rb[1]) * 0.5f)
            val (bBack, bFront) = nearEnd(rb, (ra[0] + ra[1]) * 0.5f)
            out += Roof(listOf(aBack, bBack, bFront, aFront), null)
        }
        return out
    }

    /** The (front, back) end edges of [a] and [b] that face each other, or null if they aren't neighbours. */
    private fun nearestEnds(a: Stand, b: Stand): Pair<Pair<Vec3, Vec3>, Pair<Vec3, Vec3>>? {
        fun ends(s: Stand): List<Pair<Vec3, Vec3>> {
            val p = local(s)
            val f = rowFront(s, 0); val bk = backDepth(s)
            val tf = tread(s, 0); val tb = topTread(s)
            return listOf(p(s.alongMin, tf, f) to p(s.alongMin, tb, bk), p(s.alongMax, tf, f) to p(s.alongMax, tb, bk))
        }
        var best: Pair<Pair<Vec3, Vec3>, Pair<Vec3, Vec3>>? = null
        var bestD = Float.MAX_VALUE
        for (ea in ends(a)) for (eb in ends(b)) {
            val d = ((ea.first + ea.second) * 0.5f - (eb.first + eb.second) * 0.5f).length()
            if (d < bestD) { bestD = d; best = ea to eb }
        }
        return best?.takeIf { bestD < 40f }
    }
}
