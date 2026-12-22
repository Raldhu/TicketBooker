package com.ticket.booker3d.model3d

import com.ticket.booker3d.data.CornerStands
import com.ticket.booker3d.data.Dugouts

import com.ticket.booker3d.geometry.BowlGeometry
import com.ticket.booker3d.geometry.BowlGeometry.local
import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.geometry.StadiumGeometry.HALF_LENGTH
import com.ticket.booker3d.geometry.StadiumGeometry.HALF_WIDTH
import com.ticket.booker3d.geometry.Vec3
import com.ticket.booker3d.model.Field
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.Sport
import com.ticket.booker3d.model.Stand
import com.ticket.booker3d.model.Venue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Builds the venue's static 3D model (everything except seats) from its layout, so the model
 * always lines up with the seat IDs the booking server uses.
 *
 * Nodes are named `stand:<standId>`, `roof:<standId>`, `roof:corners`, `corners`, `pitch`, `masts`, and so on.
 */
object StadiumModelBuilder {

    private val footballMasts = listOf(
        Vec3(HALF_LENGTH + 34f, 0f, HALF_WIDTH + 30f), Vec3(-HALF_LENGTH - 34f, 0f, HALF_WIDTH + 30f),
        Vec3(HALF_LENGTH + 34f, 0f, -HALF_WIDTH - 30f), Vec3(-HALF_LENGTH - 34f, 0f, -HALF_WIDTH - 30f),
    )
    const val MAST_HEIGHT = 62f

    /** Positions of the four floodlight masts; the app adds spot lights at the same places. */
    fun mastBases(venue: Venue): List<Vec3> = when (venue.field.sport) {
        Sport.FOOTBALL -> footballMasts
        // Between the ends of the pitch and square of it, clear of the stands and their pylons.
        Sport.CRICKET -> (BowlGeometry.extent(venue) + 14f).let { r -> listOf(45f, 135f, 225f, 315f).map { Field.direction(it) * r } }
    }

    private object M {
        val ground = Material("ground", 0x1B2230, roughness = 0.95f)
        val runoff = Material("runoff", 0x2B6F35, roughness = 1f)
        val grassA = Material("grass_a", 0x3E9C48, roughness = 1f)
        val grassB = Material("grass_b", 0x338B3E, roughness = 1f)
        val line = Material("pitch_line", 0xF4F4F4, roughness = 0.7f)
        val goalFrame = Material("goal_frame", 0xFFFFFF, metallic = 0.3f, roughness = 0.3f)
        val net = Material("goal_net", 0xFFFFFF, alpha = 0.3f, roughness = 1f)
        val tread = Material("concrete", 0x9097A2, roughness = 0.9f)
        val riser = Material("concrete_dark", 0x5D646F, roughness = 0.9f)
        val facade = Material("facade", 0x3B4556, metallic = 0.5f, roughness = 0.45f)
        val soffit = Material("soffit", 0x2A303B, roughness = 0.9f)
        val cornerLower = Material("corner_seats_lower", 0x2D5BA8, roughness = 0.6f)
        val cornerUpper = Material("corner_seats_upper", 0x3B4352, roughness = 0.6f)
        val roof = Material("roof_membrane", 0xE9EDF3, roughness = 0.55f)
        val stairs = Material("stairs", 0xB4BAC4, roughness = 0.85f)
        val nosing = Material("stair_nosing", 0xF2C94C, roughness = 0.6f)
        val dugoutShell = Material("dugout_shell", 0x1E2633, metallic = 0.3f, roughness = 0.5f)
        val dugoutGlass = Material("dugout_glass", 0xCFE3F7, alpha = 0.35f, metallic = 0.1f, roughness = 0.1f)
        val benchSeat = Material("bench_seat", 0x30394A, roughness = 0.6f)
        val homeKit = Material("kit_home", 0xC8102E, roughness = 0.85f)
        val awayKit = Material("kit_away", 0xF2F2F2, roughness = 0.85f)
        val staffKit = Material("kit_staff", 0x111827, roughness = 0.85f)
        val skin = Material("bench_skin", 0xC68C5C, roughness = 0.7f)
        val steel = Material("steel", 0xA3ACB7, metallic = 0.85f, roughness = 0.35f)
        val lamp = Material("floodlight", 0xFFF6DA, emissive = 0xFFF6DA, emissiveStrength = 40f)
        val ribbon = Material("led_ribbon", 0x1D4ED8, emissive = 0x2563EB, emissiveStrength = 6f)
        val boards = listOf(0x1E88E5L, 0xE53935L, 0xFFB300L, 0x00BFA5L, 0x7C4DFFL).mapIndexed { i, c ->
            Material("board_$i", c, emissive = c, emissiveStrength = 8f, roughness = 0.4f)
        }
    }

