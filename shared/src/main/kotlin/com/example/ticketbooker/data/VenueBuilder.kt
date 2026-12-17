package com.example.ticketbooker.data

import com.example.ticketbooker.api.EventDto
import com.example.ticketbooker.api.StandDto
import com.example.ticketbooker.api.VenueDto
import com.example.ticketbooker.geometry.StadiumGeometry
import com.example.ticketbooker.model.Event
import com.example.ticketbooker.model.Seat
import com.example.ticketbooker.model.Stand
import com.example.ticketbooker.model.Venue

/** Converts between the wire format and the in-memory model. Seats are generated here, the same way on every client. */
object VenueBuilder {

    fun build(dto: VenueDto): Venue = Venue(dto.id, dto.name, dto.stands.map(::buildStand), dto.attribution)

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

    fun toDto(v: Venue) = VenueDto(v.id, v.name, v.stands.map(::toDto), v.attribution)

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
