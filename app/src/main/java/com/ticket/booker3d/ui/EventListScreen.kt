package com.ticket.booker3d.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.itemsIndexed
import com.ticket.booker3d.AppGraph
import com.ticket.booker3d.data.ServerState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ticket.booker3d.api.EventDto
import com.ticket.booker3d.ui.theme.Gold
import com.ticket.booker3d.ui.theme.Night
import com.ticket.booker3d.ui.theme.NightSurfaceHigh
import com.ticket.booker3d.ui.theme.TextMid
import kotlin.math.abs

@Composable
fun EventListScreen(
    onEventClick: (EventDto) -> Unit,
    onOpenTickets: () -> Unit,
    vm: EventListViewModel = viewModel(factory = EventListViewModel.Factory),
) {
    val now = rememberNow()
    val state by vm.events.collectAsState()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(searchOpen) { if (searchOpen) focus.requestFocus() }
    fun closeSearch() { searchOpen = false; query = "" }
    BackHandler(enabled = searchOpen) { closeSearch() }
    Box(Modifier.fillMaxSize().background(Night)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().systemBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("TICKETBOOKER", style = MaterialTheme.typography.labelSmall, color = Gold, modifier = Modifier.weight(1f))
                        SearchButton(active = searchOpen, onClick = { if (searchOpen) closeSearch() else searchOpen = true })
                        Spacer(Modifier.width(10.dp))
                        OutlinedButton(onClick = onOpenTickets) { Text("🎟  My tickets") }
                    }
                    Text("Upcoming events", style = MaterialTheme.typography.headlineLarge)
                    Text(
                        "Pick an event, then choose your seat in 3D.",
                        style = MaterialTheme.typography.bodyMedium, color = TextMid,
                    )
                    if (AppGraph.usesServer) ServerLine()
                    if (searchOpen) {
                        Spacer(Modifier.height(14.dp))
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search events, teams or venues") },
                            singleLine = true,
                            trailingIcon = {
                                TextButton(onClick = ::closeSearch) { Text("✕", color = TextMid) }
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    }
                }
            }
            when (val s = state) {
                Loadable.Loading -> items(3) { SkeletonCard() }
                is Loadable.Failed -> item { ErrorBlock("Couldn't load events", s.message, onRetry = vm::refresh) }
                is Loadable.Ready -> {
                    val shown = s.value.filter { matches(it, query) }
                    if (shown.isEmpty()) {
                        item {
                            Text(
                                "No events match \"${query.trim()}\"",
                                style = MaterialTheme.typography.bodyLarge, color = TextMid,
                                modifier = Modifier.padding(vertical = 24.dp),
                            )
                        }
                    }
                    itemsIndexed(shown, key = { _, e -> e.id }) { i, e -> EventCard(e, i, now) { onEventClick(e) } }
                }
            }
        }
    }
}

