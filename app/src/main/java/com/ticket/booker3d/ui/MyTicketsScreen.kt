package com.ticket.booker3d.ui

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import com.ticket.booker3d.AppGraph
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.ticket.booker3d.render.SceneColors
import com.ticket.booker3d.ui.theme.Coral
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.alpha
import com.ticket.booker3d.data.EventSchedule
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
import com.ticket.booker3d.data.Ticket
import com.ticket.booker3d.ui.theme.Electric
import com.ticket.booker3d.ui.theme.Glass
import com.ticket.booker3d.ui.theme.Gold
import com.ticket.booker3d.ui.theme.Night
import com.ticket.booker3d.ui.theme.TextLow
import com.ticket.booker3d.ui.theme.TextMid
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
    onOpenScanner: () -> Unit = {},
    onSignOut: () -> Unit = {},
    vm: TicketsViewModel = viewModel(factory = TicketsViewModel.Factory),
) {
    BackHandler(onBack = onBack)
    val ui by vm.ui.collectAsState()
    // Ticks every minute, so a ticket turns expired while the screen is open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(60_000); value = System.currentTimeMillis() }
    }
    // Upcoming first, soonest first; then cancelled; then expired ones, most recent first.
    val (cancelled, live) = ui.tickets.partition { !it.isActive }
    val (expired, upcoming) = live.partition { EventSchedule.isOver(it.startsAtMillis, now) }
    val upcomingSorted = upcoming.sortedBy { if (it.startsAtMillis > 0) it.startsAtMillis else Long.MAX_VALUE }
    val expiredSorted = expired.sortedByDescending { it.startsAtMillis }
    // One ticket open at a time, showing its QR code.
    var openRef by rememberSaveable { mutableStateOf<String?>(null) }
    // After a cancel or transfer the open ticket may be gone from Upcoming: fall back to the next one.
    val shownRef = openRef?.takeIf { ref -> upcomingSorted.any { it.bookingRef == ref } } ?: upcomingSorted.firstOrNull()?.bookingRef
    var cancelRef by rememberSaveable { mutableStateOf<String?>(null) }
    var transferRef by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(ui.message) {
        ui.message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }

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
                    if (ui.canScan) TextButton(onClick = onOpenScanner) { Text("Gate") }
                    if (ui.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else TextButton(onClick = vm::refresh) { Text("Refresh") }
                }
            }
            item {
                if (AppGraph.signInRequired) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignedIn(ui.email, onSignOut)
                        if (ui.needsVerification) VerifyEmail(onCheck = { vm.checkVerification() }, onResend = { vm.checkVerification(resend = true) })
                    }
                } else YourId(vm.userId)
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
                TicketCard(
                    ticket, expanded = ticket.bookingRef == shownRef, expired = false,
                    onClick = { openRef = ticket.bookingRef },
                    busy = ui.busyRef == ticket.bookingRef,
                    onCancel = { cancelRef = ticket.bookingRef }.takeIf { !ui.offline },
                    onTransfer = { transferRef = ticket.bookingRef }.takeIf { !ui.offline },
                )
            }
            if (cancelled.isNotEmpty()) {
                item(key = "cancelled-header") {
                    Text("CANCELLED", style = MaterialTheme.typography.labelMedium, color = TextLow, modifier = Modifier.padding(top = 8.dp))
                }
                items(cancelled.sortedByDescending { it.cancelledAtMillis ?: 0 }, key = { it.bookingRef }) { ticket ->
                    TicketCard(ticket, expanded = false, expired = true, onClick = {})
                }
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
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp))
    }

    ui.tickets.firstOrNull { it.bookingRef == cancelRef }?.let { t ->
        AlertDialog(
            onDismissRequest = { cancelRef = null },
            title = { Text("Cancel this booking?") },
            text = {
                Text(
                    "${t.eventTitle}\n${t.seats.size} " + (if (t.seats.size == 1) "seat" else "seats") +
                        " · €${t.totalPrice} will be refunded" + (t.paidWith?.let { " to $it" } ?: "") +
                        ".\n\n" + (if (t.seats.size == 1) "The seat goes" else "The seats go") + " back on sale. This can't be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.cancel(t.bookingRef); cancelRef = null }) { Text("Cancel booking", color = Coral) }
            },
            dismissButton = { TextButton(onClick = { cancelRef = null }) { Text("Keep it") } },
        )
    }

    ui.tickets.firstOrNull { it.bookingRef == transferRef }?.let { t ->
        var to by rememberSaveable(t.bookingRef) { mutableStateOf("") }
        val byEmail = AppGraph.signInRequired
        AlertDialog(
            onDismissRequest = { transferRef = null },
            title = { Text("Send this ticket") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        (if (byEmail) "Enter the email they sign in to TicketBooker with (they need to have signed in once). "
                        else "Enter the user ID shown at the top of their My tickets screen. ") +
                            "The ticket moves to them, and your copy of the code stops working.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = to, onValueChange = { to = it.trim() }, singleLine = true,
                        label = { Text(if (byEmail) "Their email" else "Their user ID") },
                        placeholder = { Text(if (byEmail) "name@gmail.com" else "device-…") },
                        keyboardOptions = KeyboardOptions(keyboardType = if (byEmail) KeyboardType.Email else KeyboardType.Text),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = to.isNotBlank(), onClick = { vm.transfer(t.bookingRef, to); transferRef = null }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { transferRef = null }) { Text("Back") } },
        )
    }
}

