package com.example.ticketbooker.ui

import androidx.compose.runtime.saveable.rememberSaveable
import com.example.ticketbooker.geometry.BowlGeometry
import com.example.ticketbooker.geometry.StadiumGeometry

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import com.example.ticketbooker.render.SeatStyle
import com.example.ticketbooker.ui.theme.Glass
import com.example.ticketbooker.ui.theme.Gold
import com.example.ticketbooker.ui.theme.Night
import com.example.ticketbooker.ui.theme.TextLow
import com.example.ticketbooker.ui.theme.TextMid
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ticketbooker.data.BookingApi
import com.example.ticketbooker.data.Ticket
import androidx.compose.ui.text.style.TextAlign
import com.example.ticketbooker.model.Event
import com.example.ticketbooker.model.SeatStatus
import com.example.ticketbooker.model.Stand
import com.example.ticketbooker.render.Camera
import com.example.ticketbooker.render.CameraPose
import com.example.ticketbooker.render.CameraRig
import com.example.ticketbooker.render.SceneColors
import com.example.ticketbooker.render.OverlayOptions
import com.example.ticketbooker.render.StadiumScene
import com.example.ticketbooker.render.drawOverlay
import com.example.ticketbooker.render.rememberSeatModels
import com.example.ticketbooker.render.pickSeat
import com.example.ticketbooker.render.pickStand
import kotlinx.coroutines.launch

private class PoseHolder { var pose: CameraPose? = null }

/**
 * Booking state lives in [VenueViewModel]. Camera state (orbit, zoom, look-around and the fly-in
 * animation) is view-only, so it stays here.
 */
