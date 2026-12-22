package com.ticket.booker3d.model3d

import com.ticket.booker3d.geometry.Vec3
import com.ticket.booker3d.model.Field
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Draws a cricket field: outfield, boundary rope, 30-yard circle, pitch, stumps, sight screens and boards. */
internal object CricketField {
    private val apron = Material("runoff", 0x2B6F35, roughness = 1f)
    private val grassA = Material("grass_a", 0x3E9C48, roughness = 1f)
    private val grassB = Material("grass_b", 0x338B3E, roughness = 1f)
    private val square = Material("square", 0x6FA85A, roughness = 1f)
    private val clay = Material("clay", 0xC9A877, roughness = 1f)
    private val white = Material("pitch_line", 0xF4F4F4, roughness = 0.7f)
    private val wood = Material("stumps", 0xE8C88A, roughness = 0.6f)
    private val screen = Material("sight_screen", 0xF8FAFC, roughness = 0.8f)

    // Sizes in metres, from the Laws of Cricket.
    private const val WICKET = 10.06f // middle of the pitch to the stumps
    private const val POPPING = 1.22f // stumps to the batting crease
    private const val HALF_PITCH_WIDTH = 1.525f
    private const val RETURN_CREASE = 1.32f
    private const val STUMP_HEIGHT = 0.711f
    private const val INNER_CIRCLE = 27.43f

    private const val BOARD_DEPTH = 2.2f
    private const val SCREEN_HALF_WIDTH = 5f

    /** [apronDepth]: how far the ground runs beyond the boundary, to the front of the stands. */
    fun build(m: ModelBuilder, field: Field, apronDepth: Float, boardMaterials: List<Material>) {
        grass(m, field, apronDepth)
        markings(m, field)
        boundary(m, field, boardMaterials)
    }

    private fun at(field: Field, degrees: Float, beyond: Float, y: Float) =
        (Field.direction(degrees) * (field.radius(degrees) + beyond)).copy(y = y)

    private fun grass(m: ModelBuilder, field: Field, apronDepth: Float) {
        val n = 96
        val base = m.geo("pitch", apron)
        for (i in 0 until n) {
            // Only outside the boundary: layers on top of each other flicker when seen from far away.
            val from = 360f * i / n
            val to = 360f * (i + 1) / n
            base.quad(at(field, from, -0.3f, 0f), at(field, to, -0.3f, 0f), at(field, to, apronDepth, 0f), at(field, from, apronDepth, 0f), Vec3.UP)
        }
        // Mowing stripes, cut off at the boundary.
        val a = field.eastWest / 2f
        val b = field.northSouth / 2f
        fun half(x: Float) = b * sqrt((1f - (x / a) * (x / a)).coerceAtLeast(0f))
        val strips = 18
        // Cut at every stripe's edge, and closely enough near the ends (where it bends most) to follow the curve.
        val cuts = ((0..strips).map { -a + 2 * a * it / strips } + (0..n).map { -a * cos(Math.PI.toFloat() * it / n) }).sorted()
        for ((x0, x1) in cuts.zipWithNext()) {
            if (x1 - x0 < 0.001f) continue
            val stripe = (((x0 + x1) / 2f + a) / (2 * a) * strips).toInt()
            m.geo("pitch", if (stripe % 2 == 0) grassA else grassB).quad(
                Vec3(x0, 0.005f, -half(x0)), Vec3(x1, 0.005f, -half(x1)), Vec3(x1, 0.005f, half(x1)), Vec3(x0, 0.005f, half(x0)), Vec3.UP,
            )
        }
    }

