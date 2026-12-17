package com.example.ticketbooker.data

import com.example.ticketbooker.api.Wire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Keeps the user's tickets on the phone, so My tickets works offline (at the gate, in a tunnel)
 * and survives the demo server restarting with an empty memory.
 */
class TicketStore(private val file: File) {

    suspend fun load(): List<Ticket> = withContext(Dispatchers.IO) {
        try {
            if (file.exists()) Wire.json.decodeFromString<List<Ticket>>(file.readText()) else emptyList()
        } catch (e: Exception) {
            emptyList() // a corrupt cache is not worth crashing over; the server copy refills it
        }
    }

    suspend fun save(tickets: List<Ticket>) = withContext(Dispatchers.IO) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(Wire.json.encodeToString(tickets))
        tmp.renameTo(file) // atomic on the same filesystem
    }

    /** Server tickets plus any cached ones the server no longer knows, newest first. */
    fun merge(fromServer: List<Ticket>, cached: List<Ticket>): List<Ticket> {
        val known = fromServer.map { it.bookingRef }.toSet()
        return (fromServer + cached.filter { it.bookingRef !in known }).sortedByDescending { it.bookedAtMillis }
    }
}
