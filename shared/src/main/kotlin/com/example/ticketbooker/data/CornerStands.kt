package com.example.ticketbooker.data

import com.example.ticketbooker.api.StandDto
import com.example.ticketbooker.geometry.StadiumGeometry
import com.example.ticketbooker.geometry.StadiumGeometry.ROW_DEPTH
import com.example.ticketbooker.geometry.StadiumGeometry.SEAT_SPACING
import com.example.ticketbooker.geometry.Vec3
import com.example.ticketbooker.model.Side
import com.example.ticketbooker.model.StandFrame
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Fills the four corners of the bowl with bookable stands.
 *
 * For each tier, a corner stand spans the gap between the end of a side stand and the end of the
 * neighbouring goal-end stand. Its rows run parallel to the line joining their front rows and it
 * stops before it would stick out behind the bowl. Venues that already have corner stands are left alone.
 */
object CornerStands {

    /** Corners narrower than this (metres) aren't worth seats. */
    private const val MIN_WIDTH = 6f
    private const val MAX_GAP = 40f
    /** Width of the stair aisle on each side, between the corner's seats and the neighbouring stand. */
    const val AISLE = 1.3f

    fun addTo(stands: List<StandDto>): List<StandDto> {
        if (stands.any { it.side == Side.CORNER }) return stands
        val hasUpper = stands.any { it.tier == 1 }
        val corners = ArrayList<StandDto>()
        for (tier in stands.map { it.tier }.distinct().sorted()) {
            val longs = stands.filter { it.tier == tier && (it.side == Side.NORTH || it.side == Side.SOUTH) }
            val ends = stands.filter { it.tier == tier && (it.side == Side.EAST || it.side == Side.WEST) }
            for (a in longs) for (b in ends) corner(a, b, tier, hasUpper)?.let { corners += it }
        }
        return stands + corners
    }

    private fun corner(a: StandDto, b: StandDto, tier: Int, hasUpper: Boolean): StandDto? {
        val (aFront, aBack) = nearEnd(a, b) 
        val (bFront, bBack) = nearEnd(b, a)
        val chord = bFront - aFront
        val width = chord.length()
        if (width < MIN_WIDTH || width > MAX_GAP * 2) return null
        if ((aFront - bFront).length() > MAX_GAP * 2) return null

        // u points away from the pitch, perpendicular to the front edge; t = (uz, -ux) runs along it.
        var t = chord * (1f / width)
        var u = Vec3(-t.z, 0f, t.x)
        val mid = (aFront + bFront) * 0.5f
        if (u.x * mid.x + u.z * mid.z < 0f) { t = t * -1f; u = u * -1f }

        // Stop where the neighbours' back rows are, so the corner stays inside the bowl.
        val backMid = (aBack + bBack) * 0.5f
        val depth = (backMid - mid).let { it.x * u.x + it.z * u.z }
        val rows = (depth / ROW_DEPTH).toInt().coerceAtMost(minOf(a.rows, b.rows))
        if (rows < 3) return null

        // Each side of the gap runs straight back along the neighbour's end, so the corner widens as it
        // rises. Rows follow that edge, keeping an aisle (the stairs) between seats and neighbour.
        fun edge(front: Vec3, neighbourOut: Vec3): Pair<Float, Float> {
            val along = (front - mid).let { it.x * t.x + it.z * t.z }
            val rate = (neighbourOut.x * t.x + neighbourOut.z * t.z) / (neighbourOut.x * u.x + neighbourOut.z * u.z)
            return along to rate * ROW_DEPTH
        }
        val ea = edge(aFront, StadiumGeometry.frame(a.side).let { Vec3(it.ux, 0f, it.uz) })
        val eb = edge(bFront, StadiumGeometry.frame(b.side).let { Vec3(it.ux, 0f, it.uz) })
        val (minEdge, maxEdge) = if (ea.first < eb.first) ea to eb else eb to ea
        val alongMin = minEdge.first + AISLE
        val alongMax = maxEdge.first - AISLE
        val seatsPerRow = ((alongMax - alongMin) / SEAT_SPACING).toInt()
        if (seatsPerRow < 2) return null
        val ns = if (u.z < 0f) "North" else "South"
        val ew = if (u.x > 0f) "East" else "West"
        val price = (((a.price + b.price) / 2f * 0.85f) / 5f).roundToInt() * 5
        return StandDto(
            id = "corner-${ns.first().lowercaseChar()}${ew.first().lowercaseChar()}-${if (tier == 0) "lower" else "upper"}",
            name = "$ns-$ew Corner" + if (hasUpper) (if (tier == 0) " · Lower" else " · Upper") else "",
            side = Side.CORNER,
            tier = tier,
            alongMin = alongMin,
            alongMax = alongMax,
            rows = rows,
            seatsPerRow = seatsPerRow,
            // The frame's origin is the middle of the front edge, so the first row starts there.
            startDepth = ROW_DEPTH / 2f,
            startHeight = (a.startHeight + b.startHeight) / 2f,
            price = price.coerceAtLeast(5),
            frame = StandFrame(mid.x, mid.z, u.x, u.z),
            spreadMin = minEdge.second,
            spreadMax = maxEdge.second,
        )
    }

    /** The (front, back) ground points of [s]'s end nearest to [other]. */
    private fun nearEnd(s: StandDto, other: StandDto): Pair<Vec3, Vec3> {
        val f = StadiumGeometry.frame(s.side)
        val front = s.startDepth - ROW_DEPTH / 2f
        val back = s.startDepth + (s.rows - 0.5f) * ROW_DEPTH
        val of = StadiumGeometry.frame(other.side)
        val otherMid = StadiumGeometry.point(of, (other.alongMin + other.alongMax) / 2f, other.startDepth, 0f)
        val candidates = listOf(s.alongMin, s.alongMax).map {
            StadiumGeometry.point(f, it, front, 0f) to StadiumGeometry.point(f, it, back, 0f)
        }
        return candidates.minBy { (it.first - otherMid).length() }
    }

    private fun Vec3.length() = sqrt(x * x + z * z)
}
