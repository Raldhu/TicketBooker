package com.ticket.booker3d.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ticket.booker3d.AppGraph
import com.ticket.booker3d.data.ServerFinder
import com.ticket.booker3d.data.ServerState
import com.ticket.booker3d.ui.theme.Coral
import com.ticket.booker3d.ui.theme.Gold
import com.ticket.booker3d.ui.theme.Night
import com.ticket.booker3d.ui.theme.TextMid
import kotlinx.coroutines.launch

/** Shown until the app has a server: searching, then the servers found and a field to type an address. */
@Composable
fun ServerScreen(finder: ServerFinder, state: ServerState) {
    Column(
        Modifier.fillMaxSize().background(Night).systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        Text("TICKETBOOKER", style = MaterialTheme.typography.labelSmall, color = Gold)
        if (state is ServerState.Choose) ChooseServer(finder, state) else {
            val waking = state == ServerState.WakingUp
            Text(if (waking) "Connecting to the online server…" else "Looking for the server…", style = MaterialTheme.typography.headlineSmall)
            if (waking) Text("It sleeps when nobody uses it, so this can take a minute.", style = MaterialTheme.typography.bodyMedium, color = TextMid)
            CircularProgressIndicator()
        }
    }
}

@Composable
private fun ChooseServer(finder: ServerFinder, state: ServerState.Choose) {
    val current = state.current
    BackHandler(enabled = current != null) { current?.let(finder::use) }

    val onWifi = state.servers.any { it.id != "online" }
    if (!onWifi) {
        Text("No server on this Wi-Fi", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Use the online server, or start one on a computer with ./scripts/start-server.sh and connect this phone to the same Wi-Fi.",
            style = MaterialTheme.typography.bodyMedium, color = TextMid,
        )
    } else {
        Text("Choose a server", style = MaterialTheme.typography.headlineSmall)
    }
    for (server in state.servers) {
        OutlinedButton(onClick = { AppGraph.chooseServer(server) }, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(if (server.url == current?.url) "${server.name} (connected)" else server.name, style = MaterialTheme.typography.titleMedium)
                Text(server.url.substringAfter("://").removeSuffix(":443"), style = MaterialTheme.typography.bodySmall, color = TextMid)
            }
        }
    }
    Button(onClick = AppGraph::changeServer, modifier = Modifier.fillMaxWidth()) { Text("Search again") }

    TypedAddress(finder)
    TextButton(onClick = { if (current != null) finder.use(current) else finder.goOffline() }) {
        Text(if (current != null) "Cancel" else "Continue without a server (saved tickets only)")
    }
}

/** For networks that don't pass on the search, such as some offices and guest Wi-Fi. */
@Composable
private fun TypedAddress(finder: ServerFinder) {
    var address by rememberSaveable { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun connect() {
        if (checking || address.isBlank()) return
        checking = true
        failed = false
        scope.launch { failed = !finder.connectTo(address); checking = false }
    }
    Text("Or type the address the computer shows", style = MaterialTheme.typography.bodyMedium, color = TextMid)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = address, onValueChange = { address = it; failed = false },
            placeholder = { Text("192.168.0.113") }, singleLine = true, isError = failed,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { connect() }),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = ::connect, enabled = !checking) { Text(if (checking) "…" else "Connect") }
    }
    if (failed) Text("No TicketBooker server answered at that address.", style = MaterialTheme.typography.bodySmall, color = Coral)
}
