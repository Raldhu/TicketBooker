package com.ticket.booker3d.api

import com.ticket.booker3d.data.Hold
import com.ticket.booker3d.data.Ticket
import com.ticket.booker3d.payments.PaymentIntent
import com.ticket.booker3d.data.SeatClaim
import com.ticket.booker3d.model.Field
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.StandFrame
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * HTTP and WebSocket contract between the app and the booking server.
 *
 *   GET    /events                          -> List<EventDto>
 *   GET    /events/{eventId}                -> EventDto
 *   GET    /venues/{venueId}                -> VenueDto (cacheable; seat positions are derived from it)
 *   GET    /venues/{venueId}/model.glb      -> static 3D model (model/gltf-binary, cacheable)
 *   GET    /events/{eventId}/seats          -> SeatFeedMessage.Snapshot
 *   WS     /events/{eventId}/seats/live     -> Snapshot, then a Delta for every change
 *                                           (browsers can't set headers here: they send SeatFeedHello first)
 *   POST   /events/{eventId}/holds          HoldRequest -> 201 HoldResponse (new or grown basket)
 *                                           | 409 SEAT_UNAVAILABLE (seatIds) | 422 TOO_MANY_SEATS (max)
 *   GET    /events/{eventId}/holds/active   -> 200 HoldResponse | 204
 *   DELETE /holds/{holdId}/seats/{seatId}   -> 200 HoldResponse (seats left) | 204 (basket now empty)
 *   DELETE /holds/{holdId}                  -> 204
 *   POST   /holds/{holdId}/payments         -> 201 PaymentIntent (priced by the server) | 410 HOLD_EXPIRED
 *   POST   /payments/{id}/confirm           PayRequest -> 200 PaymentResponse (SUCCEEDED, REQUIRES_ACTION
 *                                           or FAILED with a reason) | 410 HOLD_EXPIRED | 409 BASKET_CHANGED
 *   POST   /payments/{id}/authenticate      AuthenticateRequest -> same as confirm
 *   GET    /me/tickets                      -> List<Ticket>, newest first
 *
 * Every request carries the caller in [USER_HEADER] (fake auth; a real server uses a JWT).
 */
object Wire {
    const val USER_HEADER = "X-User-Id"
    /** Other users' claims are sent with this user ID, so nobody learns who holds what. */
    const val OTHER_USER = "other"

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }
}

@Serializable
data class EventDto(
    val id: String,
    val title: String,
    val subtitle: String,
    val dateLabel: String,
    val venueId: String,
    val venueName: String,
    val category: String,
    /** Cheapest ticket, for "From €45" on the event list. */
    val fromPrice: Int,
    val homeTeam: String? = null,
    val awayTeam: String? = null,
    /** Kick-off, epoch millis. */
    val startsAtMillis: Long = 0,
)

/**
 * Venue layout. Stands are sent as layout parameters, and every client generates the same seats
 * from them with [com.ticket.booker3d.data.VenueBuilder] (about 1 KB instead of a 1 MB seat list).
 * A real venue would ship a seat-map file exported from its 3D model instead.
 */
@Serializable
data class VenueDto(
    val id: String,
    val name: String,
    /** Stands along the sides of a football pitch, and any with a position of their own. */
    val stands: List<StandDto> = emptyList(),
    val attribution: String? = null,
    val field: Field = Field(),
    /** Only in venue files: the curved stands of a cricket ground. The server turns them into [stands]. */
    val ring: List<RingStandDto> = emptyList(),
)

/**
 * A curved stand of a cricket ground, as written in a venue file. It runs clockwise from
 * [fromDegrees] to [toDegrees] (0 = north, 90 = east) and is split into blocks with stairs between.
 */
@Serializable
data class RingStandDto(
    val id: String,
    val name: String,
    /** 0 = lower tier, 1 = upper tier. */
    val tier: Int = 0,
    val fromDegrees: Float,
    val toDegrees: Float,
    val rows: Int,
    /** Metres from the boundary to the first row. */
    val startDepth: Float,
    /** Metres from the ground to the first row. */
    val startHeight: Float,
    val price: Int,
    /** How many blocks to split it into; 0 picks a sensible number. */
    val blocks: Int = 0,
)

