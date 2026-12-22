package com.ticket.booker3d.model

import com.ticket.booker3d.geometry.Vec3
import kotlinx.serialization.Serializable
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class Sport { FOOTBALL, CRICKET }

/**
 * What's played on. The field's middle is the origin of the 3D world.
 *
 * A football pitch is always drawn 105 x 68 m. A cricket field is an oval, with north up the map
 * (-z) and east to the right (+x); compass degrees run clockwise from north.
 */
@Serializable
data class Field(
    val sport: Sport = Sport.FOOTBALL,
    /** Metres from edge to edge. For cricket, boundary to boundary through the middle. */
    val eastWest: Float = 105f,
    val northSouth: Float = 68f,
    /** Cricket: compass direction of the 22-yard strip. 0 = north-south, as at most grounds. */
    val pitchDegrees: Float = 0f,
) {
    /** Metres from the middle of an oval field to its boundary, in the direction [degrees]. */
    fun radius(degrees: Float): Float {
        val a = eastWest / 2f
        val b = northSouth / 2f
        val d = direction(degrees)
        return a * b / sqrt((b * d.x) * (b * d.x) + (a * d.z) * (a * d.z))
    }

    companion object {
        /** Unit vector along the ground towards a compass direction. */
        fun direction(degrees: Float): Vec3 {
            val r = Math.toRadians(degrees.toDouble())
            return Vec3(sin(r).toFloat(), 0f, -cos(r).toFloat())
        }
    }
}

/**
 * Where a stand sits. CORNER stands carry their own [StandFrame]: they fill the gaps between the
 * sides of a football ground, and make up the whole ring of a cricket ground.
 */
enum class Side { NORTH, SOUTH, EAST, WEST, CORNER }

/**
 * A stand's placement on the ground: world point = origin + t * along + u * depth (+ height),
 * where u = ([ux], [uz]) points away from the pitch and t = (uz, -ux) runs along the stand.
 */
@Serializable
data class StandFrame(val ox: Float, val oz: Float, val ux: Float, val uz: Float)

/** How a seat looks to the current user. */
enum class SeatStatus {
    AVAILABLE,
    /** Someone else is holding it (in checkout). */
    HELD,
    /** Sold to someone else. */
    BOOKED,
    /** The current user is holding it; the timer is running. */
    MY_HOLD,
    /** Sold to the current user. */
    YOURS,
}

data class Event(
    val id: String,
    val title: String,
    val subtitle: String,
    val dateLabel: String,
    val venue: Venue,
    val category: String = "Football",
    val homeTeam: String? = null,
    val awayTeam: String? = null,
    /** Kick-off, epoch millis; 0 if unknown. */
    val startsAtMillis: Long = 0,
)

data class Venue(
    val id: String,
    val name: String,
    val stands: List<Stand>,
    /** Credit line for the venue's source data, e.g. "© OpenStreetMap contributors". Shown in the 3D view. */
    val attribution: String? = null,
    val field: Field = Field(),
)

/**
 * A stand (section) of the venue. Its seats sit on a raked slope that starts
 * [startDepth] metres behind the pitch edge on [side], at [startHeight] metres.
 */
data class Stand(
    val id: String,
    val name: String,
    val side: Side,
    val alongMin: Float,
    val alongMax: Float,
    val rows: Int,
    val seatsPerRow: Int,
    val startDepth: Float,
    val startHeight: Float,
    val price: Int,
    val seats: List<Seat>,
    /** 0 = lower tier, 1 = upper tier. */
    val tier: Int = 0,
    /** Set for [Side.CORNER] stands; side stands derive theirs from [side]. */
    val frame: StandFrame? = null,
    /**
     * How far each end of a row moves, in metres per row up the stand (negative = further left).
     * 0 for side stands; corner stands widen as they rise, so their rows get longer.
     * With these set, [alongMin]..[alongMax] and [seatsPerRow] describe the front row.
     */
    val spreadMin: Float = 0f,
    val spreadMax: Float = 0f,
)

/** [position] is the seat's world position; a real app would load it from the venue seat-map JSON. */
data class Seat(
    val id: String,
    val standId: String,
    val row: Int,
    val number: Int,
    val position: Vec3,
)
