package com.example.ticketbooker.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.snapshotFlow
import com.example.ticketbooker.model.Seat
import com.example.ticketbooker.model.SeatStatus
import com.example.ticketbooker.model.Stand
import com.example.ticketbooker.model.Venue
import com.example.ticketbooker.model3d.SeatLook
import com.example.ticketbooker.model3d.SeatModelBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlin.math.abs

enum class SeatStyle {
    /** Seat shells colored by booking state: the seat map. */
    STATUS,
    /** Empty plastic seats and spectators: what you'd actually see. */
    REALISTIC,
}

private object SeatPalette {
    const val AVAILABLE = 0x22C55EL
    const val HELD = 0xF59E0BL
    const val BOOKED = 0xEF4444L
    const val MY_HOLD = 0xA855F7L
    const val YOURS = 0x3B82F6L
    const val SELECTED = 0xFACC15L
    const val LOWER_PLASTIC = 0x2D5BA8L
    const val UPPER_PLASTIC = 0x3B4352L
    val shirts = listOf(0xE53935L, 0x1E88E5L, 0xFDD835L, 0xF5F5F5L, 0x263238L, 0x43A047L, 0x8E24AAL, 0xFB8C00L, 0x90A4AEL, 0x0D47A1L)
    val skin = listOf(0xF1C27DL, 0xE0AC69L, 0xC68642L, 0x8D5524L, 0xFFDBACL)
}

private fun look(stand: Stand, seat: Seat, status: SeatStatus?, style: SeatStyle, selectedId: String?): SeatLook {
    if (style == SeatStyle.STATUS) {
        return SeatLook.Status(
            when {
                seat.id == selectedId -> SeatPalette.SELECTED
                status == SeatStatus.HELD -> SeatPalette.HELD
                status == SeatStatus.BOOKED -> SeatPalette.BOOKED
                status == SeatStatus.MY_HOLD -> SeatPalette.MY_HOLD
                status == SeatStatus.YOURS -> SeatPalette.YOURS
                else -> SeatPalette.AVAILABLE
            },
        )
    }
    if (status == null || status == SeatStatus.AVAILABLE || seat.id == selectedId) {
        return SeatLook.Empty(if (stand.tier == 0) SeatPalette.LOWER_PLASTIC else SeatPalette.UPPER_PLASTIC)
    }
    val h = abs((seat.number * 73856093) xor (seat.row * 19349663) xor stand.id.hashCode())
    return SeatLook.Person(SeatPalette.shirts[h % SeatPalette.shirts.size], SeatPalette.skin[(h / 7) % SeatPalette.skin.size], h / 37)
}

/** A block of neighbouring seats in one stand: the unit that's rebuilt when a seat changes. */
class SeatChunk(val id: String, val stand: Stand, val seats: List<Seat>)

/** Rows and seats per block: small enough to rebuild quickly, big enough to keep the object count low. */
private const val CHUNK_ROWS = 6
private const val CHUNK_SEATS = 32

fun seatChunks(venue: Venue): List<SeatChunk> = venue.stands.flatMap { stand ->
    stand.seats.groupBy { (it.row / CHUNK_ROWS) to (it.number / CHUNK_SEATS) }
        .map { (k, seats) -> SeatChunk("${stand.id}#${k.first}#${k.second}", stand, seats) }
}

/**
 * Keeps the seat models in step with seat states, styles and level of detail.
 *
 * Each stand is split into blocks of [CHUNK_ROWS] x [CHUNK_SEATS] seats, each its own .glb, and only
 * blocks whose look changed are rebuilt (on a background thread): when one seat is held, about 190
 * seats are rebuilt instead of the whole stand. Stands in [detailedStandIds] get detailed seats and
 * people; the rest stay simple boxes, so the overview costs no more than before.
 */
@Composable
fun rememberSeatModels(
    venue: Venue,
    statuses: Map<String, SeatStatus>,
    styles: Map<String, SeatStyle>,
    selectedSeatId: String?,
    detailedStandIds: Set<String> = emptySet(),
    minIntervalMillis: Long = 300,
): SnapshotStateMap<String, ByteArray> {
    val chunks = remember(venue) { seatChunks(venue) }
    val models = remember(venue) { mutableStateMapOf<String, ByteArray>() }
    val signatures = remember(venue) { HashMap<String, Int>() }
    val inputs by rememberUpdatedState(Inputs(statuses, styles, selectedSeatId, detailedStandIds))

    LaunchedEffect(venue) {
        // conflate + delay paces rebuilds; the latest input always wins.
        snapshotFlow { inputs }.conflate().collect { (st, sty, sel, detail) ->
            for (chunk in chunks) {
                val stand = chunk.stand
                val style = sty[stand.id] ?: SeatStyle.REALISTIC
                val detailed = stand.id in detail
                // Cheap fingerprint of everything that affects this block's look.
                var sig = style.ordinal * 31 + (if (detailed) 17 else 0)
                for (seat in chunk.seats) {
                    sig = sig * 31 + (st[seat.id]?.ordinal ?: -1)
                    if (seat.id == sel) sig = sig * 31 + 7
                }
                if (signatures[chunk.id] == sig && models.containsKey(chunk.id)) continue
                val bytes = withContext(Dispatchers.Default) {
                    SeatModelBuilder.build(stand, chunk.seats, detailed) { look(stand, it, st[it.id], style, sel) }
                }
                signatures[chunk.id] = sig
                models[chunk.id] = bytes
            }
            delay(minIntervalMillis)
        }
    }
    return models
}

private data class Inputs(
    val statuses: Map<String, SeatStatus>,
    val styles: Map<String, SeatStyle>,
    val selected: String?,
    val detailed: Set<String>,
)
