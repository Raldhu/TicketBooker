package com.ticket.booker3d.osm

import com.ticket.booker3d.api.RingStandDto
import com.ticket.booker3d.api.StandDto
import com.ticket.booker3d.data.RingStands
import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.geometry.StadiumGeometry.ROW_DEPTH
import com.ticket.booker3d.geometry.StadiumGeometry.ROW_RISE
import com.ticket.booker3d.model.Field
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.Sport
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
data class Shape(
    val ring: Ring,
    val name: String? = null,
    val holes: List<Ring> = emptyList(),
    /** Where it is on the map, e.g. "way/123". */
    val ref: String? = null,
    /** OpenStreetMap's sport tag, e.g. "soccer" or "soccer;cricket". */
    val sport: String? = null,
) {
    fun contains(p: P) = StadiumAnalysis.contains(ring, p) && holes.none { StadiumAnalysis.contains(it, p) }
}

/** What the importer found on the map, already projected to metres around the stadium. */
data class StadiumMap(
    /** The stadium's own field (see [StadiumAnalysis.chooseField]). */
    val pitch: Shape,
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

/** A cricket ground's field and curved stands. */
data class RingPlan(val field: Field, val ring: List<RingStandDto>, val notes: List<String>)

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

    /** Smaller mapped "pitches" are nets, courts and warm-up areas. */
    private const val MIN_FIELD_AREA = 3_000.0
    /** With no stadium outline to go by, the field must be this close to the stadium's map position. */
    private const val MAX_OFFSET = 60.0

    /**
     * Picks the stadium's own field out of everything mapped nearby, or stops with an explanation.
     * Neighbouring grounds are often closer to the expected size than the right one, so a guess
     * here would quietly import a different stadium.
     *
     * [stadium] is the outline of the stadium that was asked for, if it's mapped, and [center] its
     * position. [wanted] (e.g. "way/123", from --pitch) overrides the choice. [sport] is the
     * stadium's own sport tag, which decides between two fields mapped on the same spot.
     */
    fun chooseField(fields: List<Shape>, stadium: Ring?, center: P, wanted: String? = null, sport: String? = null): Shape {
        val middle = stadium?.let(::areaCentroid) ?: center
        fun distance(s: Shape) = (areaCentroid(s.ring) - middle).length()
        fun list(shapes: List<Shape>) = shapes.sortedBy(::distance).take(6).joinToString("") {
            "\n  --pitch %s  %s, %s, %.0f m² and %.0f m from the stadium's centre".format(it.ref, it.name ?: "(unnamed)", it.sport ?: "sport not mapped", area(it.ring), distance(it))
        }
        if (wanted != null) {
            return fields.firstOrNull { it.ref == wanted } ?: error("There is no field $wanted near this stadium. Fields nearby:" + list(fields))
        }
        val big = fields.filter { area(it.ring) >= MIN_FIELD_AREA }
        val inside = big.filter { f -> if (stadium != null) contains(stadium, areaCentroid(f.ring)) else distance(f) <= MAX_OFFSET }.sortedBy(::distance)
        val nearest = inside.firstOrNull() ?: error(
            if (big.isEmpty()) "No field (leisure=pitch) is mapped at this stadium, so there is nothing to line the stands up with."
            else "No field is mapped inside this stadium. If one of these is its field, run again with:" + list(big),
        )
        // The same ground is sometimes mapped once per sport: those share a centre.
        val (same, others) = inside.partition { (areaCentroid(it.ring) - areaCentroid(nearest.ring)).length() < 15 }
        val rival = others.firstOrNull()
        if (rival != null && distance(rival) < 2 * maxOf(distance(nearest), 10.0)) {
            error("Several fields are mapped inside this stadium and it isn't clear which one is its own. Run again with one of:" + list(inside))
        }
        val cricketFirst = isCricket(sport) && !isFootball(sport)
        return same.firstOrNull { if (cricketFirst) isCricket(it.sport) else isFootball(it.sport) } ?: nearest
    }

    private fun sports(tag: String?) = tag.orEmpty().split(';').map { it.trim() }
    private fun isFootball(tag: String?) = sports(tag).any { it in setOf("soccer", "football", "multi") }
    private fun isCricket(tag: String?) = "cricket" in sports(tag)

    /** Which kind of ground [field] is, or null if it's neither a football pitch nor a cricket field. */
    fun sportOf(field: Shape): Sport? {
        val (length, width) = pitchFrame(field.ring).let { it.halfLength * 2 to it.halfWidth * 2 }
        val footballSize = length in 85.0..130.0 && width in 45.0..95.0
        val cricketSize = length in 100.0..200.0 && width in 90.0..200.0
        return when {
            footballSize && (field.sport == null || isFootball(field.sport)) -> Sport.FOOTBALL
            cricketSize && isCricket(field.sport) -> Sport.CRICKET
            else -> null
        }
    }

    /** What [field] is, for explaining why it can't be used. */
    fun describe(field: Shape): String {
        val f = pitchFrame(field.ring)
        return "%.0f x %.0f m, %s".format(f.halfLength * 2, f.halfWidth * 2, field.sport?.let { "mapped for ${it.replace('_', ' ').replace(";", " and ")}" } ?: "sport not mapped")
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
        val frame = pitchFrame(map.pitch.ring)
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
        val usedIds = HashSet<String>()
        for (m in sides) {
            val isLong = m.side == Side.NORTH || m.side == Side.SOUTH
            // Scale the real along-range onto our standard pitch, keeping a little room for the corners.
            val realHalf = if (isLong) frame.halfLength else frame.halfWidth
            val ourHalf = if (isLong) StadiumGeometry.HALF_LENGTH - 2.5f else StadiumGeometry.HALF_WIDTH - 3f
            val aMin = (m.alongMin / realHalf * ourHalf).toFloat().coerceIn(-ourHalf, ourHalf)
            val aMax = (m.alongMax / realHalf * ourHalf).toFloat().coerceIn(-ourHalf, ourHalf)
            val front = maxOf(m.front, MIN_SETBACK).toFloat().coerceAtMost(25f)
            val usable = (m.back - front) * seatingShare(m.fromGrandstands)
            val perRow = ((aMax - aMin) / StadiumGeometry.SEAT_SPACING).toInt()
            if (perRow < 10 || usable < MIN_STAND_DEPTH) continue

            val base = m.name ?: "${m.compass} Stand"
            // Two sides can share a mapped name (one stand around a corner), and names in other
            // scripts leave nothing usable, so fall back on the direction.
            val slug = base.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val direction = m.compass.lowercase()
            val id = listOf(slug, "$slug-$direction", "$direction-stand", "${m.side.name.lowercase()}-side")
                .first { it.isNotEmpty() && !it.startsWith("-") && usedIds.add(it) }
            val price = if (isLong) 110 else 65
            val lowerHeight = 0.8f
            val tiers = tiers(front, lowerHeight, usable, maxRowsPerTier)
            val lowerRows = tiers[0].rows
            // An upper tier too shallow to build still leaves the lower one named as a lower tier.
            val twoTier = usable > TWO_TIER_DEPTH
            stands += StandDto(
                id = "$id-lower".takeIf { twoTier } ?: id,
                name = if (twoTier) "$base · Lower" else base,
                side = m.side, tier = 0, alongMin = aMin, alongMax = aMax,
                rows = lowerRows, seatsPerRow = perRow, startDepth = front, startHeight = lowerHeight, price = price,
            )
            tiers.getOrNull(1)?.let { upper ->
                stands += StandDto(
                    id = "$id-upper", name = "$base · Upper", side = m.side, tier = 1,
                    alongMin = aMin, alongMax = aMax, rows = upper.rows, seatsPerRow = perRow,
                    startDepth = upper.depth, startHeight = upper.height, price = upperPrice(price),
                )
            }
        }
        // Make the best side the "main" one: deepest long stand costs a bit more.
        val main = sides.filter { it.side == Side.NORTH || it.side == Side.SOUTH }.maxByOrNull { it.back - it.front }?.side
        val priced = stands.map { if (it.side == main) it.copy(price = it.price + 10) else it }
        if (stands.any { it.rows == maxRowsPerTier }) notes += "Rows capped at $maxRowsPerTier per tier to keep the 3D view fast."
        return StandPlan(priced, sides, frame, notes)
    }

    /** An outer wall includes concourses and stairs; a grandstand outline is mostly seating. */
    private fun seatingShare(fromGrandstands: Boolean) = if (fromGrandstands) 0.95 else 0.8

    private fun upperPrice(lower: Int) = ((lower * 0.7) / 5).roundToInt() * 5

    private class Tier(val rows: Int, val depth: Float, val height: Float)

    /** Splits [usable] metres of seating into one or two tiers. The upper one starts behind and above the lower. */
    private fun tiers(front: Float, height: Float, usable: Double, maxRows: Int): List<Tier> {
        val two = usable > TWO_TIER_DEPTH
        val lowerRows = min(maxRows, ((if (two) usable * 0.45 else usable) / ROW_DEPTH).roundToInt()).coerceAtLeast(4)
        val lower = Tier(lowerRows, front, height)
        if (!two) return listOf(lower)
        val upperDepth = front + lowerRows * ROW_DEPTH + TIER_GAP
        val upperRows = min(maxRows, ((usable - (upperDepth - front)) / ROW_DEPTH).roundToInt())
        return if (upperRows < 4) listOf(lower) else listOf(lower, Tier(upperRows, upperDepth, height + lowerRows * ROW_RISE + 3.5f))
    }

    // ---------- cricket grounds ----------

    private const val RING_STEP = 5
    private val SECTORS = listOf("North", "North-East", "East", "South-East", "South", "South-West", "West", "North-West")
    /** Clears the sight screens and boards, and lets the front row see over them. */
    private const val RING_FIRST_ROW_HEIGHT = 2.2f

    /**
     * Lays out a cricket ground: the seating is measured outward from the middle of the field every
     * [RING_STEP] degrees, then joined into stands, by name where grandstands are mapped and by
     * compass direction (an eighth of the ground each) where they aren't.
     */
    fun planRing(map: StadiumMap, maxRowsPerTier: Int = 20): RingPlan {
        val notes = ArrayList<String>()
        val center = areaCentroid(map.pitch.ring)
        val field = Field(
            Sport.CRICKET,
            eastWest = map.pitch.ring.let { r -> r.maxOf { it.x } - r.minOf { it.x } }.toFloat(),
            northSouth = map.pitch.ring.let { r -> r.maxOf { it.y } - r.minOf { it.y } }.toFloat(),
        )
        notes += "Cricket field measured at %.0f m (east-west) x %.0f m (north-south).".format(field.eastWest, field.northSouth)

        /** Seating seen in one direction, in metres beyond the boundary. */
        class Sample(val key: String, val front: Double, val back: Double)
        fun look(degrees: Int, shapes: List<Shape>, useNames: Boolean): Sample? {
            val d = Field.direction(degrees.toFloat()).let { P(it.x.toDouble(), -it.z.toDouble()) }
            val edge = field.radius(degrees.toFloat()).toDouble()
            val (from, to) = insideIntervals(center, d, shapes)
                .map { maxOf(it.first - edge, MIN_SETBACK) to it.second - edge }
                .firstOrNull { it.second - it.first >= MIN_STAND_DEPTH } ?: return null
            val name = if (useNames) shapes.firstOrNull { it.name != null && it.contains(center + d * (edge + (from + to) / 2)) }?.name else null
            return Sample(name ?: "${SECTORS[((degrees + 22) % 360) / 45]} Stand", from, to)
        }
        val directions = (0 until 360 step RING_STEP).toList()
        val fromStands = directions.map { look(it, map.grandstands, true) }
        val mapped = fromStands.count { it != null } >= directions.size * 0.3
        val samples = if (mapped) fromStands else directions.map { look(it, map.outlines, false) }
        notes += when {
            mapped -> "Stand shapes from ${map.grandstands.size} mapped grandstand(s)."
            map.outlines.any { it.holes.isNotEmpty() } -> "Stand depth from the stadium building's inner and outer edges; stands named by direction."
            else -> "Stand depth estimated from the stadium's outer wall; stands named by direction."
        }

        // Join neighbouring directions of the same stand, starting where one stand ends so none is cut at north.
        val n = samples.size
        val first = (0 until n).firstOrNull { samples[it]?.key != samples[(it + n - 1) % n]?.key } ?: 0
        val runs = ArrayList<MutableList<Int>>()
        for (k in 0 until n) {
            val i = (first + k) % n
            if (samples[i] == null) continue
            val last = runs.lastOrNull()
            if (last != null && (last.last() + 1) % n == i && samples[last.last()]!!.key == samples[i]!!.key) last += i else runs += mutableListOf(i)
        }
        val usedIds = HashSet<String>()
        val ring = ArrayList<RingStandDto>()
        for (run in runs.filter { it.size >= 2 }) { // under 10 degrees: a gate or a scoreboard
            val here = run.map { samples[it]!! }
            val front = median(here.map { it.front }).toFloat().coerceAtMost(25f)
            val usable = (median(here.map { it.back }) - front) * seatingShare(mapped)
            if (usable < MIN_STAND_DEPTH) continue
            val name = here.first().key
            val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "stand" }
            val id = generateSequence(1) { it + 1 }.map { if (it == 1) slug else "$slug-part-$it" }.first { usedIds.add(it) }
            val from = Math.floorMod(run.first() * RING_STEP * 2 - RING_STEP, 720) / 2f
            val to = Math.floorMod(run.last() * RING_STEP * 2 + RING_STEP, 720) / 2f
            // Behind the bowler's arm (either end of the strip) is the view people pay most for.
            val middle = Field.direction(from + RingStands.span(RingStandDto(id, name, 0, from, to, 1, 0f, 0f, 1)) / 2f)
            val price = if (abs(middle.z) > 0.85f) 110 else 80
            val tiers = tiers(front, RING_FIRST_ROW_HEIGHT, usable, maxRowsPerTier)
            tiers.forEachIndexed { t, tier ->
                ring += RingStandDto(
                    id = if (tiers.size == 1) id else id + if (t == 0) "-lower" else "-upper",
                    name = if (tiers.size == 1) name else name + if (t == 0) " · Lower" else " · Upper",
                    tier = t, fromDegrees = from, toDegrees = to, rows = tier.rows,
                    startDepth = tier.depth, startHeight = tier.height, price = if (t == 0) price else upperPrice(price),
                )
            }
        }
        if (ring.isEmpty()) error("Found no seating around the field")
        if (ring.any { it.rows == maxRowsPerTier }) notes += "Rows capped at $maxRowsPerTier per tier to keep the 3D view fast."
        return RingPlan(field, ring, notes)
    }

    // ---------- polygon helpers ----------

    fun area(r: Ring): Double {
        var s = 0.0
        for (i in r.indices) s += r[i] cross r[(i + 1) % r.size]
        return abs(s) / 2
    }

    fun centroid(r: List<P>): P = if (r.isEmpty()) P(0.0, 0.0) else P(r.sumOf { it.x } / r.size, r.sumOf { it.y } / r.size)

    /** The middle of the area itself; unlike [centroid], not pulled towards closely spaced points. */
    fun areaCentroid(r: Ring): P {
        val o = r.first() // work near the origin to keep precision
        var a = 0.0
        var c = P(0.0, 0.0)
        for (i in r.indices) {
            val p = r[i] - o
            val q = r[(i + 1) % r.size] - o
            val w = p cross q
            a += w
            c += (p + q) * w
        }
        return if (abs(a) < 1e-9) centroid(r) else o + c * (1 / (3 * a))
    }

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
