package com.ticket.booker3d.data

import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.geometry.StadiumGeometry.ROW_DEPTH
import com.ticket.booker3d.geometry.StadiumGeometry.ROW_RISE
import com.ticket.booker3d.model.Event
import com.ticket.booker3d.api.StandDto
import com.ticket.booker3d.api.VenueDto
import com.ticket.booker3d.api.VenueFile
import com.ticket.booker3d.model.Side
import com.ticket.booker3d.model.Venue
import java.time.LocalTime
import kotlin.random.Random

/**
 * Demo catalogue. The server serves it (GET /events, GET /venues/{id}); the app reads it
 * directly only when built with -PbookingBackend=fake.
 */
object DemoData {

    private const val ROWS_PER_TIER = 12
    private const val LOWER_DEPTH = 4f
    private const val LOWER_HEIGHT = 0.8f
    private const val UPPER_DEPTH = LOWER_DEPTH + ROWS_PER_TIER * ROW_DEPTH + 2.5f
    private const val UPPER_HEIGHT = LOWER_HEIGHT + ROWS_PER_TIER * ROW_RISE + 3.5f

    private data class StandDef(
        val id: String, val name: String, val side: Side, val half: Float, val upper: Boolean, val price: Int,
    )

    private val defs = listOf(
        StandDef("main-lower", "Main Stand · Lower", Side.SOUTH, 50f, false, 120),
        StandDef("main-upper", "Main Stand · Upper", Side.SOUTH, 50f, true, 85),
        StandDef("opp-lower", "Opposite Stand · Lower", Side.NORTH, 50f, false, 110),
        StandDef("opp-upper", "Opposite Stand · Upper", Side.NORTH, 50f, true, 75),
        StandDef("east-lower", "East Goal End · Lower", Side.EAST, 31f, false, 65),
        StandDef("east-upper", "East Goal End · Upper", Side.EAST, 31f, true, 45),
        StandDef("west-lower", "West Goal End · Lower", Side.WEST, 31f, false, 65),
        StandDef("west-upper", "West Goal End · Upper", Side.WEST, 31f, true, 45),
    )

    private fun standDto(d: StandDef): StandDto {
        val perRow = ((2 * d.half) / StadiumGeometry.SEAT_SPACING).toInt()
        return StandDto(
            id = d.id, name = d.name, side = d.side, tier = if (d.upper) 1 else 0,
            alongMin = -d.half, alongMax = d.half, rows = ROWS_PER_TIER, seatsPerRow = perRow,
            startDepth = if (d.upper) UPPER_DEPTH else LOWER_DEPTH,
            startHeight = if (d.upper) UPPER_HEIGHT else LOWER_HEIGHT,
            price = d.price,
        )
    }

    val demoVenueDto: VenueDto by lazy { VenueDto("demo-stadium", "Demo Stadium", CornerStands.addTo(Dugouts.liftMainSide(defs.map(::standDto)))) }

    val demoVenue: Venue by lazy { VenueBuilder.build(demoVenueDto) }

    /**
     * Venues imported from outside data, bundled as resources (see [VenueFile]). Files with
     * mistakes are left out, so one bad venue can't take the others down.
     */
    private val importedReports: List<VenueReport> by lazy {
        VenueCatalogue.load(builtInVenueIds, builtInEventIds) { name ->
            DemoData::class.java.getResourceAsStream("/venues/$name")?.use { it.readBytes().decodeToString() }
        }
    }

    /** Imported venues that aren't available because their files have mistakes. */
    val skippedVenues: List<VenueReport> get() = importedReports.filter { !it.ok }

    /** IDs an imported venue can't use. */
    val builtInVenueIds: Set<String> get() = setOf(demoVenueDto.id)
    val builtInEventIds: Set<String> get() = demoSeries.map { it.series.id }.toSet()

    private val importedVenues: List<Venue> by lazy { importedReports.filter { it.ok }.map { it.venue!! } }

    val venues: List<Venue> by lazy { listOf(demoVenue) + importedVenues }

    fun venue(id: String): Venue? = venues.firstOrNull { it.id == id }

    /** One repeating event: what's on, where, and how often (see [EventSchedule]). */
    private class SeriesDef(
        val series: EventSchedule.Series,
        val build: (id: String, label: String, startsAt: Long) -> Event,
    )

    private val seriesDefs: List<SeriesDef> by lazy {
        val imported = importedReports.filter { it.ok }.flatMap { report ->
            val venue = report.venue!!
            report.file!!.events.map { e ->
                SeriesDef(EventSchedule.Series(e.id, e.everyDays, LocalTime.parse(e.time))) { id, label, at ->
                    Event(id, e.title, e.subtitle, label, venue, e.category, e.homeTeam, e.awayTeam, at)
                }
            }
        }
        imported + demoSeries
    }

    private val demoSeries: List<SeriesDef> by lazy {
        fun demo(id: String, days: Int, time: String, title: String, subtitle: String, category: String, home: String?, away: String?) =
            SeriesDef(EventSchedule.Series(id, days, LocalTime.parse(time))) { occ, label, at ->
                Event(occ, title, subtitle, label, demoVenue, category, home, away, at)
            }
        listOf(
            demo("ev-clasico", 2, "21:00", "FC Barcelona vs Real Madrid", "El Clásico · La Liga Matchday 18", "Football", "FC Barcelona", "Real Madrid"),
            demo("ev-atleti", 3, "18:30", "FC Barcelona vs Atlético Madrid", "La Liga · Matchday 22", "Football", "FC Barcelona", "Atlético Madrid"),
            demo("ev-concert", 3, "20:00", "Summer Stadium Concert", "Live music · Open air", "Concert", null, null),
        )
    }

    private fun seriesDef(id: String) = seriesDefs.firstOrNull { it.series.id == id }

    /** What's on now: each series' next date that hasn't started, soonest first. */
    fun events(nowMillis: Long = System.currentTimeMillis()): List<Event> =
        seriesDefs.map { d -> EventSchedule.next(d.series, nowMillis).let { d.build(it.id, it.label, it.startsAtMillis) } }
            .sortedBy { it.startsAtMillis }

    val events: List<Event> get() = events()

    /** Any date of any series, past ones included (old tickets and holds still resolve). */
    fun event(id: String): Event? =
        EventSchedule.parse(id) { seriesDef(it)?.series }?.let { occ ->
            seriesDef(occ.seriesId)!!.build(occ.id, occ.label, occ.startsAtMillis)
        }


    /** Seats already sold when the demo starts. Sales come in blocks, like real ones do. */
    fun initiallyBookedSeatIds(eventId: String): Set<String> {
        val event = event(eventId) ?: return emptySet()
        val rnd = Random(event.id.hashCode())
        val result = HashSet<String>()
        event.venue.stands.forEach { stand ->
            val fill = 0.25f + rnd.nextFloat() * 0.65f
            var booked = false
            stand.seats.forEach { seat ->
                // Keep the previous state most of the time to form blocks.
                if (rnd.nextFloat() > 0.7f) booked = rnd.nextFloat() < fill
                if (booked) result += seat.id
            }
        }
        return result
    }
}
