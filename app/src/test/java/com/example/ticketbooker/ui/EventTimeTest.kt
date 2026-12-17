package com.example.ticketbooker.ui

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventTimeTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(ist).toInstant().toEpochMilli()

    @Test
    fun labels() {
        val now = at("2026-12-17T12:18")
        assertEquals("Today · 21:00 IST", EventTime.label(at("2026-12-17T21:00"), now, ist))
        assertEquals("Tomorrow · 18:30 IST", EventTime.label(at("2026-12-18T18:30"), now, ist))
        assertEquals("Sat, 19 Dec · 20:00 IST", EventTime.label(at("2026-12-19T20:00"), now, ist))
        assertEquals("Today · 15:30 GMT", EventTime.label(at("2026-12-17T21:00"), now, ZoneId.of("GMT")))
    }

    @Test
    fun countdowns() {
        val start = at("2026-12-17T21:00")
        assertEquals("Starts in 8h 42m", EventTime.countdown(start, at("2026-12-17T12:18")))
        assertEquals("Starts in 5m", EventTime.countdown(start, at("2026-12-17T20:55")))
        assertEquals("Live now", EventTime.countdown(start, at("2026-12-17T22:00")))
        assertNull(EventTime.countdown(start, at("2026-12-16T12:00")))
        assertNull(EventTime.countdown(start, at("2026-12-18T01:00")))
    }
}