    private fun markings(m: ModelBuilder, field: Field) {
        val along = Field.direction(field.pitchDegrees)
        val across = Field.direction(field.pitchDegrees + 90f)
        /** [l] metres along the pitch from its middle, [c] metres across it. */
        fun p(l: Float, c: Float, y: Float) = along * l + across * c + Vec3(0f, y, 0f)
        fun rect(g: Geometry, l0: Float, l1: Float, c0: Float, c1: Float, y: Float) =
            g.quad(p(l0, c0, y), p(l1, c0, y), p(l1, c1, y), p(l0, c1, y), Vec3.UP)

        rect(m.geo("pitch", square), -12.5f, 12.5f, -11f, 11f, 0.025f)
        rect(m.geo("pitch", clay), -WICKET - POPPING, WICKET + POPPING, -HALF_PITCH_WIDTH, HALF_PITCH_WIDTH, 0.045f)
        val lines = m.geo("pitch_lines", white)
        val stumps = m.geo("stumps", wood)
        val y = 0.06f
        val w = 0.04f
        for (s in listOf(-1f, 1f)) {
            val wicket = s * WICKET
            val popping = s * (WICKET - POPPING)
            rect(lines, wicket - w, wicket + w, -RETURN_CREASE, RETURN_CREASE, y)
            rect(lines, popping - w, popping + w, -1.83f, 1.83f, y)
            val behind = s * (WICKET + POPPING)
            for (c in listOf(-RETURN_CREASE, RETURN_CREASE)) rect(lines, minOf(popping, behind), maxOf(popping, behind), c - w, c + w, y)
            for (k in -1..1) stumps.beam(p(wicket, k * 0.095f, 0f), p(wicket, k * 0.095f, STUMP_HEIGHT), 0.045f)
            stumps.beam(p(wicket, -0.12f, STUMP_HEIGHT), p(wicket, 0.12f, STUMP_HEIGHT), 0.03f)
        }

        // The 30-yard circle: a half circle round each wicket, joined by straight lines, dashed.
        val ring = ArrayList<Vec3>()
        val steps = 40
        for (i in 0..steps) { val a = Math.PI.toFloat() * i / steps; ring += p(WICKET + sin(a) * INNER_CIRCLE, cos(a) * INNER_CIRCLE, y) }
        for (i in 0..steps) { val a = Math.PI.toFloat() * i / steps; ring += p(-WICKET - sin(a) * INNER_CIRCLE, -cos(a) * INNER_CIRCLE, y) }
        for (i in ring.indices) {
            val from = ring[i]
            val to = ring[(i + 1) % ring.size]
            val length = (to - from).length()
            if (length < 0.01f) continue
            val d = (to - from) * (1f / length)
            val side = Vec3(-d.z, 0f, d.x) * 0.09f
            val dashes = (length / 2.2f).toInt().coerceAtLeast(1)
            for (k in 0 until dashes) {
                val f = from + d * (length * k / dashes)
                val t = from + d * (length * (k + 0.55f) / dashes)
                lines.quad(f - side, t - side, t + side, f + side, Vec3.UP)
            }
        }
    }

    private fun boundary(m: ModelBuilder, field: Field, boardMaterials: List<Material>) {
        val rope = m.geo("boundary", white)
        val n = 120
        for (i in 0 until n) rope.beam(at(field, 360f * i / n, 0f, 0.1f), at(field, 360f * (i + 1) / n, 0f, 0.1f), 0.22f)

        // White screens behind each bowler's arm, low enough to see over from the front row.
        val ends = listOf(field.pitchDegrees, field.pitchDegrees + 180f)
        for (deg in ends) {
            val out = Field.direction(deg)
            val side = Field.direction(deg + 90f)
            val c = at(field, deg, BOARD_DEPTH - 0.3f, 0f)
            m.geo("sightscreens", screen).box({ x, y, z -> c + side * x + out * z + Vec3(0f, y, 0f) }, -SCREEN_HALF_WIDTH, SCREEN_HALF_WIDTH, 0.15f, 2.6f, -0.1f, 0.1f)
        }
        // Advertising boards all the way round, leaving room for the screens.
        val boards = 60
        for (i in 0 until boards) {
            val from = 360f * i / boards
            val to = 360f * (i + 0.94f) / boards
            val middle = (from + to) / 2f
            val reach = Math.toDegrees(((SCREEN_HALF_WIDTH + 4f) / field.radius(middle)).toDouble()).toFloat()
            if (ends.any { e -> abs(((middle - e) % 360f + 540f) % 360f - 180f) < reach }) continue
            val a = at(field, from, BOARD_DEPTH, 0f)
            val b = at(field, to, BOARD_DEPTH, 0f)
            val d = (b - a).normalized()
            val out = Field.direction(middle)
            m.geo("boards", boardMaterials[i % boardMaterials.size])
                .box({ x, y, z -> a + d * x + out * z + Vec3(0f, y, 0f) }, 0f, (b - a).length(), 0f, 0.9f, -0.1f, 0.1f)
        }
    }
}