    fun build(venue: Venue): ByteArray {
        val m = ModelBuilder()
        // An oval's grass is one big layer; keep the ground well below so the two don't flicker.
        ground(m, if (venue.field.sport == Sport.CRICKET) -0.15f else -0.02f)
        when (venue.field.sport) {
            Sport.FOOTBALL -> {
                pitch(m)
                goals(m)
                boards(m)
                dugouts(m, venue)
            }
            Sport.CRICKET -> CricketField.build(m, venue.field, apronDepth = venue.stands.minOfOrNull { it.startDepth } ?: 5f, M.boards)
        }
        venue.stands.forEach { stand(m, venue, it) }
        corners(m, venue)
        roofs(m, venue)
        masts(m, venue)
        return m.toGlb()
    }

    private fun ground(m: ModelBuilder, y: Float) {
        val g = 420f
        flat(m.geo("ground", M.ground), -g, -g, g, g, y)
    }

    private fun flat(geo: Geometry, x0: Float, z0: Float, x1: Float, z1: Float, y: Float) =
        geo.quad(Vec3(x0, y, z0), Vec3(x1, y, z0), Vec3(x1, y, z1), Vec3(x0, y, z1), Vec3.UP)

    private fun pitch(m: ModelBuilder) {
        flat(m.geo("pitch", M.runoff), -HALF_LENGTH - 7f, -HALF_WIDTH - 6f, HALF_LENGTH + 7f, HALF_WIDTH + 6f, 0f)
        val px = HALF_LENGTH + 3f; val pz = HALF_WIDTH + 3f
        val strips = 18
        for (i in 0 until strips) {
            val x0 = -px + 2 * px * i / strips
            val x1 = -px + 2 * px * (i + 1) / strips
            flat(m.geo("pitch", if (i % 2 == 0) M.grassA else M.grassB), x0, -pz, x1, pz, 0.005f)
        }

        val lines = m.geo("pitch_lines", M.line)
        val y = 0.012f
        val w = 0.06f
        fun seg(x1: Float, z1: Float, x2: Float, z2: Float) {
            val d = Vec3(x2 - x1, 0f, z2 - z1).normalized()
            val n = Vec3(-d.z, 0f, d.x) * w
            val a = Vec3(x1, y, z1); val b = Vec3(x2, y, z2)
            lines.quad(a - n, b - n, b + n, a + n, Vec3.UP)
        }
        fun rect(x1: Float, z1: Float, x2: Float, z2: Float) { seg(x1, z1, x2, z1); seg(x2, z1, x2, z2); seg(x2, z2, x1, z2); seg(x1, z2, x1, z1) }
        fun arc(cx: Float, r: Float, keep: (Float) -> Boolean = { true }) {
            val n = 64
            for (i in 0 until n) {
                val a = 2 * PI.toFloat() * i / n; val b = 2 * PI.toFloat() * (i + 1) / n
                val x1 = cx + cos(a) * r; val x2 = cx + cos(b) * r
                if (keep(x1) && keep(x2)) seg(x1, sin(a) * r, x2, sin(b) * r)
            }
        }
        fun spot(cx: Float) {
            val n = 12; val r = 0.22f
            for (i in 0 until n) {
                val a = 2 * PI.toFloat() * i / n; val b = 2 * PI.toFloat() * (i + 1) / n
                lines.face(listOf(Vec3(cx, y, 0f), Vec3(cx + cos(a) * r, y, sin(a) * r), Vec3(cx + cos(b) * r, y, sin(b) * r)), Vec3.UP)
            }
        }
        rect(-HALF_LENGTH, -HALF_WIDTH, HALF_LENGTH, HALF_WIDTH)
        seg(0f, -HALF_WIDTH, 0f, HALF_WIDTH)
        arc(0f, 9.15f); spot(0f)
        for (s in listOf(-1f, 1f)) {
            rect(s * HALF_LENGTH, -20.16f, s * (HALF_LENGTH - 16.5f), 20.16f)
            rect(s * HALF_LENGTH, -9.16f, s * (HALF_LENGTH - 5.5f), 9.16f)
            val penaltySpot = s * (HALF_LENGTH - 11f)
            spot(penaltySpot)
            arc(penaltySpot, 9.15f) { x -> abs(x) < HALF_LENGTH - 16.5f }
        }
    }

