package com.example.ticketbooker.osm

import com.example.ticketbooker.api.StandDto
import com.example.ticketbooker.geometry.StadiumGeometry
import com.example.ticketbooker.geometry.StadiumGeometry.ROW_DEPTH
import com.example.ticketbooker.geometry.StadiumGeometry.ROW_RISE
import com.example.ticketbooker.model.Side
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A point on a local flat map, in metres: x = east, y = north. */
data class P(val x: Double, val y: Double) {
    operator fun plus(o: P) = P(x + o.x, y + o.y)
    operator fun minus(o: P) = P(x - o.x, y - o.y)
    operator fun times(k: Double) = P(x * k, y * k)
    infix fun dot(o: P) = x * o.x + y * o.y
    infix fun cross(o: P) = x * o.y - y * o.x
    fun length() = hypot(x, y)
}

typealias Ring = List<P>

/** A named polygon in local metres. [holes] are inner rings, e.g. the open middle of a stadium building. */
data class Shape(val ring: Ring, val name: String? = null, val holes: List<Ring> = emptyList()) {
    fun contains(p: P) = StadiumAnalysis.contains(ring, p) && holes.none { StadiumAnalysis.contains(it, p) }
}

/** What the importer found on the map, already projected to metres around the stadium. */
data class StadiumMap(
    /** Candidate pitches; the analysis picks the one in the middle. */
    val pitches: List<Shape>,
    /** Mapped grandstands (building=grandstand etc.). Preferred when they cover the ground. */
    val grandstands: List<Shape>,
    /** Outer outline of the stadium (building=stadium or leisure=stadium). */
    val outlines: List<Shape>,
)

/** The pitch as a rectangle: centre, unit vectors along its length (u) and across it (v), half sizes. */
data class PitchFrame(val center: P, val u: P, val v: P, val halfLength: Double, val halfWidth: Double)

/** What we measured behind one touchline or goal line. */
data class SideMeasure(
    val side: Side,
    /** Compass name of the direction the stand faces away from the pitch, e.g. "North". */
    val compass: String,
    /** Real metres, in the stand's own along axis, of the stretch that has seating. */
    val alongMin: Double,
    val alongMax: Double,
    /** Median distance from the pitch line to the front and back of the seating, metres. */
    val front: Double,
    val back: Double,
    val fromGrandstands: Boolean,
    val name: String?,
)

data class StandPlan(val stands: List<StandDto>, val sides: List<SideMeasure>, val pitch: PitchFrame, val notes: List<String>)

/**
 * Turns real stadium outlines into our stand layout.
 *
 * Our 3D model has a standard 105 x 68 m pitch with up to two tiers per side. The real pitch is
 * lined up with it, then the seating is measured by casting rays outward from the pitch lines
 * every [SAMPLE_STEP] metres. The result keeps the real stadium's shape (which sides have stands,
 * how long and deep they are, open corners) while fitting what our renderer can draw.
 */
object StadiumAnalysis {

    private const val SAMPLE_STEP = 2.0
    private const val MAX_RAY = 160.0
    /** Seating closer than this to the pitch is runoff, not seats. */
    private const val MIN_SETBACK = 5.0
    /** A stretch thinner than this isn't a stand (a wall, a walkway). */
    private const val MIN_STAND_DEPTH = 6.0
    /** Gap between the lower and upper tier (concourse, boxes). */
    private const val TIER_GAP = 2.5f
    /** Deeper than this and the stand gets an upper tier. */
    private const val TWO_TIER_DEPTH = 26.0

    /** Picks the pitch nearest the middle of the stadium with a football-sized area. */
    fun choosePitch(map: StadiumMap): Shape {
        val middle = (map.outlines + map.grandstands).flatMap { it.ring }.ifEmpty { map.pitches.flatMap { it.ring } }.let(::centroid)
        return map.pitches
            .filter { area(it.ring) in 3_000.0..14_000.0 }
            .ifEmpty { map.pitches }
            .minByOrNull { (centroid(it.ring) - middle).length() }
            ?: error("No pitch (leisure=pitch) found inside the stadium")
    }

