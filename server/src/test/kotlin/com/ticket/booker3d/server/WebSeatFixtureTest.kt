package com.ticket.booker3d.server

import com.ticket.booker3d.api.VenueDto
import com.ticket.booker3d.data.DemoData
import com.ticket.booker3d.data.VenueBuilder
import com.ticket.booker3d.model.Stand
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every client generates the seats itself from the venue's layout, so the web app's TypeScript must
 * produce exactly the seats Kotlin does: same IDs, same positions, to the last bit.
 *
 * This writes down what Kotlin makes of every venue; web/src/venue/seats.test.ts checks TypeScript
 * against it. If a venue or the layout rules change, refresh the file and commit it:
 *
 *     UPDATE_WEB_FIXTURE=true ./gradlew :server:test --tests '*WebSeatFixtureTest' --rerun
 */
class WebSeatFixtureTest {

    @Serializable
    private data class StandSeats(
        val id: String,
        /** Seats in each row, front to back. */
        val rows: List<Int>,
        /** x, y, z of the first and last seat. */
        val first: List<Float>,
        val last: List<Float>,
        /** Hash over every seat's ID and the exact bits of its position. */
        val checksum: Int,
    )

    @Serializable
    private data class VenueSeats(val venue: VenueDto, val stands: List<StandSeats>)

    private fun Stand.toFixture(): StandSeats {
        var hash = FNV_OFFSET
        fun add(byte: Int) { hash = (hash xor (byte and 0xFF)) * FNV_PRIME }
        for (seat in seats) {
            seat.id.forEach { add(it.code) } // IDs are plain ASCII
            for (v in listOf(seat.position.x, seat.position.y, seat.position.z)) {
                val bits = (v + 0f).toRawBits() // + 0f turns -0.0 into 0.0
                for (shift in 0..24 step 8) add(bits ushr shift)
            }
        }
        fun point(s: com.ticket.booker3d.model.Seat) = s.position.let { listOf(it.x, it.y, it.z) }
        val perRow = seats.groupingBy { it.row }.eachCount()
        return StandSeats(id, (0 until rows).map { perRow[it] ?: 0 }, point(seats.first()), point(seats.last()), hash)
    }

    @Test
    fun webFixtureMatchesTheSeatsKotlinGenerates() {
        val json = Json { encodeDefaults = true; prettyPrint = false }
        val expected = DemoData.venues.map { v -> VenueSeats(VenueBuilder.toDto(v), v.stands.map { it.toFixture() }) }
            .joinToString(",\n", "[\n", "\n]\n") { json.encodeToString(it) }
        if (System.getenv("UPDATE_WEB_FIXTURE") == "true") FILE.apply { parentFile.mkdirs() }.writeText(expected)
        assertEquals(expected, FILE.takeIf { it.exists() }?.readText(), "web/ seat fixture is out of date; see this test's comment")
    }

    private companion object {
        /** Tests run in the module's folder (server/). */
        val FILE = File("../web/src/venue/__fixtures__/seats.json")
        const val FNV_OFFSET = 0x811C9DC5.toInt()
        const val FNV_PRIME = 16777619
    }
}