    private fun goals(m: ModelBuilder) {
        val frame = m.geo("goals", M.goalFrame)
        val net = m.geo("goals", M.net)
        val h = 2.44f; val w = 3.66f; val d = 2f
        for (s in listOf(-1f, 1f)) {
            val x = s * HALF_LENGTH; val xb = s * (HALF_LENGTH + d)
            frame.beam(Vec3(x, 0f, -w), Vec3(x, h, -w), 0.12f)
            frame.beam(Vec3(x, 0f, w), Vec3(x, h, w), 0.12f)
            frame.beam(Vec3(x, h, -w - 0.06f), Vec3(x, h, w + 0.06f), 0.12f)
            frame.beam(Vec3(xb, 0f, -w), Vec3(xb, 0f, w), 0.05f)
            val out = Vec3(s, 0f, 0f)
            net.quad(Vec3(x, h, -w), Vec3(x, h, w), Vec3(xb, 0f, w), Vec3(xb, 0f, -w), out + Vec3.UP) // back slope
            net.face(listOf(Vec3(x, 0f, -w), Vec3(x, h, -w), Vec3(xb, 0f, -w)), Vec3(0f, 0f, -1f))
            net.face(listOf(Vec3(x, 0f, w), Vec3(x, h, w), Vec3(xb, 0f, w)), Vec3(0f, 0f, 1f))
        }
    }

    private fun boards(m: ModelBuilder) {
        var i = 0
        fun board(x0: Float, x1: Float, z0: Float, z1: Float) {
            m.geo("boards", M.boards[i++ % M.boards.size]).box({ x, y, z -> Vec3(x, y, z) }, x0, x1, 0f, 0.9f, z0, z1)
        }
        val z = HALF_WIDTH + 3.2f
        val x = HALF_LENGTH + 3.6f
        for (s in listOf(-1f, 1f)) {
            var p = -48f
            while (p < 48f) { board(p, p + 11.6f, s * z - 0.1f, s * z + 0.1f); p += 12f }
            board(s * x - 0.1f, s * x + 0.1f, -26f, -6f)
            board(s * x - 0.1f, s * x + 0.1f, 6f, 26f)
        }
    }

