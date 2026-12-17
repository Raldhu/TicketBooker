package com.ticket.booker3d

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
                // A tiny back stack of routes ("list", "tickets", "event:<id>"), saved across rotation.
                var stack by rememberSaveable { mutableStateOf("list") }
                fun push(route: String) { stack = "$stack\n$route" }
                fun pop() { stack = stack.substringBeforeLast("\n", "list") }
                val route = stack.substringAfterLast("\n")
                when {
                    route == "tickets" -> MyTicketsScreen(onBack = ::pop, onBrowse = { stack = "list" }, onOpenScanner = { push("scanner") })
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