@Composable
fun VenueScreen(
    event: Event,
    venueModel: ByteArray,
    onBack: () -> Unit,
    onOpenTickets: () -> Unit,
    vm: VenueViewModel = viewModel(key = event.id, factory = VenueViewModel.factory(event)),
) {
    val venue = event.venue
    val venueExtent = remember(venue) { CameraRig.venueExtent(venue) }
    val standsById = remember(venue) { venue.stands.associateBy { it.id } }
    val seatsById = remember(venue) { venue.stands.flatMap { it.seats }.associateBy { it.id } }

    val ui by vm.ui.collectAsState()
    val statuses by vm.seatStatuses.collectAsState()
    val taken by vm.takenPerStand.collectAsState()
    val connected by vm.isConnected.collectAsState()
    val mode = ui.mode

    var orbitYaw by remember { mutableFloatStateOf(0f) }
    // Stand view: how far the camera has slid along the stand from its middle (metres).
    var standSlide by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var lookYaw by remember { mutableFloatStateOf(0f) }
    var lookPitch by remember { mutableFloatStateOf(0f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val transition = remember { Animatable(1f) }
    val poseHolder = remember { PoseHolder() }
    var fromPose by remember { mutableStateOf<CameraPose?>(null) }

    // The bottom panel can be folded down to one line to see more of the stadium.
    // A new stand or seat opens it again, since that's when its details are wanted.
    var panelCollapsed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(mode, ui.inspectedStandId) { panelCollapsed = false }

    // ---- Camera ----
    val aspect = if (canvasSize.height > 0) canvasSize.width / canvasSize.height.toFloat() else 0.5f
    val targetPose = when (mode) {
        ViewMode.Overview -> CameraRig.overview(aspect, orbitYaw, zoom, venueExtent)
        is ViewMode.StandFocus -> CameraRig.stand(standsById.getValue(mode.standId), aspect, orbitYaw, zoom, standSlide)
        is ViewMode.SeatView -> CameraRig.seat(seatsById.getValue(mode.seatId), lookYaw, lookPitch)
    }
    val t = transition.value
    val from = fromPose
    val pose = if (from != null && t < 1f) CameraPose.blend(from, targetPose, t) else targetPose
    poseHolder.pose = pose
    val camera = Camera(pose, canvasSize.width.toFloat().coerceAtLeast(1f), canvasSize.height.toFloat().coerceAtLeast(1f))
    val currentCamera by rememberUpdatedState(camera)
    val currentMode by rememberUpdatedState(mode)

    LaunchedEffect(mode) {
        val start = poseHolder.pose ?: return@LaunchedEffect
        orbitYaw = 0f; standSlide = 0f; zoom = 1f; lookYaw = 0f; lookPitch = 0f
        fromPose = start
        transition.snapTo(0f)
        transition.animateTo(1f, tween(durationMillis = 1100, easing = FastOutSlowInEasing))
    }

    fun goBack() {
        when {
            ui.checkout != null -> vm.closeCheckout()
            ui.lastTicket != null -> vm.ticketShown()
            ui.basketOpen -> vm.setBasketOpen(false)
            !vm.back() -> onBack()
        }
    }
    BackHandler { goBack() }

    val snackbar = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    LaunchedEffect(ui.message) {
        val msg = ui.message ?: return@LaunchedEffect
        vm.messageShown() // clearing re-keys this effect, so show from a scope it doesn't own
        snackbarScope.launch { snackbar.showSnackbar(msg) }
    }

    // ---- Input ----
    // Small far-away seats still get a finger-sized target (the nearest seat within it wins).
    val seatTapRadiusPx = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    fun onTap(p: Offset) {
        when (val m = currentMode) {
            ViewMode.Overview -> vm.onOverviewStandTapped(pickStand(currentCamera, venue, p)?.id)
            is ViewMode.StandFocus -> pickSeat(currentCamera, standsById.getValue(m.standId), p, minRadiusPx = seatTapRadiusPx)?.let { vm.openSeat(it.id) }
            is ViewMode.SeatView -> Unit
        }
    }

    fun onTransform(pan: Offset, zoomChange: Float) {
        when (currentMode) {
            ViewMode.Overview -> {
                orbitYaw -= pan.x * 0.005f
                zoom = (zoom * zoomChange).coerceIn(0.8f, 3f)
            }
            is ViewMode.StandFocus -> {
                // Slide along the stand, so its ends can be reached; the seats follow the finger.
                val stand = standsById.getValue((currentMode as ViewMode.StandFocus).standId)
                val cam = currentCamera
                val metresPerPx = (cam.pose.eye - cam.pose.target).length() / cam.focal
                // Moving the camera along +along shifts the picture the other way on screen.
                val sign = if (alongRunsRight(cam, stand)) -1f else 1f
                val limit = CameraRig.standSlideLimit(stand)
                standSlide = (standSlide + sign * pan.x * metresPerPx).coerceIn(-limit, limit)
                zoom = (zoom * zoomChange).coerceIn(0.8f, 4f)
            }
            is ViewMode.SeatView -> {
                lookYaw = (lookYaw + pan.x * 0.003f).coerceIn(-1.6f, 1.6f)
                lookPitch = (lookPitch + pan.y * 0.002f).coerceIn(-0.5f, 0.6f)
            }
        }
    }

    val textMeasurer = rememberTextMeasurer()
    // Seat-map colors where you're choosing; people and empty seats where you're looking.
    val seatStyles = remember(mode) {
        venue.stands.associate { s ->
            s.id to when (mode) {
                ViewMode.Overview -> SeatStyle.STATUS
                is ViewMode.StandFocus -> if (s.id == mode.standId) SeatStyle.STATUS else SeatStyle.REALISTIC
                is ViewMode.SeatView -> SeatStyle.REALISTIC
            }
        }
    }
    val selectedSeatId = (mode as? ViewMode.SeatView)?.seatId
    // Detailed seats and people only where you're close: the stand you're browsing or sitting in
    // (and the other tier of that side). Everything else stays simple, so the overview stays light.
    val detailedStands = remember(mode) {
        val focus = when (mode) {
            ViewMode.Overview -> null
            is ViewMode.StandFocus -> standsById.getValue(mode.standId)
            is ViewMode.SeatView -> standsById.getValue(mode.standId)
        }
        focus?.let { f -> venue.stands.filter { BowlGeometry.sameSection(it, f) }.map { it.id }.toSet() }.orEmpty()
    }
    val seatModels = rememberSeatModels(venue, statuses, seatStyles, selectedSeatId, detailedStands)
    val hiddenRoofs = remember(mode) {
        when (mode) {
            ViewMode.Overview -> venue.stands.map { it.id }.toSet() // see the whole seat map from above
            is ViewMode.StandFocus -> {
                val stand = standsById.getValue(mode.standId)
                venue.stands.filter { BowlGeometry.sameSection(it, stand) }.map { it.id }.toSet()
            }
            is ViewMode.SeatView -> emptySet()
        }
    }
    val overlay = when (mode) {
        ViewMode.Overview -> OverlayOptions(highlightStandId = ui.inspectedStandId, showPriceLabels = t >= 1f)
        is ViewMode.StandFocus -> OverlayOptions()
        is ViewMode.SeatView -> OverlayOptions(selectedSeatId = mode.seatId)
    }

    // No background on this Box: SurfaceView renders behind the window, so anything painted here would hide it.
    Box(Modifier.fillMaxSize()) {
        StadiumScene(
            venue = venue,
            venueModel = venueModel,
            seatModels = seatModels,
            pose = pose,
            hiddenRoofStandIds = hiddenRoofs,
            modifier = Modifier.fillMaxSize(),
        )
        // Transparent layer on top: gestures, labels and highlights, using the same camera math.
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .pointerInput(Unit) { detectTapGestures { onTap(it) } }
                .pointerInput(Unit) { detectTransformGestures { _, pan, zoomChange, _ -> onTransform(pan, zoomChange) } }
                .pointerInput(Unit) {
                    // Real hover for mouse and stylus (emulator, Chromebook, tablets).
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            val change = e.changes.firstOrNull() ?: continue
                            if (change.type != PointerType.Mouse && change.type != PointerType.Stylus) continue
                            if (currentMode != ViewMode.Overview) continue
                            when (e.type) {
                                PointerEventType.Move, PointerEventType.Enter ->
                                    vm.inspectStand(pickStand(currentCamera, venue, change.position)?.id)
                                PointerEventType.Exit -> vm.inspectStand(null)
                            }
                        }
                    }
                },
        ) {
            drawOverlay(camera, venue, overlay, textMeasurer)
        }

        // Scrim so the header reads over a bright sky or roof.
        Box(
            Modifier.fillMaxWidth().height(170.dp).align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent))),
        )

        Column(Modifier.align(Alignment.TopStart).systemBarsPadding().padding(16.dp)) {
            TopBar(event, mode, standsById, onBack = ::goBack)
            if (!connected) {
                Spacer(Modifier.height(10.dp))
                StatusPill("Reconnecting… seat colors may be out of date", SceneColors.Held)
            }
            ui.basket?.let { basket ->
                Spacer(Modifier.height(10.dp))
                HoldBanner(basket, onClick = { vm.setBasketOpen(!ui.basketOpen) })
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(12.dp)) {
            SnackbarHost(snackbar)
            val basket = ui.basket
            ui.checkout?.let { checkout ->
                CheckoutSheet(
                    checkout, basket,
                    onPay = vm::payWithCard, onVerify = vm::verifyPayment, onClose = vm::closeCheckout,
                )
            }
            val ticket = ui.lastTicket
            if (mode is ViewMode.StandFocus && ticket == null && !ui.basketOpen) {
                val stand = standsById.getValue(mode.standId)
                val mid = (stand.rows - 1) / 2f
                val middle = (StadiumGeometry.rowMin(stand, mid) + StadiumGeometry.rowMax(stand, mid)) / 2f
                val limit = CameraRig.standSlideLimit(stand)
                StandMiniMap(
                    stand = stand,
                    statuses = statuses,
                    viewCenter = middle + standSlide,
                    viewHalfWidth = (camera.pose.eye - camera.pose.target).length() * (camera.width / 2f) / camera.focal,
                    mirrored = !alongRunsRight(camera, stand),
                    onJump = { standSlide = (it - middle).coerceIn(-limit, limit) },
                    modifier = Modifier.align(Alignment.End).padding(bottom = 8.dp),
                )
            }
            when {
                ticket != null -> BookedCard(ticket, onTickets = { vm.ticketShown(); onOpenTickets() }, onDone = vm::ticketShown)
                ui.basketOpen && basket != null -> BasketCard(
                    basket, ui.busy,
                    onSeat = { vm.setBasketOpen(false); vm.openSeat(it) },
                    onRemove = vm::removeSeat, onPay = vm::openCheckout, onReleaseAll = vm::releaseHold,
                    onClose = { vm.setBasketOpen(false) },
                )
                panelCollapsed -> CollapsedPanel(
                    title = when (mode) {
                        ViewMode.Overview -> ui.inspectedStandId?.let(standsById::get)?.let { "${it.name} · €${it.price}" } ?: "Choose a stand"
                        is ViewMode.StandFocus -> standsById.getValue(mode.standId).let { "${it.name} · €${it.price}" }
                        is ViewMode.SeatView -> seatsById.getValue(mode.seatId).let { seat ->
                            "${standsById.getValue(mode.standId).name.substringBefore(" ·")} · Row ${seat.row + 1}, Seat ${seat.number + 1}"
                        }
                    },
                    onExpand = { panelCollapsed = false },
                )
                else -> Column {
                CollapseHandle(onCollapse = { panelCollapsed = true })
                when (mode) {
                ViewMode.Overview -> {
                    val stand = ui.inspectedStandId?.let(standsById::get)
                    if (stand == null) {
                        HintCard("Choose a stand", "Tap a stand to see its prices and free seats. Drag to rotate, pinch to zoom.")
                    } else {
                        StandCard(stand, available = stand.seats.size - (taken[stand.id] ?: 0)) {
                            Button(onClick = { vm.openStand(stand.id) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                                Text("View seats  →", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                is ViewMode.StandFocus -> {
                    val stand = standsById.getValue(mode.standId)
                    StandCard(stand, available = stand.seats.size - (taken[stand.id] ?: 0)) {
                        Legend()
                        FindTogether(
                            count = ui.partySize, busy = ui.busy,
                            max = BookingApi.MAX_SEATS_PER_HOLD - (basket?.seats?.size ?: 0),
                            onCount = vm::setPartySize, onFind = { vm.holdBestTogether(stand.id) },
                        )
                        Text("…or tap a seat to see the view from it. Drag sideways to move along the stand.", style = MaterialTheme.typography.bodySmall, color = TextMid)
                    }
                }
                is ViewMode.SeatView -> {
                    val stand = standsById.getValue(mode.standId)
                    val seat = seatsById.getValue(mode.seatId)
                    SeatCard(
                        stand = stand,
                        row = seat.row + 1,
                        number = seat.number + 1,
                        status = statuses[seat.id] ?: SeatStatus.AVAILABLE,
                        basket = basket,
                        busy = ui.busy,
                        onHold = { vm.holdSeat(seat.id) },
                        onPay = vm::openCheckout,
                        onRemove = { vm.removeSeat(seat.id) },
                        onOpenBasket = { vm.setBasketOpen(true) },
                        onBackToStand = { vm.openStand(stand.id) },
                    )
                }
            }
            }
            }
        }
    }
}

@Composable
private fun TopBar(event: Event, mode: ViewMode, stands: Map<String, Stand>, onBack: () -> Unit) {
    val crumb = when (mode) {
        ViewMode.Overview -> "${event.venue.name} · " + if (event.startsAtMillis > 0) EventTime.label(event.startsAtMillis, System.currentTimeMillis()) else event.dateLabel
        is ViewMode.StandFocus -> stands.getValue(mode.standId).name
        is ViewMode.SeatView -> "View from your seat"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Glass)
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) { Text("←", style = MaterialTheme.typography.titleLarge, color = Color.White) }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(event.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(crumb, style = MaterialTheme.typography.labelMedium, color = TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Required credit for imported venue shapes (e.g. OpenStreetMap's ODbL).
            event.venue.attribution?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = TextLow, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color, contentColor = Night) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

@Composable
private fun HoldBanner(hold: BasketUi, onClick: () -> Unit) {
    val urgent = hold.remainingSeconds <= 30
    val pulse by rememberInfiniteTransition(label = "hold").animateFloat(
        0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot",
    )
    Surface(
        shape = RoundedCornerShape(50),
        color = if (urgent) SceneColors.Booked else SceneColors.MyHold,
        contentColor = Color.White,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).alpha(pulse).background(Color.White, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(
                hold.seats.singleOrNull()?.let { "${it.label} held" } ?: "${hold.seats.size} seats held",
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(Modifier.width(10.dp))
            Text(formatCountdown(hold.remainingSeconds), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Whether the stand's along axis points to the right on screen for [cam]. */
private fun alongRunsRight(cam: Camera, stand: Stand): Boolean {
    val t = cam.pose.target
    val a = cam.project(t + CameraRig.standAlong(stand))?.x ?: return true
    val o = cam.project(t)?.x ?: return true
    return a >= o
}

/** Small handle above the panel; tap to fold it down. */
@Composable
private fun CollapseHandle(onCollapse: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(Glass)
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
                .clickable(onClickLabel = "Hide details", onClick = onCollapse)
                .padding(horizontal = 18.dp, vertical = 8.dp),
        ) { Chevron(down = true) }
    }
}

/** The panel folded to one line; tap to open it. */
@Composable
private fun CollapsedPanel(title: String, onExpand: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Glass)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
            .clickable(onClickLabel = "Show details", onClick = onExpand)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Chevron(down = false)
    }
}

@Composable
private fun Chevron(down: Boolean) {
    Canvas(Modifier.size(width = 18.dp, height = 10.dp)) {
        val y0 = if (down) 0f else size.height
        val y1 = if (down) size.height else 0f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, y0); lineTo(size.width / 2f, y1); lineTo(size.width, y0)
        }
        drawPath(path, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Frosted card floating over the 3D scene. */
@Composable
private fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Glass)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun HintCard(title: String, text: String) = GlassCard {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = TextMid)
}

@Composable
private fun Price(price: Int, caption: String = "per ticket") {
    Column(horizontalAlignment = Alignment.End) {
        Text("€$price", style = MaterialTheme.typography.headlineMedium, color = Gold)
        Text(caption.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextMid)
    }
}

@Composable
private fun StandCard(stand: Stand, available: Int, content: @Composable ColumnScope.() -> Unit) = GlassCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (stand.tier == 0) "LOWER TIER" else "UPPER TIER", style = MaterialTheme.typography.labelSmall, color = Gold)
            Text(stand.name.substringBefore(" ·"), style = MaterialTheme.typography.titleLarge)
        }
        Price(stand.price)
    }
    val fraction = available / stand.seats.size.toFloat()
    val barColor = when {
        fraction < 0.15f -> SceneColors.Booked
        fraction < 0.4f -> SceneColors.Held
        else -> SceneColors.Available
    }
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
        color = barColor,
        trackColor = Color.White.copy(alpha = 0.1f),
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
    Text(
        when {
            available == 0 -> "Sold out"
            fraction < 0.15f -> "Only $available seats left"
            else -> "$available of ${stand.seats.size} seats available"
        },
        style = MaterialTheme.typography.bodyMedium, color = TextMid,
    )
    content()
}

@Composable
private fun SeatCard(
    stand: Stand, row: Int, number: Int, status: SeatStatus, basket: BasketUi?, busy: Boolean,
    onHold: () -> Unit, onPay: () -> Unit, onRemove: () -> Unit, onOpenBasket: () -> Unit, onBackToStand: () -> Unit,
) = GlassCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("ROW $row · SEAT $number", style = MaterialTheme.typography.labelSmall, color = Gold)
            Text(stand.name.substringBefore(" ·"), style = MaterialTheme.typography.titleLarge)
            Text(if (stand.tier == 0) "Lower tier" else "Upper tier", style = MaterialTheme.typography.bodySmall, color = TextMid)
        }
        Price(stand.price)
    }
    val count = basket?.seats?.size ?: 0
    val (statusText, statusColor) = when (status) {
        SeatStatus.AVAILABLE ->
            (if (count == 0) "Available · holding it keeps it yours while you pay" else "Available · add it to your $count held") to SceneColors.Available
        SeatStatus.HELD -> "Someone is checking out with this seat. It may free up soon." to SceneColors.Held
        SeatStatus.BOOKED -> "Already booked" to SceneColors.Booked
        SeatStatus.MY_HOLD -> "In your basket · ${basket?.let { formatCountdown(it.remainingSeconds) } ?: ""} left to pay" to SceneColors.MyHold
        SeatStatus.YOURS -> "Booked by you ✓ Enjoy the match!" to SceneColors.Yours
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(statusColor, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(statusText, style = MaterialTheme.typography.bodyMedium, color = statusColor)
    }
    val buttonMod = Modifier.height(52.dp)
    @Composable
    fun PayButton(modifier: Modifier) = Button(
        onClick = onPay, enabled = !busy, modifier = modifier,
        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Night),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Night)
        else Text(if (count > 1) "Pay €${basket!!.total} · $count seats" else "Pay €${basket?.total ?: stand.price}", style = MaterialTheme.typography.titleMedium)
    }
    when (status) {
        SeatStatus.AVAILABLE -> when {
            basket == null -> Button(onClick = onHold, enabled = !busy, modifier = buttonMod.fillMaxWidth()) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                else Text("Hold this seat", style = MaterialTheme.typography.titleMedium)
            }
            basket.isFull -> Text(
                "Your basket is full (${BookingApi.MAX_SEATS_PER_HOLD} seats).", style = MaterialTheme.typography.bodyMedium, color = TextMid,
            )
            else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onHold, enabled = !busy, modifier = buttonMod.weight(1f)) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    else Text("Add seat · ${count + 1}/${BookingApi.MAX_SEATS_PER_HOLD}", style = MaterialTheme.typography.titleMedium)
                }
                OutlinedButton(onClick = onOpenBasket, modifier = buttonMod) { Text("Basket") }
            }
        }
        SeatStatus.MY_HOLD -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PayButton(buttonMod.weight(1f))
            OutlinedButton(onClick = onRemove, enabled = !busy, modifier = buttonMod) { Text("Remove") }
        }
        else -> Unit
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Drag to look around", style = MaterialTheme.typography.bodySmall, color = TextMid, modifier = Modifier.weight(1f))
        TextButton(onClick = onBackToStand) { Text("Other seats") }
    }
}