/**
 * A venue imported from outside data (scripts/import-osm-stadium.sh), stored as
 * shared/src/main/resources/venues/<id>.json and listed in venues/index.json.
 */
@Serializable
data class VenueFile(val venue: VenueDto, val events: List<EventSeed> = emptyList(), val source: VenueSource)

/** An event held at an imported venue. Edit the JSON file to change it. */
@Serializable
data class EventSeed(
    val id: String,
    val title: String,
    val subtitle: String,
    /** Unused: dates roll (see EventSchedule). Kept so older venue files still load. */
    val dateLabel: String = "",
    val category: String = "Football",
    val homeTeam: String? = null,
    val awayTeam: String? = null,
    /** The event repeats every this many days; the listed date is the next one. */
    val everyDays: Int = 3,
    /** Kick-off time, "HH:mm". */
    val time: String = "20:00",
)

/** Where an imported venue came from, and how closely the model follows it. */
@Serializable
data class VenueSource(
    /** e.g. "https://www.openstreetmap.org/relation/12942436" */
    val url: String,
    val license: String,
    val fetchedAt: String,
    /** Official capacity, when the source has it. */
    val realCapacity: Int? = null,
    /** Seats in our model (rows are capped to keep the 3D view fast). */
    val modelledSeats: Int,
    val notes: List<String> = emptyList(),
)

@Serializable
data class StandDto(
    val id: String,
    val name: String,
    val side: Side,
    val tier: Int,
    val alongMin: Float,
    val alongMax: Float,
    val rows: Int,
    val seatsPerRow: Int,
    val startDepth: Float,
    val startHeight: Float,
    val price: Int,
    /** Only for corner stands. */
    val frame: StandFrame? = null,
    /** Corner stands only: row ends move this far per row (see Stand.spreadMin). */
    val spreadMin: Float = 0f,
    val spreadMax: Float = 0f,
)

@Serializable
data class HoldRequest(val seatIds: List<String>)

/**
 * [expiresInMillis] lets the client compute expiry on its own clock, so a phone whose
 * clock is off still shows the right countdown.
 */
@Serializable
data class HoldResponse(val hold: Hold, val expiresInMillis: Long)

@Serializable
data class PayRequest(val cardToken: String)

@Serializable
data class AuthenticateRequest(val approve: Boolean)

/** A payment's state after an attempt; [ticket] is set once it succeeded. */
@Serializable
data class PaymentResponse(val payment: PaymentIntent, val ticket: Ticket? = null)

/** [toUserId] is the email address of someone who has signed in before; a user ID only on a server without sign-in. */
@Serializable
data class TransferRequest(val toUserId: String)

/** Who the server thinks you are (GET /me). */
@Serializable
data class MeResponse(val uid: String, val email: String? = null, val name: String? = null, val staff: Boolean = false, val signedIn: Boolean = false)

/** Brings tickets bought before login (under this install's random ID) into the signed-in account. */
@Serializable
data class ClaimDeviceRequest(val deviceId: String)

@Serializable
data class ClaimDeviceResponse(val moved: Int)

@Serializable
data class ScanRequest(val code: String)

@Serializable
data class ErrorResponse(
    val code: String,
    val message: String,
    /** For SEAT_UNAVAILABLE: the seats someone else has. */
    val seatIds: List<String> = emptyList(),
    /** For TOO_MANY_SEATS: the basket limit. */
    val max: Int? = null,
)

/**
 * The first message on the live seat feed from a client that sent no sign-in header. Browsers can't
 * set headers on a WebSocket, so the web app says who it is here: [token] is a Firebase ID token,
 * [userId] only counts in development mode (it stands in for [Wire.USER_HEADER]).
 */
@Serializable
data class SeatFeedHello(val token: String? = null, val userId: String? = null)

@Serializable
sealed interface SeatFeedMessage {
    /** Every claimed seat. Seats not listed are available. */
    @Serializable
    @SerialName("snapshot")
    data class Snapshot(val claims: Map<String, SeatClaim>) : SeatFeedMessage

    /** Seats that changed since the last message; null means it became available. */
    @Serializable
    @SerialName("delta")
    data class Delta(val changes: Map<String, SeatClaim?>) : SeatFeedMessage
}
