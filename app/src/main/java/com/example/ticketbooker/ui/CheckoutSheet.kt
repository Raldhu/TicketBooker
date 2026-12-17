package com.example.ticketbooker.ui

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ticketbooker.payments.TestCards
import com.example.ticketbooker.ui.theme.Coral
import com.example.ticketbooker.ui.theme.Glass
import com.example.ticketbooker.ui.theme.Gold
import com.example.ticketbooker.ui.theme.Night
import com.example.ticketbooker.ui.theme.TextLow
import com.example.ticketbooker.ui.theme.TextMid

/**
 * Sandbox checkout. Clearly marked as test mode: only the listed test cards work, and the
 * card number is checked and turned into a token on the phone; it's never sent anywhere.
 */
@Composable
fun CheckoutSheet(
    checkout: CheckoutUi,
    basket: BasketUi?,
    onPay: (number: String, expiry: String, cvc: String) -> Unit,
    onVerify: (approve: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Night).systemBarsPadding().imePadding()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("CHECKOUT", style = MaterialTheme.typography.labelSmall, color = Gold)
                        Text("Pay for your seats", style = MaterialTheme.typography.headlineSmall)
                    }
                    TestModeBadge()
                }
                Summary(checkout, basket)
                when (checkout.step) {
                    CheckoutUi.Step.STARTING -> Working("Preparing checkout…")
                    CheckoutUi.Step.PROCESSING -> Working("Processing payment…")
                    CheckoutUi.Step.VERIFY -> VerifyStep(checkout.cardLabel, onVerify)
                    CheckoutUi.Step.ENTER_CARD -> CardForm(checkout, onPay)
                }
                if (checkout.step != CheckoutUi.Step.PROCESSING) {
                    TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Back to seats (your hold keeps running)")
                    }
                }
            }
        }
    }
}

@Composable
private fun TestModeBadge() {
    Text(
        "TEST MODE",
        style = MaterialTheme.typography.labelMedium, color = Night,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Gold).padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

@Composable
private fun Summary(checkout: CheckoutUi, basket: BasketUi?) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Glass).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        basket?.seats?.forEach { seat ->
            Row {
                Text("${seat.standName} · ${seat.label}", style = MaterialTheme.typography.bodyMedium, color = TextMid, modifier = Modifier.weight(1f))
                Text("€${seat.price}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Total", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(checkout.amount?.let { "€$it" } ?: "…", style = MaterialTheme.typography.headlineSmall, color = Gold)
        }
        basket?.let { Text("Seats held for ${formatCountdown(it.remainingSeconds)}", style = MaterialTheme.typography.bodySmall, color = TextLow) }
    }
}

@Composable
private fun Working(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun CardForm(checkout: CheckoutUi, onPay: (String, String, String) -> Unit) {
    // Raw digits only; spaces and the slash are display formatting.
    var number by rememberSaveable { mutableStateOf("") }
    var expiry by rememberSaveable { mutableStateOf("") }
    var cvc by rememberSaveable { mutableStateOf("") }
    val brand = TestCards.brand(number)
    fun err(field: TestCards.Field) = checkout.fieldMessage?.takeIf { checkout.fieldError == field }

    checkout.error?.let {
        Text(
            it, style = MaterialTheme.typography.bodyMedium, color = Color.White,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Coral.copy(alpha = 0.85f)).padding(12.dp),
        )
    }
    OutlinedTextField(
        value = number,
        onValueChange = { number = TestCards.digits(it).take(19) },
        label = { Text("Card number") },
        trailingIcon = { if (number.isNotEmpty()) Text(brand, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 12.dp)) },
        visualTransformation = CardNumberFormat,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
        isError = err(TestCards.Field.NUMBER) != null,
        supportingText = err(TestCards.Field.NUMBER)?.let { { Text(it) } },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = expiry,
            onValueChange = { expiry = TestCards.digits(it).take(4) },
            label = { Text("Expiry (MM/YY)") },
            visualTransformation = ExpiryFormat,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            isError = err(TestCards.Field.EXPIRY) != null,
            supportingText = err(TestCards.Field.EXPIRY)?.let { { Text(it) } },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = cvc,
            onValueChange = { cvc = TestCards.digits(it).take(4) },
            label = { Text("CVC") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            isError = err(TestCards.Field.CVC) != null,
            supportingText = err(TestCards.Field.CVC)?.let { { Text(it) } },
            singleLine = true,
            modifier = Modifier.weight(0.7f),
        )
    }
    Button(
        onClick = { onPay(number, expiry, cvc) },
        enabled = checkout.paymentId != null,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Night),
    ) { Text("Pay ${checkout.amount?.let { "€$it" } ?: ""}", style = MaterialTheme.typography.titleMedium) }

    // The sandbox's cards: tap one to fill the form.
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("Test cards · any future expiry, any CVC", style = MaterialTheme.typography.labelMedium, color = TextMid)
        TestCards.all.forEach { card ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .clickable { number = card.number; expiry = "1230"; cvc = "123" }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(card.number.chunked(4).joinToString(" "), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(card.description, style = MaterialTheme.typography.bodySmall, color = TextMid)
            }
        }
        Text("Nothing is ever charged. Real card numbers are refused.", style = MaterialTheme.typography.bodySmall, color = TextLow)
    }
}

/** Stands in for the card issuer's check (3-D Secure). In test mode the user picks the outcome. */
@Composable
private fun VerifyStep(cardLabel: String?, onVerify: (Boolean) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Glass).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Verify this payment", style = MaterialTheme.typography.titleLarge)
        Text(
            "${cardLabel ?: "Your card"} needs an extra check. A real card issuer would ask you to confirm in its app " +
                "or with a code. In test mode, choose what happens:",
            style = MaterialTheme.typography.bodyMedium, color = TextMid,
        )
        Button(onClick = { onVerify(true) }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Approve payment") }
        OutlinedButton(onClick = { onVerify(false) }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Fail verification") }
    }
}

/** "4242424242424242" shown as "4242 4242 4242 4242". */
private object CardNumberFormat : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val out = text.text.chunked(4).joinToString(" ")
        return TransformedText(
            AnnotatedString(out),
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = (offset + (offset - 1).coerceAtLeast(0) / 4).coerceAtMost(out.length)
                override fun transformedToOriginal(offset: Int) = (offset - offset / 5).coerceIn(0, text.length)
            },
        )
    }
}

/** "1230" shown as "12/30". */
private object ExpiryFormat : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val t = text.text
        val out = if (t.length > 2) t.take(2) + "/" + t.drop(2) else t
        return TransformedText(
            AnnotatedString(out),
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = if (offset <= 2 || t.length <= 2) offset else offset + 1
                override fun transformedToOriginal(offset: Int) = (if (offset <= 2) offset else offset - 1).coerceIn(0, t.length)
            },
        )
    }
}