/** "Seats together" picker in the stand view: a count stepper and a find button. */
@Composable
private fun FindTogether(count: Int, max: Int, busy: Boolean, onCount: (Int) -> Unit, onFind: () -> Unit) {
    if (max <= 0) {
        Text("Your basket is full.", style = MaterialTheme.typography.bodyMedium, color = TextMid)
        return
    }
    val n = count.coerceAtMost(max)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.height(52.dp).clip(RoundedCornerShape(50)).border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(50)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { onCount(n - 1) }, enabled = n > 1) { Text("−", style = MaterialTheme.typography.titleLarge) }
            Text("$n", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(20.dp), textAlign = TextAlign.Center)
            TextButton(onClick = { onCount(n + 1) }, enabled = n < max) { Text("+", style = MaterialTheme.typography.titleLarge) }
        }
        Button(onClick = { onCount(n); onFind() }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
            else Text(if (n == 1) "Find best seat" else "Find $n together", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Everything held, with a total, one-tap removal and a single payment. */
@Composable
private fun BasketCard(
    basket: BasketUi, busy: Boolean, onSeat: (String) -> Unit, onRemove: (String) -> Unit,
    onPay: () -> Unit, onReleaseAll: () -> Unit, onClose: () -> Unit,
) = GlassCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("YOUR BASKET · ${formatCountdown(basket.remainingSeconds)} LEFT", style = MaterialTheme.typography.labelSmall, color = Gold)
            Text("${basket.seats.size} of ${BookingApi.MAX_SEATS_PER_HOLD} seats", style = MaterialTheme.typography.titleLarge)
        }
        TextButton(onClick = onClose) { Text("Close") }
    }
    basket.seats.forEach { seat ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onSeat(seat.seatId) }) {
            Box(Modifier.size(8.dp).background(SceneColors.MyHold, CircleShape))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(seat.label, style = MaterialTheme.typography.titleSmall)
                Text(seat.standName, style = MaterialTheme.typography.bodySmall, color = TextMid)
            }
            Text("€${seat.price}", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { onRemove(seat.seatId) }, enabled = !busy) { Text("✕") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = onPay, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Night),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Night)
            else Text("Pay €${basket.total}", style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(onClick = onReleaseAll, enabled = !busy, modifier = Modifier.height(52.dp)) { Text("Release all") }
    }
}

