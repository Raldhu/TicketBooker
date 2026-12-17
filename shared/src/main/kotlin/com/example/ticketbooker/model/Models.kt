package com.example.ticketbooker.model

import com.example.ticketbooker.geometry.Vec3
import kotlinx.serialization.Serializable

/** Where a stand sits. CORNER stands fill the gaps between sides and carry their own [StandFrame]. */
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