    /**
     * Team dugouts on the main side: two covered benches either side of halfway with substitutes
     * and staff, the technical areas marked on the grass, and the fourth official's desk.
     * They sit between the touchline and the advertising boards.
     */
    private fun dugouts(m: ModelBuilder, venue: Venue) {
        // The main side is the long side whose lower tier costs most (where the cameras would be).
        val main = venue.stands.filter { BowlGeometry.isLong(it.side) && it.tier == 0 }.maxByOrNull { it.price } ?: return
        val frame = StadiumGeometry.frame(main.side)
        val p: (Float, Float, Float) -> Vec3 = { x, y, z -> StadiumGeometry.point(frame, x, z, y) }
        val inward = StadiumGeometry.outward(main) * -1f
        val shell = m.geo("dugouts", M.dugoutShell)
        val glass = m.geo("dugouts", M.dugoutGlass)
        val seats = m.geo("dugouts", M.benchSeat)
        val lines = m.geo("dugouts", M.line)

        val front = Dugouts.FRONT
        val back = Dugouts.BACK
        val height = Dugouts.HEIGHT
        for ((sign, kit) in listOf(-1f to M.homeKit, 1f to M.awayKit)) {
            val a0 = sign * 3.5f
            val a1 = sign * 12f
            val lo = minOf(a0, a1); val hi = maxOf(a0, a1)
            // Floor, back wall, curved-looking roof in two panes, glass ends.
            shell.box(p, lo, hi, 0f, 0.12f, front, back)
            shell.box(p, lo, hi, 0f, height, back - 0.1f, back)
            glass.quad(p(lo, height, back), p(hi, height, back), p(hi, height - 0.25f, front + 0.7f), p(lo, height - 0.25f, front + 0.7f), Vec3.UP)
            glass.quad(p(lo, height - 0.25f, front + 0.7f), p(hi, height - 0.25f, front + 0.7f), p(hi, height - 0.75f, front), p(lo, height - 0.75f, front), inward)
            for (end in listOf(lo, hi)) {
                val out = (p(1f, 0f, 0f) - p(0f, 0f, 0f)) * (if (end == lo) -1f else 1f)
                glass.quad(p(end, 0.12f, front), p(end, 0.12f, back), p(end, height, back), p(end, height - 0.75f, front), out)
            }
            shell.beam(p(lo, height - 0.75f, front), p(hi, height - 0.75f, front), 0.08f)
            // Padded bench seats along the back, with the team and staff sitting on them.
            val places = ((hi - lo - 0.6f) / 0.75f).toInt()
            for (i in 0 until places) {
                val x = lo + 0.3f + 0.75f * (i + 0.5f)
                seats.box(p, x - 0.3f, x + 0.3f, 0.12f, 0.55f, back - 0.75f, back - 0.15f)
                seats.box(p, x - 0.3f, x + 0.3f, 0.55f, 1.2f, back - 0.25f, back - 0.12f)
                // Staff sit at the halfway end; most other places are taken by substitutes.
                val staff = abs(x) < 6f
                if (!staff && i % 5 == 3) continue
                val body = m.geo("dugouts", if (staff) M.staffKit else kit)
                body.box(p, x - 0.21f, x + 0.21f, 0.55f, 1.2f, back - 0.6f, back - 0.3f)
                m.geo("dugouts", M.skin).box(p, x - 0.11f, x + 0.11f, 1.22f, 1.48f, back - 0.52f, back - 0.33f)
            }

            // Technical area: a dashed box from the dugout towards the touchline.
            val y = 0.014f
            val w = 0.05f
            val ta0 = lo - 1f; val ta1 = hi + 1f; val taFront = 0.8f
            fun dash(x0: Float, z0: Float, x1: Float, z1: Float) {
                val len = Vec3(x1 - x0, 0f, z1 - z0).length()
                val n = (len / 0.6f).toInt().coerceAtLeast(1)
                for (k in 0 until n step 2) {
                    val t0 = k / n.toFloat(); val t1 = (k + 1) / n.toFloat()
                    val xa = x0 + (x1 - x0) * t0; val za = z0 + (z1 - z0) * t0
                    val xb = x0 + (x1 - x0) * t1; val zb = z0 + (z1 - z0) * t1
                    val horizontal = abs(x1 - x0) > abs(z1 - z0)
                    if (horizontal) lines.quad(p(xa, y, za - w), p(xb, y, zb - w), p(xb, y, zb + w), p(xa, y, za + w), Vec3.UP)
                    else lines.quad(p(xa - w, y, za), p(xb - w, y, zb), p(xb + w, y, zb), p(xa + w, y, za), Vec3.UP)
                }
            }
            dash(ta0, taFront, ta1, taFront)
            dash(ta0, taFront, ta0, front)
            dash(ta1, taFront, ta1, front)
        }
        // Fourth official's desk at halfway.
        shell.box(p, -1.2f, 1.2f, 0f, 0.95f, front + 0.4f, back - 0.4f)
        m.geo("dugouts", M.staffKit).box(p, -0.2f, 0.2f, 0f, 1.45f, back - 0.35f, back - 0.1f)
        m.geo("dugouts", M.skin).box(p, -0.11f, 0.11f, 1.47f, 1.73f, back - 0.32f, back - 0.13f)
    }

