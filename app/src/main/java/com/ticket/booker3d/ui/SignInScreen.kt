package com.ticket.booker3d.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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

/**
 * Shown until someone signs in: the sign-in page (email/password or Google), and from it the
 * sign-up page. When sign-in succeeds, Firebase reports the new user and MainActivity moves on.
 */
@Composable
fun SignInScreen() {
    var page by rememberSaveable { mutableStateOf(Page.SignIn) }
    // Shared by the pages so the email isn't typed twice.
    var email by rememberSaveable { mutableStateOf("") }
    // Kept only in memory, to send the confirmation link again from the inbox page.
    var password by remember { mutableStateOf("") }
    BackHandler(enabled = page != Page.SignIn) { page = Page.SignIn }
    val needsConfirmation = { pw: String -> password = pw; page = Page.CheckInbox }

    AuthBackground {
        when (page) {
            Page.SignIn -> SignInPage(email, onEmail = { email = it }, onCreateAccount = { page = Page.SignUp }, onNeedsConfirmation = needsConfirmation)
            Page.SignUp -> SignUpPage(email, onEmail = { email = it }, onHaveAccount = { page = Page.SignIn }, onCreated = needsConfirmation)
            Page.CheckInbox -> CheckInboxPage(email, password, onSignIn = { page = Page.SignIn })
        }
    }
}

private enum class Page { SignIn, SignUp, CheckInbox }

/**
 * After sign-up, or a sign-in before the email was confirmed: the account can't be used until the
 * link in the email is clicked.
 */
@Composable
private fun CheckInboxPage(email: String, password: String, onSignIn: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    Header(
        "Confirm your email",
        "We sent a link to $email. Open it to confirm your address, then sign in. " +
            "Can't find it? Look in your spam folder.",
    )
    PrimaryButton("I've confirmed it: sign in", working = false, enabled = !busy, onClick = onSignIn)
    if (password.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        TextButton(
            enabled = !busy,
            onClick = {
                busy = true; error = null; info = null
                scope.launch {
                    when (val r = AppGraph.account.resendConfirmation(email, password)) {
                        is Account.SignInResult.Failed -> error = r.message
                        else -> info = "Sent again. Only the newest link works."
                    }
                    busy = false
                }
            },
        ) { Text(if (busy) "Sending..." else "Send the link again") }
    }
    Messages(error, info)
}

@Composable
private fun ColumnScope.SignInPage(
    email: String, onEmail: (String) -> Unit, onCreateAccount: () -> Unit, onNeedsConfirmation: (password: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var password by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) } // which button is working
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var info by rememberSaveable { mutableStateOf<String?>(null) }

    fun run(which: String, action: suspend () -> Account.SignInResult, onDone: () -> Unit = {}) {
        focus.clearFocus()
        busy = which; error = null; info = null
        scope.launch {
            when (val r = action()) {
                Account.SignInResult.Done -> onDone()
                Account.SignInResult.Cancelled -> Unit
                is Account.SignInResult.NeedsConfirmation -> onNeedsConfirmation(password)
                is Account.SignInResult.Failed -> error = r.message
            }
            busy = null
        }
    }
    val signIn = {
        if (email.isBlank() || password.isEmpty()) error = "Enter your email and password."
        else run("email", { AppGraph.account.signInWithEmail(email, password) })
    }

    Header("Welcome back", "Sign in to hold seats, pay and keep your tickets on every phone you use.")
    EmailField(email, onEmail, enabled = busy == null)
    Spacer(Modifier.height(12.dp))
    PasswordField(password, { password = it }, "Password", enabled = busy == null, imeAction = ImeAction.Done, onDone = signIn)
    TextButton(
        onClick = {
            if (email.isBlank()) error = "Type your email above, then tap \"Forgot password?\" again."
            else run("reset", { AppGraph.account.sendPasswordReset(email) }) { info = "Password reset link sent to ${email.trim()}. Check your inbox." }
        },
        enabled = busy == null,
        modifier = Modifier.align(Alignment.End),
    ) { Text("Forgot password?") }
    PrimaryButton("Sign in", busy == "email", enabled = busy == null, onClick = signIn)
    Messages(error, info)
    OrDivider()
    OutlinedButton(
        onClick = { run("google", { AppGraph.account.signInWithGoogle(context) }) },
        enabled = busy == null,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        if (busy == "google") CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Continue with Google")
    }
    Spacer(Modifier.height(16.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("New here?", color = TextMid, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onCreateAccount, enabled = busy == null) { Text("Create an account") }
    }
}

