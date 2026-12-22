package com.ticket.booker3d.data

import com.ticket.booker3d.api.EventDto
import com.ticket.booker3d.api.StandDto
import com.ticket.booker3d.api.VenueDto
import com.ticket.booker3d.geometry.StadiumGeometry
import com.ticket.booker3d.model.Event
import com.ticket.booker3d.model.Seat
import com.ticket.booker3d.model.Sport
import com.ticket.booker3d.model.Stand
import com.ticket.booker3d.model.Venue

/** Converts between the wire format and the in-memory model. Seats are generated here, the same way on every client. */
object VenueBuilder {

    fun build(dto: VenueDto): Venue = Venue(dto.id, dto.name, dto.stands.map(::buildStand), dto.attribution, dto.field)

    /**
     * [build], after completing the layout: a football ground's main stand is raised above the
     * dugouts and its corners filled; a cricket ground's curved stands are split into blocks.
     */
    fun buildComplete(dto: VenueDto): Venue = build(
        when (dto.field.sport) {
            Sport.FOOTBALL -> dto.copy(stands = CornerStands.addTo(Dugouts.liftMainSide(dto.stands)))
            Sport.CRICKET -> dto.copy(stands = dto.stands + RingStands.expand(dto.field, dto.ring), ring = emptyList())
        },
    )

    fun buildStand(d: StandDto): Stand {
        val frame = d.frame ?: StadiumGeometry.frame(d.side)
        val seats = ArrayList<Seat>(d.rows * d.seatsPerRow)
        for (row in 0 until d.rows) {
            val inRow = StadiumGeometry.seatsInRow(d.alongMin, d.alongMax, d.spreadMin, d.spreadMax, d.seatsPerRow, row)
            for (n in 0 until inRow) {
                val along = StadiumGeometry.alongFor(d.alongMin + d.spreadMin * row, d.alongMax + d.spreadMax * row, inRow, n)
                seats += Seat(
                    id = "${d.id}-R${row + 1}-S${n + 1}",
                    standId = d.id,
                    row = row,
                    number = n,
                    position = StadiumGeometry.rowPoint(frame, d.startDepth, d.startHeight, row.toFloat(), along),
                )
            }
        }
        return Stand(
            d.id, d.name, d.side, d.alongMin, d.alongMax, d.rows, d.seatsPerRow,
            d.startDepth, d.startHeight, d.price, seats, d.tier, d.frame, d.spreadMin, d.spreadMax,
        )
    }

    fun toDto(v: Venue) = VenueDto(v.id, v.name, v.stands.map(::toDto), v.attribution, v.field)

    fun toDto(s: Stand) = StandDto(
        s.id, s.name, s.side, s.tier, s.alongMin, s.alongMax, s.rows, s.seatsPerRow, s.startDepth, s.startHeight, s.price, s.frame, s.spreadMin, s.spreadMax,
    )

    fun toDto(e: Event) = EventDto(
        id = e.id, title = e.title, subtitle = e.subtitle, dateLabel = e.dateLabel,
        venueId = e.venue.id, venueName = e.venue.name, category = e.category,
        fromPrice = e.venue.stands.minOf { it.price }, homeTeam = e.homeTeam, awayTeam = e.awayTeam,
        startsAtMillis = e.startsAtMillis,
    )

    fun toEvent(dto: EventDto, venue: Venue) = Event(
        dto.id, dto.title, dto.subtitle, dto.dateLabel, venue, dto.category, dto.homeTeam, dto.awayTeam, dto.startsAtMillis,
    )
}