/** Until the email is confirmed, the server ignores it: friends can't send tickets to it yet. */
@Composable
private fun VerifyEmail(onCheck: () -> Unit, onResend: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Glass).padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 4.dp)) {
        Text("Confirm your email", style = MaterialTheme.typography.titleSmall, color = Gold)
        Text(
            "Open the link we emailed you. Until then, friends can't send tickets to this address.",
            style = MaterialTheme.typography.bodySmall, color = TextLow, modifier = Modifier.padding(end = 10.dp),
        )
        Row {
            TextButton(onClick = onCheck) { Text("I've confirmed it") }
            TextButton(onClick = onResend) { Text("Send again") }
        }
    }
}

/** The signed-in account, with sign-out. Your email is what a friend types to send you a ticket. */
@Composable
private fun SignedIn(email: String?, onSignOut: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Glass).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("SIGNED IN · FRIENDS SEND TICKETS TO", style = MaterialTheme.typography.labelSmall, color = TextLow)
            Text(email ?: "…", style = MaterialTheme.typography.titleSmall)
        }
        TextButton(onClick = { confirm = true }) { Text("Sign out") }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Sign out?") },
            text = { Text("Your tickets stay in your account; sign in again to see them.") },
            confirmButton = { TextButton(onClick = { confirm = false; onSignOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

/** This phone's user ID: what a friend types to send you a ticket. */
@Composable
private fun YourId(userId: String) {
    val clipboard = LocalClipboardManager.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Glass).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("YOUR USER ID · FOR RECEIVING TICKETS", style = MaterialTheme.typography.labelSmall, color = TextLow)
            Text(userId, style = MaterialTheme.typography.titleSmall)
        }
        TextButton(onClick = { clipboard.setText(AnnotatedString(userId)) }) { Text("Copy") }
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
private fun TicketCard(
    ticket: Ticket,
    expanded: Boolean,
    expired: Boolean,
    onClick: () -> Unit,
    busy: Boolean = false,
    onCancel: (() -> Unit)? = null,
    onTransfer: (() -> Unit)? = null,
) {
    val cancelled = !ticket.isActive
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
                    if (cancelled) "CANCELLED" else "EXPIRED", style = MaterialTheme.typography.labelSmall, color = Color.White,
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
        ticket.transferredFrom?.let {
            Text("Sent to you by $it", style = MaterialTheme.typography.bodySmall, color = TextMid)
        }
        ticket.usedAtMillis?.let {
            Text(
                "✓ Scanned in at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)),
                style = MaterialTheme.typography.labelLarge, color = SceneColors.Available,
            )
        }
        if (cancelled) {
            Text(
                "Cancelled · €${ticket.refundedAmount ?: ticket.totalPrice} refunded" + (ticket.paidWith?.let { " to $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = TextMid,
            )
        } else if (expired) {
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
                if (ticket.seats.size == 1) "Show this at the gate · admits 1 person"
                else "Show this at the gate · one code admits all ${ticket.seats.size} people",
                style = MaterialTheme.typography.bodySmall, color = TextMid,
            )
            // Changes are only allowed before kick-off and before the gate scans it (the server checks too).
            if (ticket.usedAtMillis == null && (onCancel != null || onTransfer != null)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Working…", style = MaterialTheme.typography.bodySmall, color = TextMid)
                    } else {
                        onTransfer?.let { OutlinedButton(onClick = it, modifier = Modifier.weight(1f)) { Text("Transfer") } }
                        onCancel?.let {
                            OutlinedButton(onClick = it, modifier = Modifier.weight(1f)) { Text("Cancel & refund", color = Coral) }
                        }
                    }
                }
            }
        } else {
            Text("Tap to show the QR code", style = MaterialTheme.typography.bodySmall, color = Electric)
        }
    }
}

/** What the gate scanner reads: the code the server signed. Older saved tickets without one get an unsigned stand-in until the next refresh. */
fun ticketQrPayload(t: Ticket) = t.qr ?: "TICKETBOOKER|${t.bookingRef}|${t.eventId}|${t.seats.joinToString(",") { it.seatId }}"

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