@Composable
private fun SignUpPage(email: String, onEmail: (String) -> Unit, onHaveAccount: () -> Unit, onCreated: (password: String) -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var name by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    val submit: () -> Unit = {
        focus.clearFocus()
        error = when {
            name.isBlank() -> "Enter your name."
            !email.trim().matches(Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) -> "Enter a valid email address."
            password.length < 8 -> "Use at least 8 characters for your password."
            password != confirm -> "The two passwords don't match."
            else -> null
        }
        if (error == null) {
            busy = true
            scope.launch {
                when (val r = AppGraph.account.signUp(name, email, password)) {
                    is Account.SignInResult.Failed -> error = r.message
                    else -> onCreated(password) // the account waits for its confirmation link
                }
                busy = false
            }
        }
    }

    Header("Create your account", "We'll email you a link to confirm your address. You can sign in once it's confirmed.")
    OutlinedTextField(
        value = name, onValueChange = { name = it }, singleLine = true, enabled = !busy,
        label = { Text("Your name") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    EmailField(email, onEmail, enabled = !busy)
    Spacer(Modifier.height(12.dp))
    PasswordField(password, { password = it }, "Password (8+ characters)", enabled = !busy, imeAction = ImeAction.Next)
    Spacer(Modifier.height(12.dp))
    PasswordField(confirm, { confirm = it }, "Repeat password", enabled = !busy, imeAction = ImeAction.Done, onDone = submit)
    Spacer(Modifier.height(20.dp))
    PrimaryButton("Create account", busy, enabled = !busy, onClick = submit)
    Messages(error, null)
    Spacer(Modifier.height(16.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Already have an account?", color = TextMid, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onHaveAccount, enabled = !busy) { Text("Sign in") }
    }
}

// ---------- pieces ----------

@Composable
private fun AuthBackground(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1E3A6E), Night)))) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
private fun Header(title: String, subtitle: String) {
    // The app icon's two layers (adaptive launcher icons can't be drawn by Compose directly).
    Box(Modifier.size(84.dp).clip(RoundedCornerShape(22.dp))) {
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
    }
    Spacer(Modifier.height(16.dp))
    Text("TICKETBOOKER", style = MaterialTheme.typography.labelMedium, color = Gold)
    Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = TextMid, textAlign = TextAlign.Center)
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun EmailField(value: String, onChange: (String) -> Unit, enabled: Boolean) = OutlinedTextField(
    value = value, onValueChange = { onChange(it.trim()) }, singleLine = true, enabled = enabled,
    label = { Text("Email") },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
    modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun PasswordField(
    value: String, onChange: (String) -> Unit, label: String, enabled: Boolean,
    imeAction: ImeAction, onDone: () -> Unit = {},
) {
    var shown by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, enabled = enabled,
        label = { Text(label) },
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = { TextButton(onClick = { shown = !shown }) { Text(if (shown) "Hide" else "Show") } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PrimaryButton(text: String, working: Boolean, enabled: Boolean, onClick: () -> Unit) =
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White) else Text(text)
    }

@Composable
private fun Messages(error: String?, info: String?) {
    error?.let {
        Spacer(Modifier.height(12.dp))
        Text(it, style = MaterialTheme.typography.bodyMedium, color = Coral, textAlign = TextAlign.Center)
    }
    info?.let {
        Spacer(Modifier.height(12.dp))
        Text(it, style = MaterialTheme.typography.bodyMedium, color = Gold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun OrDivider() = Row(Modifier.padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
    HorizontalDivider(Modifier.weight(1f))
    Text("  or  ", color = TextMid, style = MaterialTheme.typography.bodySmall)
    HorizontalDivider(Modifier.weight(1f))
}
