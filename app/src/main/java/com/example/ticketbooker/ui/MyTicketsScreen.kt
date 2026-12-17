package com.example.ticketbooker.ui

import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.alpha
import com.example.ticketbooker.data.EventSchedule
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ticketbooker.data.Ticket
import com.example.ticketbooker.ui.theme.Electric
import com.example.ticketbooker.ui.theme.Glass
import com.example.ticketbooker.ui.theme.Gold
import com.example.ticketbooker.ui.theme.Night
import com.example.ticketbooker.ui.theme.TextLow
import com.example.ticketbooker.ui.theme.TextMid
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.text.DateFormat
import java.util.Date

@Composable
fun MyTicketsScreen(
    onBack: () -> Unit,
    onBrowse: () -> Unit,
    vm: TicketsViewModel = viewModel(factory = TicketsViewModel.Factory),
) {
    BackHandler(onBack = onBack)
    val ui by vm.ui.collectAsState()
    // Ticks every minute, so a ticket turns expired while the screen is open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(60_000); value = System.currentTimeMillis() }
    }
    // Upcoming first, soonest first; then expired ones, most recent first.
    val (expired, upcoming) = ui.tickets.partition { EventSchedule.isOver(it.startsAtMillis, now) }
    val upcomingSorted = upcoming.sortedBy { if (it.startsAtMillis > 0) it.startsAtMillis else Long.MAX_VALUE }
    val expiredSorted = expired.sortedByDescending { it.startsAtMillis }
    // One ticket open at a time, showing its QR code.
    var openRef by rememberSaveable { mutableStateOf<String?>(null) }
    val shownRef = openRef ?: upcomingSorted.firstOrNull()?.bookingRef

    Box(Modifier.fillMaxSize().background(Night)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().systemBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(Glass)
                            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape).clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) { Text("←", style = MaterialTheme.typography.titleLarge, color = Color.White) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("TICKETBOOKER", style = MaterialTheme.typography.labelSmall, color = Gold)
                        Text("My tickets", style = MaterialTheme.typography.headlineMedium)
                    }
                    if (ui.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else TextButton(onClick = vm::refresh) { Text("Refresh") }
                }
            }
            if (ui.offline) {
                item {
                    Text(
                        "Offline · showing tickets saved on this phone",
                        style = MaterialTheme.typography.labelMedium, color = Night,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Gold).padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
            if (ui.tickets.isEmpty() && !ui.loading) {
                item { EmptyTickets(onBrowse) }
            }
            items(upcomingSorted, key = { it.bookingRef }) { ticket ->
                TicketCard(ticket, expanded = ticket.bookingRef == shownRef, expired = false, onClick = { openRef = ticket.bookingRef })
            }
            if (expiredSorted.isNotEmpty()) {
                item(key = "expired-header") {
                    Text("EXPIRED", style = MaterialTheme.typography.labelMedium, color = TextLow, modifier = Modifier.padding(top = 8.dp))
                }
                items(expiredSorted, key = { it.bookingRef }) { ticket ->
                    TicketCard(ticket, expanded = false, expired = true, onClick = {})
                }
            }
        }
    }
}

@Composable
private fun EmptyTickets(onBrowse: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Glass).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("No tickets yet", style = MaterialTheme.typography.titleLarge)
        Text(
            "Seats you pay for show up here with a QR code for the gate. They're saved on your phone too.",
            style = MaterialTheme.typography.bodyMedium, color = TextMid,
        )
        Button(onClick = onBrowse, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Browse events") }
    }
}

/** A ticket stub: event, seats and total; tap to show the QR code for the gate. */
@Composable
private fun TicketCard(ticket: Ticket, expanded: Boolean, expired: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .alpha(if (expired) 0.5f else 1f)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1B2A4A), Color(0xFF101828))))
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(28.dp))
            .clickable(onClick = onClick)
            .animateContentSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val date = if (ticket.startsAtMillis > 0) EventTime.label(ticket.startsAtMillis, System.currentTimeMillis()) else ticket.dateLabel
            Text(date.uppercase(), style = MaterialTheme.typography.labelSmall, color = if (expired) TextMid else Gold, modifier = Modifier.weight(1f))
            if (expired) {
                Text(
                    "EXPIRED", style = MaterialTheme.typography.labelSmall, color = Color.White,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.15f))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(ticket.bookingRef, style = MaterialTheme.typography.labelMedium, color = TextMid)
        }
        Text(ticket.eventTitle, style = MaterialTheme.typography.titleLarge)
        Text(
            listOf(ticket.eventSubtitle, ticket.venueName).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = TextMid,
        )
        Spacer(Modifier.height(4.dp))
        ticket.seats.forEach { seat ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(Electric, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text("Row ${seat.row} · Seat ${seat.number}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(150.dp))
                Text(seat.standName, style = MaterialTheme.typography.bodySmall, color = TextMid, modifier = Modifier.weight(1f))
                Text("€${seat.price}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Booked " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ticket.bookedAtMillis)) +
                    (ticket.paidWith?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = TextLow, modifier = Modifier.weight(1f),
            )
            Text("€${ticket.totalPrice}", style = MaterialTheme.typography.titleMedium, color = Gold)
        }
        if (expired) {
            Text("This event has ended · the code no longer admits", style = MaterialTheme.typography.bodySmall, color = TextMid)
        } else if (expanded) {
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White).padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                QrCode(ticketQrPayload(ticket), Modifier.fillMaxWidth(0.72f).aspectRatio(1f))
            }
            Text(
                "Show this at the gate · one code admits all ${ticket.seats.size} " + if (ticket.seats.size == 1) "seat" else "seats",
                style = MaterialTheme.typography.bodySmall, color = TextMid,
            )
        } else {
            Text("Tap to show the QR code", style = MaterialTheme.typography.bodySmall, color = Electric)
        }
    }
}

/** What the gate scanner reads. A real system would sign this server-side so it can't be forged. */
fun ticketQrPayload(t: Ticket) = "TICKETBOOKER|${t.bookingRef}|${t.eventId}|${t.seats.joinToString(",") { it.seatId }}"

/** Draws [content] as a QR code (black modules on the card's white). */
@Composable
fun QrCode(content: String, modifier: Modifier = Modifier) {
    val matrix = remember(content) {
        QRCodeWriter().encode(
            content, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0),
        )
    }
    Canvas(modifier) {
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}
