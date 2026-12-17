package com.example.ticketbooker.model3d

import com.example.ticketbooker.geometry.BowlGeometry
import com.example.ticketbooker.geometry.StadiumGeometry
import com.example.ticketbooker.model.Seat
import com.example.ticketbooker.model.Stand

/** Adds one coloured box in a seat's local frame: colour, then x, y and z ranges. */
private typealias Box = (Long, Float, Float, Float, Float, Float, Float) -> Unit

/** How one seat looks in the seat model. */
sealed interface SeatLook {
    /** A seat coloured by booking state (the seat map). */
    data class Status(val color: Long) : SeatLook
    /** An empty plastic seat. */
    data class Empty(val color: Long) : SeatLook
    /** Someone sitting there. [variant] picks pose, hair, scarf and so on, stable per seat. */
    data class Person(val shirt: Long, val skin: Long, val variant: Int = 0) : SeatLook
}

/**
 * Builds a block of seats as a .glb.
 *
 * Two levels of detail:
 * - simple: one or two boxes per seat (~20 triangles), for stands seen from afar;
 * - detailed: a bucket seat with back and armrests, and seated people with legs, arms, hair, and
 *   sometimes a scarf or raised arms (~150 triangles), for the stand you're browsing or sitting in.
 *
 * Colours are stored per vertex with a single material, so a block is one draw call whatever its colours.
 */
object SeatModelBuilder {

    private val material = Material("seats", 0xFFFFFF, roughness = 0.55f)
    private val hair = longArrayOf(0x1B1B1B, 0x3B2A1E, 0x6B4423, 0xC9A66B, 0x8C8C8C)
    private val trousers = longArrayOf(0x1F2937, 0x334155, 0x1E3A5F, 0x3F3F46)
    private val scarves = longArrayOf(0xC8102E, 0xF2F2F2, 0x1D4ED8, 0xFACC15)

    fun build(stand: Stand, seats: List<Seat> = stand.seats, detailed: Boolean = false, look: (Seat) -> SeatLook): ByteArray {
        val m = ModelBuilder()
        val g = m.geo("seats:${stand.id}", material)
        val p = BowlGeometry.local(stand)
        for (seat in seats) {
            val a = StadiumGeometry.seatAlong(stand, seat)
            val d = stand.startDepth + seat.row * StadiumGeometry.ROW_DEPTH
            val t = BowlGeometry.tread(stand, seat.row)
            fun box(color: Long, x0: Float, x1: Float, y0: Float, y1: Float, z0: Float, z1: Float) {
                g.paint = color
                g.box(p, a + x0, a + x1, t + y0, t + y1, d + z0, d + z1)
            }
            when (val l = look(seat)) {
                is SeatLook.Status ->
                    if (detailed) bucketSeat(::box, l.color) else box(l.color, -0.24f, 0.24f, 0.36f, 0.9f, -0.12f, 0.26f)
                is SeatLook.Empty ->
                    if (detailed) bucketSeat(::box, l.color) else {
                        box(l.color, -0.23f, 0.23f, 0.38f, 0.47f, -0.15f, 0.22f) // pan
                        box(l.color, -0.23f, 0.23f, 0.42f, 0.88f, 0.18f, 0.26f) // back
                    }
                is SeatLook.Person ->
                    if (detailed) person(::box, l) else {
                        box(l.shirt, -0.21f, 0.21f, 0.42f, 1.08f, -0.06f, 0.2f)
                        box(l.skin, -0.11f, 0.11f, 1.1f, 1.36f, -0.03f, 0.17f)
                    }
            }
        }
        return m.toGlb()
    }

    /** Moulded seat: pan, slightly taller back, armrests and the bracket it's bolted on. Faces the pitch (-z). */
    private fun bucketSeat(box: Box, color: Long) {
        val frame = 0x4B5563L
        box(color, -0.22f, 0.22f, 0.40f, 0.47f, -0.17f, 0.18f)  // pan
        box(color, -0.22f, 0.22f, 0.47f, 0.55f, 0.12f, 0.20f)   // lip where pan meets back
        box(color, -0.22f, 0.22f, 0.55f, 0.95f, 0.17f, 0.25f)   // back
        box(frame, -0.27f, -0.23f, 0.58f, 0.62f, -0.10f, 0.20f) // armrests
        box(frame, 0.23f, 0.27f, 0.58f, 0.62f, -0.10f, 0.20f)
        box(frame, -0.04f, 0.04f, 0.0f, 0.40f, 0.02f, 0.10f)    // bracket
    }

    /** A seated spectator: legs, torso, arms, head with hair; some lean in, cheer or wear a scarf. */
    private fun person(box: Box, l: SeatLook.Person) {
        val v = l.variant
        val lean = if (v % 5 == 0) -0.07f else 0f          // leaning forward
        val cheering = v % 13 == 0                         // arms up
        val legs = trousers[(v / 3) % trousers.size]
        val shoe = 0x111111L

        // The seat they're on: only the back shows behind them.
        box(0x2D3748L, -0.22f, 0.22f, 0.55f, 0.95f, 0.17f, 0.25f)
        // Thighs on the pan, shins down to the tread in front, shoes.
        box(legs, -0.19f, -0.02f, 0.44f, 0.60f, -0.30f, 0.12f)
        box(legs, 0.02f, 0.19f, 0.44f, 0.60f, -0.30f, 0.12f)
        box(legs, -0.18f, -0.04f, 0.06f, 0.46f, -0.36f, -0.22f)
        box(legs, 0.04f, 0.18f, 0.06f, 0.46f, -0.36f, -0.22f)
        box(shoe, -0.18f, 0.18f, 0.0f, 0.07f, -0.44f, -0.20f)
        // Torso.
        box(l.shirt, -0.19f, 0.19f, 0.58f, 1.16f, -0.02f + lean, 0.20f + lean)
        // Arms: resting on the lap, or raised to cheer.
        if (cheering) {
            box(l.shirt, -0.28f, -0.19f, 0.95f, 1.55f, 0.0f + lean, 0.12f + lean)
            box(l.shirt, 0.19f, 0.28f, 0.95f, 1.55f, 0.0f + lean, 0.12f + lean)
            box(l.skin, -0.28f, -0.19f, 1.55f, 1.68f, 0.0f + lean, 0.12f + lean)
            box(l.skin, 0.19f, 0.28f, 1.55f, 1.68f, 0.0f + lean, 0.12f + lean)
        } else {
            box(l.shirt, -0.27f, -0.19f, 0.78f, 1.14f, 0.0f + lean, 0.16f + lean)
            box(l.shirt, 0.19f, 0.27f, 0.78f, 1.14f, 0.0f + lean, 0.16f + lean)
            box(l.skin, -0.26f, -0.10f, 0.64f, 0.76f, -0.24f, 0.04f)
            box(l.skin, 0.10f, 0.26f, 0.64f, 0.76f, -0.24f, 0.04f)
        }
        // Scarf in team colours for about a third of the crowd.
        if (v % 3 == 1) box(scarves[(v / 7) % scarves.size], -0.17f, 0.17f, 1.10f, 1.19f, -0.04f + lean, 0.22f + lean)
        // Head and hair (some bald, some with a cap-like hairstyle).
        box(l.skin, -0.10f, 0.10f, 1.19f, 1.44f, 0.0f + lean, 0.19f + lean)
        if (v % 7 != 0) box(hair[(v / 11) % hair.size], -0.11f, 0.11f, 1.40f, 1.49f, 0.0f + lean, 0.21f + lean)
    }
}