/** True if every word of [query] appears in the event's title, teams, subtitle or venue (accents ignored). */
internal fun matches(event: EventDto, query: String): Boolean {
    fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase()
    val words = norm(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val text = norm(listOfNotNull(event.title, event.homeTeam, event.awayTeam, event.subtitle, event.venueName, event.category).joinToString(" "))
    return words.all { it in text }
}

/** Round magnifier button; highlighted while search is open. */
@Composable
private fun SearchButton(active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .background(if (active) Gold else Color.Transparent)
            .border(1.dp, if (active) Gold else Color.White.copy(alpha = 0.3f), CircleShape)
            .clickable(onClickLabel = if (active) "Close search" else "Search events", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (active) Night else Color.White
        Canvas(Modifier.size(18.dp)) {
            val r = size.minDimension * 0.34f
            val c = Offset(r + 1.dp.toPx(), r + 1.dp.toPx())
            val stroke = 2.dp.toPx()
            drawCircle(ink, radius = r, center = c, style = Stroke(width = stroke))
            val d = r * 0.7071f
            drawLine(ink, Offset(c.x + d, c.y + d), Offset(size.width - 1.dp.toPx(), size.height - 1.dp.toPx()), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

/** Poster-style card: gradient art, a stylised stadium, teams in big type. */
@Composable
private fun EventCard(event: EventDto, index: Int, now: Long, onClick: () -> Unit) {
    val palette = posterPalette(event, index)
    Box(
        Modifier
            .fillMaxWidth()
            .height(212.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(palette))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp))
            .clickable(onClick = onClick),
    ) {
        StadiumArt(Modifier.align(Alignment.CenterEnd).size(190.dp).padding(end = 4.dp), cricket = event.category.equals("Cricket", ignoreCase = true))
        // Darken the bottom so the details stay readable over the art.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))))
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Chip(event.category.uppercase())
            Spacer(Modifier.height(10.dp))
            val home = event.homeTeam
            val away = event.awayTeam
            if (home != null && away != null) {
                Text(home, style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("vs $away", style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(event.title, style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 2)
            }
            Text(event.subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (event.startsAtMillis > 0) {
                        EventTime.countdown(event.startsAtMillis, now)?.let {
                            Text(it.uppercase(), style = MaterialTheme.typography.labelSmall, color = Gold)
                        }
                        Text(EventTime.label(event.startsAtMillis, now), style = MaterialTheme.typography.titleMedium, color = Color.White)
                    } else {
                        Text(event.dateLabel, style = MaterialTheme.typography.titleMedium, color = Color.White)
                    }
                    Text(event.venueName, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Gold).padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("From €${event.fromPrice}", style = MaterialTheme.typography.labelLarge, color = Night)
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 4.dp),
    ) { Text(text, style = MaterialTheme.typography.labelSmall, color = Color.White) }
}

/** Gradient per card, by its place in the list, so neighbouring cards never share one. */
private fun posterPalette(event: EventDto, index: Int): List<Color> {
    val football = listOf(
        listOf(Color(0xFF0B1F4D), Color(0xFF1D4ED8), Color(0xFF7C3AED)),
        listOf(Color(0xFF052E2B), Color(0xFF0F766E), Color(0xFF1D4ED8)),
        listOf(Color(0xFF3B0A1E), Color(0xFFB91C1C), Color(0xFF1E3A8A)),
    )
    val other = listOf(listOf(Color(0xFF3B0764), Color(0xFFDB2777), Color(0xFFF59E0B)))
    val cricket = listOf(
        listOf(Color(0xFF052E16), Color(0xFF15803D), Color(0xFFCA8A04)),
        listOf(Color(0xFF082F49), Color(0xFF0369A1), Color(0xFF15803D)),
    )
    val set = when (event.category.lowercase()) {
        "football" -> football
        "cricket" -> cricket
        else -> other
    }
    return set[index % set.size]
}

/** Stylised stadium seen from above: bowl rings, pitch, centre circle; or an oval with its strip. */
@Composable
private fun StadiumArt(modifier: Modifier, cricket: Boolean) {
    Canvas(modifier.alpha(0.35f)) {
        val c = Offset(size.width / 2, size.height / 2)
        val ring = Stroke(width = 10f)
        if (cricket) {
            val r = size.minDimension / 2f
            for (i in 0..2) drawCircle(Color.White.copy(alpha = 0.5f - i * 0.12f), r - 20f - i * 18f, c, style = ring)
            drawCircle(Color.White, r * 0.52f, c, style = Stroke(3f))
            drawCircle(Color.White.copy(alpha = 0.6f), r * 0.26f, c, style = Stroke(2f))
            drawRect(Color.White, topLeft = Offset(c.x - r * 0.03f, c.y - r * 0.12f), size = Size(r * 0.06f, r * 0.24f))
            return@Canvas
        }
        for (i in 0..2) {
            val inset = i * 18f
            drawRoundRect(
                Color.White.copy(alpha = 0.5f - i * 0.12f),
                topLeft = Offset(inset, inset + 20f),
                size = Size(size.width - 2 * inset, size.height - 40f - 2 * inset),
                cornerRadius = CornerRadius(80f - i * 16f), style = ring,
            )
        }
        val pw = size.width * 0.42f
        val ph = size.height * 0.36f
        drawRect(Color.White, topLeft = Offset(c.x - pw / 2, c.y - ph / 2), size = Size(pw, ph), style = Stroke(3f))
        drawLine(Color.White, Offset(c.x, c.y - ph / 2), Offset(c.x, c.y + ph / 2), strokeWidth = 3f)
        drawCircle(Color.White, ph * 0.22f, c, style = Stroke(3f))
    }
}

/** Which computer the app is connected to; tap to change it. */
@Composable
private fun ServerLine() {
    val state by AppGraph.servers.state.collectAsState()
    val name = (state as? ServerState.Connected)?.server?.name
    Text(
        if (name != null) "Server: $name · Change" else "Not connected · Find server",
        style = MaterialTheme.typography.labelMedium, color = Gold,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { AppGraph.changeServer() }.padding(vertical = 8.dp),
    )
}

@Composable
private fun SkeletonCard() {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
        0.35f, 0.7f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "alpha",
    )
    Box(Modifier.fillMaxWidth().height(212.dp).clip(RoundedCornerShape(28.dp)).background(NightSurfaceHigh.copy(alpha = pulse)))
}

@Composable
fun ErrorBlock(title: String, detail: String, onRetry: () -> Unit, onBack: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("⚠", style = MaterialTheme.typography.displaySmall, color = Gold)
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = TextMid)
        Text(
            "Check that the server is running on the computer (./scripts/start-server.sh) and that this phone is on the same Wi-Fi.",
            style = MaterialTheme.typography.bodySmall, color = TextMid,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onBack != null) OutlinedButton(onClick = onBack) { Text("Back") }
            Button(onClick = onRetry) { Text("Try again") }
        }
        if (AppGraph.usesServer) TextButton(onClick = AppGraph::changeServer) { Text("Find server") }
    }
}

/** Fetches the event and venue from the server, then shows the 3D venue. */
@Composable
fun EventScreen(eventId: String, onBack: () -> Unit, onOpenTickets: () -> Unit) {
    val loader: EventLoaderViewModel = viewModel(key = "loader-$eventId", factory = EventLoaderViewModel.factory(eventId))
    val state by loader.event.collectAsState()
    when (val s = state) {
        Loadable.Loading -> Box(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Loading stadium…", style = MaterialTheme.typography.titleMedium, color = TextMid)
            }
        }
        is Loadable.Failed -> Box(Modifier.fillMaxSize().background(Night).systemBarsPadding().padding(24.dp), contentAlignment = Alignment.Center) {
            ErrorBlock("Couldn't load this event", s.message, onRetry = loader::retry, onBack = onBack)
        }
        is Loadable.Ready<LoadedEvent> -> VenueScreen(s.value.event, s.value.venueModel, onBack, onOpenTickets)
    }
}

