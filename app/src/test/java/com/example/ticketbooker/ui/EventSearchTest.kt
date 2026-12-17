package com.example.ticketbooker.ui

import com.example.ticketbooker.api.EventDto
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventSearchTest {
    private val clasico = EventDto(
        "ev-clasico-20261217", "FC Barcelona vs Real Madrid", "El Clásico · La Liga Matchday 18", "",
        "demo-stadium", "Demo Stadium", "Football", 45, "FC Barcelona", "Real Madrid",
    )

    @Test
    fun matchesAnyWordsInAnyOrder_ignoringCaseAndAccents() {
        assertTrue(matches(clasico, ""))
        assertTrue(matches(clasico, "real"))
        assertTrue(matches(clasico, "madrid barcelona"))
        assertTrue(matches(clasico, "clasico"))
        assertTrue(matches(clasico, "  CLÁSICO  "))
        assertTrue(matches(clasico, "demo stadium"))
        assertFalse(matches(clasico, "wembley"))
        assertFalse(matches(clasico, "real wembley"))
    }
}