    /**
     * Minimum-area rectangle around the pitch. v is chosen to point roughly south, so our SOUTH
     * stand really is the southern one, and the frame keeps our world's handedness (x east, z south).
     */
    fun pitchFrame(pitch: Ring): PitchFrame {
        val hull = convexHull(pitch)
        var best: PitchFrame? = null
        var bestArea = Double.MAX_VALUE
        for (i in hull.indices) {
            val e = hull[(i + 1) % hull.size] - hull[i]
            val len = e.length()
            if (len < 1e-6) continue
            val a = e * (1 / len)
            val b = P(-a.y, a.x)
            val pa = hull.map { it dot a }
            val pb = hull.map { it dot b }
            val w = pa.max() - pa.min()
            val h = pb.max() - pb.min()
            if (w * h < bestArea) {
                bestArea = w * h
                val c = a * ((pa.max() + pa.min()) / 2) + b * ((pb.max() + pb.min()) / 2)
                best = if (w >= h) PitchFrame(c, a, b, w / 2, h / 2) else PitchFrame(c, b, a, h / 2, w / 2)
            }
        }
        var f = best ?: error("Pitch outline is degenerate")
        // v = u turned clockwise (east -> south) keeps x-east/z-south handedness; flip u so v points south.
        fun clockwise(u: P) = P(u.y, -u.x)
        var u = f.u
        if (clockwise(u).y > 0) u = u * -1.0
        f = f.copy(u = u, v = clockwise(u))
        return f
    }

    /** A point at [along] along the side's line, [depth] metres out from it (same convention as StadiumGeometry.point). */
    private fun sidePoint(f: PitchFrame, side: Side, along: Double, depth: Double): P {
        val (x, z) = when (side) {
            Side.SOUTH -> along to f.halfWidth + depth
            Side.NORTH -> -along to -(f.halfWidth + depth)
            Side.EAST -> f.halfLength + depth to -along
            Side.WEST -> -(f.halfLength + depth) to along
            Side.CORNER -> error("not a side")
        }
        return f.center + f.u * x + f.v * z
    }

    private fun outward(f: PitchFrame, side: Side): P = when (side) {
        Side.SOUTH -> f.v
        Side.NORTH -> f.v * -1.0
        Side.EAST -> f.u
        Side.WEST -> f.u * -1.0
        Side.CORNER -> error("not a side")
    }

    private fun compass(dir: P): String {
        val bearing = (Math.toDegrees(atan2(dir.x, dir.y)) + 360) % 360
        return listOf("North", "East", "South", "West")[(((bearing + 45) % 360) / 90).toInt()]
    }

    /** The stretches (start, end) of the ray from [o] along [d] that lie inside any of [shapes], merged. */
    private fun insideIntervals(o: P, d: P, shapes: List<Shape>): List<Pair<Double, Double>> {
        val all = ArrayList<Pair<Double, Double>>()
        for (shape in shapes) {
            val hits = ArrayList<Double>()
            for (ring in listOf(shape.ring) + shape.holes) for (i in ring.indices) {
                val a = ring[i]
                val b = ring[(i + 1) % ring.size]
                val e = b - a
                val denom = d cross e
                if (abs(denom) < 1e-9) continue
                val t = ((a - o) cross e) / denom
                val s = ((a - o) cross d) / denom
                if (t >= 0 && t <= MAX_RAY && s >= 0 && s < 1) hits += t
            }
            hits.sort()
            var inside = shape.contains(o)
            var start = 0.0
            for (t in hits) {
                if (inside) all += start to t else start = t
                inside = !inside
            }
            if (inside) all += start to MAX_RAY
        }
        all.sortBy { it.first }
        val merged = ArrayList<Pair<Double, Double>>()
        for (iv in all) {
            val last = merged.lastOrNull()
            if (last != null && iv.first <= last.second + 1.0) merged[merged.lastIndex] = last.first to maxOf(last.second, iv.second)
            else merged += iv
        }
        return merged
    }