    /** Stepped terraces, side walls, fascia, soffit, concourse and facade for one stand. */
    private fun stand(m: ModelBuilder, venue: Venue, s: Stand) {
        val p = local(s)
        val node = "stand:${s.id}"
        val treads = m.geo(node, M.tread)
        val risers = m.geo(node, M.riser)
        val inward = StadiumGeometry.outward(s) * -1f
        val outward = StadiumGeometry.outward(s)
        val alongDir = p(1f, 0f, 0f) - p(0f, 0f, 0f)
        val base = if (s.tier == 0) 0f else BowlGeometry.tread(s, 0) - 1.6f
        // Corner stands have an aisle of stairs at each end, so their terraces reach into it.
        val aisle = if (s.side == Side.CORNER) CornerStands.AISLE else 0f

        for (r in 0 until s.rows) {
            val a0 = StadiumGeometry.rowMin(s, r.toFloat()) - aisle
            val a1 = StadiumGeometry.rowMax(s, r.toFloat()) + aisle
            val t = BowlGeometry.tread(s, r)
            val f = BowlGeometry.rowFront(s, r)
            val b = BowlGeometry.rowBack(s, r)
            val below = if (r == 0) base else BowlGeometry.tread(s, r - 1)
            treads.quad(p(a0, t, f), p(a1, t, f), p(a1, t, b), p(a0, t, b), Vec3.UP)
            risers.quad(p(a0, below, f), p(a1, below, f), p(a1, t, f), p(a0, t, f), inward)
            // Side walls follow the stepped profile, one strip per row.
            risers.quad(p(a0, base, f), p(a0, base, b), p(a0, t, b), p(a0, t, f), alongDir * -1f)
            risers.quad(p(a1, base, f), p(a1, base, b), p(a1, t, b), p(a1, t, f), alongDir)
        }

        if (s.side == Side.CORNER) stairsAndRailings(m, s, base)

        val back = BowlGeometry.backDepth(s)
        val top = BowlGeometry.topTread(s)
        // Front and back ends of the stand (they differ when rows widen).
        val a0 = StadiumGeometry.rowMin(s, s.rows - 1f) - aisle
        val a1 = StadiumGeometry.rowMax(s, s.rows - 1f) + aisle
        val f0 = StadiumGeometry.rowMin(s, 0f) - aisle
        val f1 = StadiumGeometry.rowMax(s, 0f) + aisle
        val facadeTop = if (s.tier == 1) top + BowlGeometry.FACADE_ABOVE_TOP else top + 1.1f
        m.geo(node, M.facade).quad(p(a0, 0f, back), p(a1, 0f, back), p(a1, facadeTop, back), p(a0, facadeTop, back), outward)
        if (s.tier == 0) {
            // Parapet behind the last row of the lower tier.
            m.geo(node, M.riser).quad(p(a0, top, back), p(a1, top, back), p(a1, top + 1.1f, back), p(a0, top + 1.1f, back), inward)
        }

        if (s.tier == 1) {
            val front = BowlGeometry.rowFront(s, 0)
            m.geo(node, M.soffit).quad(p(f0, base, front), p(f1, base, front), p(a1, base, back), p(a0, base, back), Vec3.UP * -1f)
            // LED ribbon along the upper-tier fascia.
            m.geo(node, M.ribbon).quad(
                p(f0, base + 0.3f, front - 0.03f), p(f1, base + 0.3f, front - 0.03f),
                p(f1, base + 1.2f, front - 0.03f), p(f0, base + 1.2f, front - 0.03f), inward,
            )
            // Concourse floor between the lower tier and the back of the upper tier.
            venue.stands.firstOrNull { it.tier == 0 && BowlGeometry.sameSection(it, s) }?.let { lower ->
                val y = BowlGeometry.topTread(lower)
                val z0 = BowlGeometry.backDepth(lower)
                m.geo(node, M.riser).quad(p(a0, y, z0), p(a1, y, z0), p(a1, y, back), p(a0, y, back), Vec3.UP)
            }
        }
    }

