package com.ticket.booker3d

import com.ticket.booker3d.ui.SignInScreen
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.ticket.booker3d.ui.EventListScreen
import com.ticket.booker3d.ui.EventScreen
import com.ticket.booker3d.ui.MyTicketsScreen
import com.ticket.booker3d.ui.ScannerScreen
import com.ticket.booker3d.ui.theme.TicketBookerTheme

class MainActivity : ComponentActivity() {

    /** Once per phone: moves tickets bought under this install's old random ID into the account. */
    private suspend fun claimDeviceTickets() {
        val marker = java.io.File(filesDir, "device-tickets-claimed")
        if (marker.exists()) return
        runCatching { AppGraph.remoteApi.claimDevice(AppGraph.deviceId) }
            .onSuccess { marker.writeText(it.toString()) } // retried next start if the server was unreachable
    }

    /**
     * Signs out and starts the app afresh, so no screen, cached ticket list or live seat feed keeps
     * the previous person's data.
     */
    fun signOut() {
        lifecycleScope.launch {
            AppGraph.account.signOut(this@MainActivity)
            java.io.File(filesDir, "tickets.json").delete()
            val restart = packageManager.getLaunchIntentForPackage(packageName)!!
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
            startActivity(restart)
            Runtime.getRuntime().exit(0)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(this)
        // Light status-bar icons: the whole app is dark.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            TicketBookerTheme {
                // Sign-in gate: with login set up, nothing else is shown until someone signs in.
                val user by AppGraph.account.user.collectAsState()
                if (AppGraph.signInRequired && user == null) {
                    SignInScreen()
                    return@TicketBookerTheme
                }
                // First sign-in on this phone: bring along tickets bought before login existed.
                LaunchedEffect(user?.uid) { if (user != null && AppGraph.signInRequired) claimDeviceTickets() }

                // A tiny back stack of routes ("list", "tickets", "event:<id>"), saved across rotation.
                var stack by rememberSaveable { mutableStateOf("list") }
                fun push(route: String) { stack = "$stack\n$route" }
                fun pop() { stack = stack.substringBeforeLast("\n", "list") }
                val route = stack.substringAfterLast("\n")
                when {
                    route == "tickets" -> MyTicketsScreen(
                        onBack = ::pop, onBrowse = { stack = "list" }, onOpenScanner = { push("scanner") }, onSignOut = ::signOut,
                    )
                    route == "scanner" -> ScannerScreen(onBack = ::pop)
                    route.startsWith("event:") -> EventScreen(
                        route.removePrefix("event:"), onBack = ::pop, onOpenTickets = { push("tickets") },
                    )
                    else -> EventListScreen(onEventClick = { push("event:${it.id}") }, onOpenTickets = { push("tickets") })
                }
            }
        }
    }
}