    /** Measures the seating behind one side of the pitch, or null if that side has none. */
    fun measure(f: PitchFrame, side: Side, shapes: List<Shape>, fromGrandstands: Boolean): SideMeasure? {
        val half = if (side == Side.NORTH || side == Side.SOUTH) f.halfLength else f.halfWidth
        val dir = outward(f, side)
        class Sample(val along: Double, val front: Double, val back: Double)
        val samples = ArrayList<Sample?>()
        var along = -half
        while (along <= half + 1e-6) {
            val o = sidePoint(f, side, along, 0.0)
            val iv = insideIntervals(o, dir, shapes).firstOrNull { it.second - maxOf(it.first, MIN_SETBACK) >= MIN_STAND_DEPTH }
            samples += iv?.let { Sample(along, it.first, it.second) }
            along += SAMPLE_STEP
        }
        // Longest unbroken run of samples with seating behind them.
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < samples.size) {
            if (samples[i] == null) { i++; continue }
            var j = i
            while (j < samples.size && samples[j] != null) j++
            if (j - i > bestLen) { bestLen = j - i; bestStart = i }
            i = j
        }
        if (bestLen * SAMPLE_STEP < half * 0.6) return null // less than 30% of the side: no real stand
        val run = samples.subList(bestStart, bestStart + bestLen).filterNotNull()
        val name = if (!fromGrandstands) null else {
            val mid = sidePoint(f, side, (run.first().along + run.last().along) / 2, (median(run.map { it.front }) + median(run.map { it.back })) / 2)
            shapes.firstOrNull { it.name != null && it.contains(mid) }?.name
        }
        return SideMeasure(
            side, compass(dir), run.first().along, run.last().along,
            median(run.map { it.front }), median(run.map { it.back }), fromGrandstands, name,
        )
    }

    /**
     * Full plan: measure each side, then lay out rows within it. [maxRowsPerTier] caps the seat
     * count: real bowls hold tens of thousands of seats, more than a phone should draw one by one.
     */
    fun plan(map: StadiumMap, maxRowsPerTier: Int = 20): StandPlan {
        val notes = ArrayList<String>()
        val frame = pitchFrame(choosePitch(map).ring)
        notes += "Pitch measured at %.0f x %.0f m; drawn as the standard 105 x 68 m.".format(frame.halfLength * 2, frame.halfWidth * 2)

        fun measureAll(shapes: List<Shape>, fromGrandstands: Boolean) =
            Side.entries.filter { it != Side.CORNER }.mapNotNull { measure(frame, it, shapes, fromGrandstands) }

        val fromStands = if (map.grandstands.isEmpty()) emptyList() else measureAll(map.grandstands, true)
        val sides = if (fromStands.size >= 2 || map.outlines.isEmpty()) {
            notes += "Stand shapes from ${map.grandstands.size} mapped grandstand(s)."
            fromStands
        } else {
            notes += if (map.outlines.any { it.holes.isNotEmpty() }) {
                "Stand depth from the stadium building's inner and outer edges."
            } else {
                "No separate grandstands mapped; stand depth estimated from the stadium's outer wall."
            }
            measureAll(map.outlines, false)
        }
        if (sides.isEmpty()) error("Found no seating around the pitch")

        val stands = ArrayList<StandDto>()
        for (m in sides) {
            val isLong = m.side == Side.NORTH || m.side == Side.SOUTH
            // Scale the real along-range onto our standard pitch, keeping a little room for the corners.
            val realHalf = if (isLong) frame.halfLength else frame.halfWidth
            val ourHalf = if (isLong) StadiumGeometry.HALF_LENGTH - 2.5f else StadiumGeometry.HALF_WIDTH - 3f
            val aMin = (m.alongMin / realHalf * ourHalf).toFloat().coerceIn(-ourHalf, ourHalf)
            val aMax = (m.alongMax / realHalf * ourHalf).toFloat().coerceIn(-ourHalf, ourHalf)
            val front = maxOf(m.front, MIN_SETBACK).toFloat().coerceAtMost(25f)
            // An outer wall includes concourses and stairs; a grandstand outline is mostly seating.
            val usable = (m.back - front) * (if (m.fromGrandstands) 0.95 else 0.8)
            val perRow = ((aMax - aMin) / StadiumGeometry.SEAT_SPACING).toInt()
            if (perRow < 10 || usable < MIN_STAND_DEPTH) continue

            val base = m.name ?: "${m.compass} Stand"
            val id = base.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val price = if (isLong) 110 else 65
            val twoTier = usable > TWO_TIER_DEPTH
            val lowerRows = min(maxRowsPerTier, ((if (twoTier) usable * 0.45 else usable) / ROW_DEPTH).roundToInt()).coerceAtLeast(4)
            val lowerHeight = 0.8f
            stands += StandDto(
                id = "$id-lower".takeIf { twoTier } ?: id,
                name = if (twoTier) "$base · Lower" else base,
                side = m.side, tier = 0, alongMin = aMin, alongMax = aMax,
                rows = lowerRows, seatsPerRow = perRow, startDepth = front, startHeight = lowerHeight, price = price,
            )
            if (twoTier) {
                val upperDepth = front + lowerRows * ROW_DEPTH + TIER_GAP
                val rest = usable - (upperDepth - front)
                val upperRows = min(maxRowsPerTier, (rest / ROW_DEPTH).roundToInt())
                if (upperRows >= 4) {
                    stands += StandDto(
                        id = "$id-upper", name = "$base · Upper", side = m.side, tier = 1,
                        alongMin = aMin, alongMax = aMax, rows = upperRows, seatsPerRow = perRow,
                        startDepth = upperDepth, startHeight = lowerHeight + lowerRows * ROW_RISE + 3.5f,
                        price = ((price * 0.7) / 5).roundToInt() * 5,
                    )
                }
            }
        }
        // Make the best side the "main" one: deepest long stand costs a bit more.
        val main = sides.filter { it.side == Side.NORTH || it.side == Side.SOUTH }.maxByOrNull { it.back - it.front }?.side
        val priced = stands.map { if (it.side == main) it.copy(price = it.price + 10) else it }
        if (stands.any { it.rows == maxRowsPerTier }) notes += "Rows capped at $maxRowsPerTier per tier to keep the 3D view fast."
        return StandPlan(priced, sides, frame, notes)
    }

    // ---------- polygon helpers ----------

    fun area(r: Ring): Double {
        var s = 0.0
        for (i in r.indices) s += r[i] cross r[(i + 1) % r.size]
        return abs(s) / 2
    }

    fun centroid(r: List<P>): P = if (r.isEmpty()) P(0.0, 0.0) else P(r.sumOf { it.x } / r.size, r.sumOf { it.y } / r.size)

    fun contains(r: Ring, p: P): Boolean {
        var inside = false
        var j = r.lastIndex
        for (i in r.indices) {
            val a = r[i]
            val b = r[j]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        return inside
    }

    private fun convexHull(points: List<P>): List<P> {
        val pts = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        if (pts.size < 3) return pts
        fun half(seq: List<P>): List<P> {
            val h = ArrayList<P>()
            for (p in seq) {
                while (h.size >= 2 && (h[h.size - 1] - h[h.size - 2]) cross (p - h[h.size - 2]) <= 0) h.removeAt(h.size - 1)
                h += p
            }
            return h
        }
        val lower = half(pts)
        val upper = half(pts.reversed())
        return lower.dropLast(1) + upper.dropLast(1)
    }

    private fun median(v: List<Double>) = v.sorted().let { it[it.size / 2] }

    /** Rotates [p] around the origin by [deg] degrees (used by tests to build tilted stadiums). */
    fun rotate(p: P, deg: Double): P {
        val r = Math.toRadians(deg)
        return P(p.x * cos(r) - p.y * sin(r), p.x * sin(r) + p.y * cos(r))
    }
}