/** Shown once after payment. */
@Composable
private fun BookedCard(ticket: Ticket, onTickets: () -> Unit, onDone: () -> Unit) = GlassCard {
    Text("BOOKED ✓ · REF ${ticket.bookingRef}", style = MaterialTheme.typography.labelSmall, color = SceneColors.Available)
    Text(
        if (ticket.seats.size == 1) "Your seat is booked" else "Your ${ticket.seats.size} seats are booked",
        style = MaterialTheme.typography.titleLarge,
    )
    Text(
        ticket.seats.joinToString(" · ") { "Row ${it.row} Seat ${it.number}" } +
            " · €${ticket.totalPrice} paid" + (ticket.paidWith?.let { " with $it" } ?: ""),
        style = MaterialTheme.typography.bodyMedium, color = TextMid,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = onTickets, modifier = Modifier.weight(1f).height(52.dp)) {
            Text("View my tickets", style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(onClick = onDone, modifier = Modifier.height(52.dp)) { Text("Done") }
    }
}

@Composable
private fun Legend() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LegendItem(SceneColors.Available, "Available")
        LegendItem(SceneColors.Held, "Held")
        LegendItem(SceneColors.Booked, "Booked")
        LegendItem(SceneColors.MyHold, "Your hold")
        LegendItem(SceneColors.Yours, "Yours")
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextMid)
    }
}
