package com.example.ticketbooker.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

private val NightScheme = darkColorScheme(
    primary = Electric,
    onPrimary = TextHigh,
    primaryContainer = ElectricDeep,
    onPrimaryContainer = TextHigh,
    secondary = Gold,
    onSecondary = Night,
    tertiary = Coral,
    background = Night,
    onBackground = TextHigh,
    surface = NightSurface,
    onSurface = TextHigh,
    surfaceVariant = NightSurfaceHigh,
    onSurfaceVariant = TextMid,
    surfaceContainer = NightSurface,
    surfaceContainerHigh = NightSurfaceHigh,
    outline = NightOutline,
    outlineVariant = NightOutline,
)

/** Always dark: the app is a stadium at night. Dynamic color is off so the brand stays consistent. */
@Composable
fun TicketBookerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NightScheme, typography = Typography) {
        // Screens draw on plain backgrounds rather than Surfaces, so set the default text color here.
        CompositionLocalProvider(LocalContentColor provides TextHigh, content = content)
    }
}