    private fun corners(m: ModelBuilder, venue: Venue) {
        for (c in BowlGeometry.corners(venue)) {
            // With a corner stand here, this surface only fills the gaps beside it: follow that stand's
            // own (gentler) slope, kept just under its steps, so it never covers its back rows.
            val stand = venue.stands
                .filter { it.side == Side.CORNER && it.tier == c.tier }
                .minByOrNull { (StadiumGeometry.center(it) - c.center).let { d -> d.x * d.x + d.z * d.z } }
            val (fa, ba, bb, fb) = if (stand == null) c.surface else c.surface.map { v -> v.copy(y = underStand(stand, v)) }
            m.geo("corners", if (c.tier == 0) M.cornerLower else M.cornerUpper).quad(fa, ba, bb, fb, Vec3.UP)
            val top = if (c.tier == 1) BowlGeometry.FACADE_ABOVE_TOP else 1.1f
            val outward = (ba + bb) * 0.5f - (fa + fb) * 0.5f
            m.geo("corners", M.facade).quad(
                Vec3(ba.x, 0f, ba.z), Vec3(bb.x, 0f, bb.z), Vec3(bb.x, bb.y + top, bb.z), Vec3(ba.x, ba.y + top, ba.z),
                Vec3(outward.x, 0f, outward.z),
            )
            val drop = if (fa.y > 3f) 1.6f else fa.y
            m.geo("corners", M.riser).quad(fa, fb, fb - Vec3(0f, drop, 0f), fa - Vec3(0f, drop, 0f), outward * -1f)
            if (c.tier == 1) m.geo("corners", M.soffit).quad(
                fa - Vec3(0f, drop, 0f), fb - Vec3(0f, drop, 0f), Vec3(bb.x, fb.y - drop, bb.z), Vec3(ba.x, fa.y - drop, ba.z), Vec3.UP * -1f,
            )
        }
    }

    /**
     * A stair aisle at each end of a corner stand, two steps per row, with a handrail on the side
     * facing the neighbouring stand, so the corner reads as its own section.
     */
    private fun stairsAndRailings(m: ModelBuilder, s: Stand, base: Float) {
        val p = local(s)
        val node = "stand:${s.id}"
        val steps = m.geo(node, M.stairs)
        val nosing = m.geo(node, M.nosing)
        val rail = m.geo(node, M.steel)
        val half = StadiumGeometry.ROW_RISE / 2f
        // (inner edge, outer edge) of each aisle, per row; outer is next to the neighbouring stand.
        val aisles = listOf(
            { r: Float -> StadiumGeometry.rowMin(s, r) to StadiumGeometry.rowMin(s, r) - CornerStands.AISLE },
            { r: Float -> StadiumGeometry.rowMax(s, r) to StadiumGeometry.rowMax(s, r) + CornerStands.AISLE },
        )
        for (edges in aisles) {
            val railTops = ArrayList<Vec3>()
            for (r in 0 until s.rows) {
                val (inner, outer) = edges(r.toFloat())
                val f = BowlGeometry.rowFront(s, r)
                val b = BowlGeometry.rowBack(s, r)
                val mid = (f + b) / 2f
                val t = BowlGeometry.tread(s, r)
                val below = if (r == 0) base else BowlGeometry.tread(s, r - 1)
                // Step 1 halfway up, step 2 level with the row; slightly above the terrace to show.
                val lo = maxOf(below, t - half) + 0.02f
                val hi = t + 0.03f
                steps.quad(p(inner, lo, f), p(outer, lo, f), p(outer, lo, mid), p(inner, lo, mid), Vec3.UP)
                steps.quad(p(inner, hi, mid), p(outer, hi, mid), p(outer, hi, b), p(inner, hi, b), Vec3.UP)
                steps.quad(p(inner, below, f), p(outer, below, f), p(outer, lo, f), p(inner, lo, f), StadiumGeometry.outward(s) * -1f)
                steps.quad(p(inner, lo, mid), p(outer, lo, mid), p(outer, hi, mid), p(inner, hi, mid), StadiumGeometry.outward(s) * -1f)
                // Bright nosing strips on each step edge, as in real stadiums.
                nosing.quad(p(inner, lo + 0.005f, f), p(outer, lo + 0.005f, f), p(outer, lo + 0.005f, f + 0.08f), p(inner, lo + 0.005f, f + 0.08f), Vec3.UP)
                nosing.quad(p(inner, hi + 0.005f, mid), p(outer, hi + 0.005f, mid), p(outer, hi + 0.005f, mid + 0.08f), p(inner, hi + 0.005f, mid + 0.08f), Vec3.UP)

                // Handrail posts on the outer edge every other row, plus the last row.
                val railX = outer + (inner - outer) * 0.08f
                if (r % 2 == 0 || r == s.rows - 1) {
                    val foot = p(railX, hi, (mid + b) / 2f)
                    val top = foot + Vec3(0f, 1.0f, 0f)
                    rail.beam(foot, top, 0.06f)
                    railTops += top
                }
            }
            // Top rail and a mid rail following the slope.
            for (i in 0 until railTops.size - 1) {
                rail.beam(railTops[i], railTops[i + 1], 0.07f)
                rail.beam(railTops[i] - Vec3(0f, 0.5f, 0f), railTops[i + 1] - Vec3(0f, 0.5f, 0f), 0.04f)
            }
        }
    }

