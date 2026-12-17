package com.example.ticketbooker.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ticketbooker.data.ScanResult
import com.example.ticketbooker.ui.theme.Glass
import com.example.ticketbooker.ui.theme.Gold
import com.example.ticketbooker.ui.theme.Night
import com.example.ticketbooker.ui.theme.TextMid
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * The gate: staff scan a ticket's QR code and the server says whether to let them in. The
 * signature catches made-up or edited codes; the server catches reused, cancelled and
 * transferred-away tickets. Codes can also be typed or pasted, for testing without a camera.
 */
@Composable
fun ScannerScreen(onBack: () -> Unit, vm: ScannerViewModel = viewModel(factory = ScannerViewModel.Factory)) {
    BackHandler(onBack = onBack)
    val state by vm.state.collectAsState()
    var typed by rememberSaveable { mutableStateOf("") }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(vm::check) // null when the user backed out of the camera
    }
    fun launchCamera() = scan.launch(
        ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Point at the ticket's QR code")
            .setBeepEnabled(false)
            .setOrientationLocked(false),
    )
    // Ask for the camera ourselves: if it's refused, the scanner library only says "camera problem".
    val context = LocalContext.current
    var cameraRefused by rememberSaveable { mutableStateOf(false) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraRefused = !granted
        if (granted) launchCamera()
    }
    fun openCamera() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) launchCamera() else askCamera.launch(Manifest.permission.CAMERA)
    }

    Box(Modifier.fillMaxSize().background(Night)) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Glass)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) { Text("←", style = MaterialTheme.typography.titleLarge, color = Color.White) }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("STAFF", style = MaterialTheme.typography.labelSmall, color = Gold)
                    Text("Gate scanner", style = MaterialTheme.typography.headlineMedium)
                }
            }

            when (val s = state) {
                ScannerViewModel.State.Idle -> Text(
                    "Scan a ticket's QR code. Each ticket admits once: a second scan is refused.",
                    style = MaterialTheme.typography.bodyMedium, color = TextMid,
                )
                ScannerViewModel.State.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Checking…", style = MaterialTheme.typography.titleMedium)
                }
                is ScannerViewModel.State.Result -> Verdict(s.result)
                is ScannerViewModel.State.Failed -> VerdictBox(Color(0xFF92400E), "NOT CHECKED", s.message)
            }

            Button(onClick = { vm.reset(); openCamera() }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text(if (state is ScannerViewModel.State.Idle) "Scan with camera" else "Scan next ticket")
            }

            if (cameraRefused) {
                Text(
                    "Camera access is off, so the scanner can't open. Allow it in Settings › Apps › TicketBooker › Permissions, " +
                        "or type the code below.",
                    style = MaterialTheme.typography.bodyMedium, color = Gold,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("No camera? Type or paste the code", style = MaterialTheme.typography.labelMedium, color = TextMid)
            OutlinedTextField(
                value = typed, onValueChange = { typed = it }, singleLine = true,
                placeholder = { Text("TB1|…") }, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { vm.check(typed); typed = "" },
                enabled = typed.isNotBlank() && state != ScannerViewModel.State.Checking,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Check code") }
        }
    }
}

@Composable
private fun Verdict(r: ScanResult) {
    val (color, title) = when (r.verdict) {
        ScanResult.Verdict.ADMIT -> Color(0xFF15803D) to "ADMIT"
        ScanResult.Verdict.ALREADY_USED -> Color(0xFFB45309) to "ALREADY USED"
        ScanResult.Verdict.CANCELLED -> Color(0xFFB91C1C) to "CANCELLED"
        ScanResult.Verdict.OLD_COPY -> Color(0xFFB91C1C) to "OLD COPY"
        ScanResult.Verdict.EXPIRED -> Color(0xFF475569) to "EVENT ENDED"
        ScanResult.Verdict.FORGED -> Color(0xFFB91C1C) to "NOT VALID"
    }
    val t = r.ticket
    val details = if (t == null) null else buildString {
        append(t.eventTitle).append('\n')
        t.seats.forEach { append("${it.standName} · Row ${it.row}, Seat ${it.number}\n") }
        append(t.bookingRef)
    }
    VerdictBox(color, title, r.message, details)
}

@Composable
private fun VerdictBox(color: Color, title: String, message: String, details: String? = null) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(color).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineLarge, color = Color.White)
        Text(message, style = MaterialTheme.typography.titleMedium, color = Color.White)
        details?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f)) }
    }
}
