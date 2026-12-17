package com.ticket.booker3d.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ticket.booker3d.AppGraph
import com.ticket.booker3d.R
import com.ticket.booker3d.data.Account
import com.ticket.booker3d.ui.theme.Coral
import com.ticket.booker3d.ui.theme.Gold
import com.ticket.booker3d.ui.theme.Night
import com.ticket.booker3d.ui.theme.TextMid
import kotlinx.coroutines.launch

/** Shown until the user signs in. Google is the only way in for now. */
@Composable
fun SignInScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1E3A6E), Night))),
    ) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The app icon's two layers (adaptive launcher icons can't be drawn by Compose directly).
            Box(Modifier.size(112.dp).clip(RoundedCornerShape(30.dp))) {
                Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(24.dp))
            Text("TICKETBOOKER", style = MaterialTheme.typography.labelMedium, color = Gold)
            Text("Your seat, in 3D", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(
                "Sign in to hold seats, pay and keep your tickets on every phone you use.",
                style = MaterialTheme.typography.bodyLarge, color = TextMid, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(36.dp))
            Button(
                enabled = !busy,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        when (val r = AppGraph.account.signInWithGoogle(context)) {
                            Account.SignInResult.Done, Account.SignInResult.Cancelled -> Unit
                            is Account.SignInResult.Failed -> error = r.message
                        }
                        busy = false
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
                else Text("Continue with Google")
            }
            error?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = Coral, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(28.dp))
            Text(
                "We only use your name and email. Payments are in test mode: no real money.",
                style = MaterialTheme.typography.bodySmall, color = TextMid, textAlign = TextAlign.Center,
            )
        }
    }
}