    /** Height just under [stand]'s terrace steps at ground point [v], following the stand's slope. */
    private fun underStand(stand: Stand, v: Vec3): Float {
        val f = StadiumGeometry.frame(stand)
        val depth = (v.x - f.ox) * f.ux + (v.z - f.oz) * f.uz
        val rows = (depth - BowlGeometry.rowFront(stand, 0)) / StadiumGeometry.ROW_DEPTH
        val tread = BowlGeometry.tread(stand, 0) + rows.coerceIn(0f, (stand.rows - 1).toFloat()) * StadiumGeometry.ROW_RISE
        return tread - 0.6f
    }

    /** Membrane roofs with a front truss, held by pylons and cables behind each stand. */
    private fun roofs(m: ModelBuilder, venue: Venue) {
        for (roof in BowlGeometry.roofs(venue)) {
            // One node per stand roof, so the app can hide the roof over the stand being browsed.
            val node = roof.stand?.let { "roof:${it.id}" } ?: "roof:corners"
            val membrane = m.geo(node, M.roof)
            val steel = m.geo(node, M.steel)
            val (b0, b1, f1, f0) = roof.quad
            membrane.quad(b0, b1, f1, f0, Vec3.UP)
            steel.beam(f0, f1, 0.9f)
            steel.beam(b0, b1, 0.6f)
            val stand = roof.stand ?: continue
            val outward = StadiumGeometry.outward(stand)
            // A ring has many narrow blocks, so each needs fewer supports.
            val ring = venue.field.sport == Sport.CRICKET
            val pylons = if (ring) 1 else 5
            for (k in 0 until pylons) {
                val t = (k + 0.5f) / pylons
                val back = b0.lerp(b1, t)
                val front = f0.lerp(f1, t)
                val baseP = Vec3(back.x, 0f, back.z) + outward * 4f
                val topP = baseP + Vec3(0f, back.y + 16f, 0f)
                steel.beam(baseP, topP, 1.1f)
                steel.beam(topP, front, 0.12f)
                steel.beam(topP, back.lerp(front, 0.5f), 0.12f)
                steel.beam(topP, back, 0.18f)
            }
            // Rafters across the membrane.
            val rafters = if (ring) 4 else 10
            for (k in 0..rafters) {
                val t = k / rafters.toFloat()
                steel.beam(b0.lerp(b1, t), f0.lerp(f1, t), 0.25f)
            }
        }
    }

    private fun masts(m: ModelBuilder, venue: Venue) {
        for (base in mastBases(venue)) {
            val top = base + Vec3(0f, MAST_HEIGHT, 0f)
            m.geo("masts", M.steel).beam(base, top, 1.4f)
            val toPitch = Vec3(-base.x, 0f, -base.z).normalized()
            val side = (toPitch cross Vec3.UP).normalized()
            val c = top + toPitch * 1.2f
            // Lamp bank, tilted down towards the pitch.
            val tilt = (toPitch * 0.35f + Vec3.UP * 0.94f).normalized()
            m.geo("masts", M.lamp).box({ x, y, z -> c + side * x + tilt * y + toPitch * z }, -6f, 6f, -3.5f, 3.5f, -0.4f, 0.4f, bottom = true)
            m.geo("masts", M.steel).box({ x, y, z -> c + side * x + tilt * y + toPitch * z }, -6.3f, 6.3f, -3.8f, 3.8f, -1.2f, -0.4f, bottom = true)
        }
    }
}
