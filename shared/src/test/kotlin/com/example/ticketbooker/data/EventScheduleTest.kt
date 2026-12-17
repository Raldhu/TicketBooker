package com.example.ticketbooker.data

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EventScheduleTest {
    private val utc = ZoneId.of("UTC")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(utc).toInstant().toEpochMilli()
    private val series = EventSchedule.Series("ev-x", 3, LocalTime.of(20, 0))

    @Before fun zone() { EventSchedule.zone = utc }

    @Test
    fun nextDate_isAlwaysWithinTheCycle_andRollsWhenItStarts() {
        val now = at("2026-12-17T10:00")
        val first = EventSchedule.next(series, now)
        val days = (first.startsAtMillis - now) / 86_400_000.0
        assertTrue("$days days ahead", days > 0 && days <= 3)

        // Just before kick-off: same date. At kick-off: the next one, 3 days later, with a new ID.
        assertEquals(first, EventSchedule.next(series, first.startsAtMillis - 1))
        val second = EventSchedule.next(series, first.startsAtMillis)
        assertEquals(3L * 86_400_000, second.startsAtMillis - first.startsAtMillis)
        assertNotEquals(first.id, second.id)
    }

    @Test
    fun idsRoundTrip_andPastDatesStillResolve() {
        val occ = EventSchedule.next(series, at("2026-12-17T10:00"))
        assertEquals(occ, EventSchedule.parse(occ.id) { if (it == "ev-x") series else null })
        assertEquals(null, EventSchedule.parse("ev-x", { series }))
        assertEquals(null, EventSchedule.parse("ev-y-20261218") { if (it == "ev-x") series else null })
    }

    @Test
    fun ticketsExpireThreeHoursAfterKickOff() {
        val start = at("2026-12-19T20:00")
        assertFalse(EventSchedule.isOver(start, at("2026-12-19T22:59")))
        assertTrue(EventSchedule.isOver(start, at("2026-12-19T23:00")))
        assertFalse("unknown date never expires", EventSchedule.isOver(0, at("2030-01-01T00:00")))
    }

    @Test
    fun catalogue_listsOneUpcomingDatePerEvent_andTicketsCarryIt() {
        EventSchedule.zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val events = DemoData.events(now)
        assertTrue(events.all { it.startsAtMillis > now && it.startsAtMillis - now <= 3 * 86_400_000L })
        val e = events.first()
        assertEquals(e.startsAtMillis, DemoData.event(e.id)?.startsAtMillis)
        assertEquals(e.startsAtMillis, Tickets.describe("TB-1", e.id, listOf(e.venue.stands[0].seats[0].id), now).startsAtMillis)
    }
}
