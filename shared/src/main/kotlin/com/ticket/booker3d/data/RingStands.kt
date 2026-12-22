package com.ticket.booker3d.data

import com.ticket.booker3d.api.RingStandDto
import com.ticket.booker3d.api.StandDto
import com.ticket.booker3d.geometry.StadiumGeometry.ROW_DEPTH
import com.ticket.booker3d.geometry.StadiumGeometry.SEAT_SPACING
import com.ticket.booker3d.geometry.Vec3
import com.ticket.booker3d.model.Field
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.StandFrame
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Turns the curved stands of a cricket ground into bookable blocks.
 *
 * A curved stand is a run of straight blocks, each turned to face the middle, with stairs in
 * between, which is also how real grounds split and sell them. Neighbouring blocks meet on a line
 * through the middle of the field, so they join up at every row and in both tiers.
 */
object RingStands {

    /** Longer blocks look straight rather than curved. */
    private const val MAX_BLOCK_WIDTH = 26f
    private const val MAX_BLOCK_DEGREES = 25f

    /** How far round the field a stand reaches, clockwise, in degrees. */
    fun span(s: RingStandDto): Float = (((s.toDegrees - s.fromDegrees) % 360f + 360f) % 360f).let { if (it == 0f) 360f else it }

    fun blocks(field: Field, s: RingStandDto): Int {
        if (s.blocks > 0) return s.blocks
        val span = span(s)
        val length = Math.toRadians(span.toDouble()).toFloat() * (field.radius(s.fromDegrees + span / 2f) + s.startDepth)
        return ceil(max(length / MAX_BLOCK_WIDTH, span / MAX_BLOCK_DEGREES) - 0.01f).toInt().coerceAtLeast(1)
    }

    fun expand(field: Field, ring: List<RingStandDto>): List<StandDto> = ring.flatMap { s ->
        val n = blocks(field, s)
        val step = span(s) / n
        (0 until n).map { i ->
            block(field, s, s.fromDegrees + i * step, s.fromDegrees + (i + 1) * step).let {
                if (n == 1) it else it.copy(id = "${s.id}-${i + 1}", name = blockName(s.name, i + 1))
            }
        }
    }

    /** "North Stand · Lower" becomes "North Stand Block 2 · Lower": the app shows the tier separately. */
    private fun blockName(stand: String, number: Int): String {
        val tier = stand.indexOf(" · ").let { if (it < 0) stand.length else it }
        return stand.substring(0, tier) + " Block $number" + stand.substring(tier)
    }

    private fun block(field: Field, s: RingStandDto, from: Float, to: Float): StandDto {
        // The stand's front edge, from the line at one end to the line at the other.
        val front = s.startDepth - ROW_DEPTH / 2f
        val dirA = Field.direction(from)
        val dirB = Field.direction(to)
        val a = dirA * (field.radius(from) + front)
        val b = dirB * (field.radius(to) + front)
        val chord = b - a
        val width = sqrt(chord.x * chord.x + chord.z * chord.z)
        // u points away from the middle, square to the front edge; t = (uz, -ux) runs along it.
        var t = chord * (1f / width)
        var u = Vec3(-t.z, 0f, t.x)
        val mid = (a + b) * 0.5f
        if (u.x * mid.x + u.z * mid.z < 0f) { t = t * -1f; u = u * -1f }

        // Where each end is on the front edge, and how far it moves per row.
        fun edge(p: Vec3, dir: Vec3) = (p - mid).let { it.x * t.x + it.z * t.z } to (dir.x * t.x + dir.z * t.z) / (dir.x * u.x + dir.z * u.z) * ROW_DEPTH
        val ends = listOf(edge(a, dirA), edge(b, dirB)).sortedBy { it.first }
        val alongMin = ends[0].first + CornerStands.AISLE
        val alongMax = ends[1].first - CornerStands.AISLE
        val origin = mid - u * front // so startDepth is measured from the boundary, as for other stands
        return StandDto(
            id = s.id, name = s.name, side = Side.CORNER, tier = s.tier,
            alongMin = alongMin, alongMax = alongMax,
            rows = s.rows, seatsPerRow = ((alongMax - alongMin) / SEAT_SPACING).toInt(),
            startDepth = s.startDepth, startHeight = s.startHeight, price = s.price,
            frame = StandFrame(origin.x, origin.z, u.x, u.z), spreadMin = ends[0].second, spreadMax = ends[1].second,
        )
    }
}
