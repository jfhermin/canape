package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Palette « soirée canapé » : anthracite profond + orange chaleureux.
val Accent = Color(0xFFFF7A3D)
val AccentSoft = Color(0x33FF7A3D)
val OnAccent = Color(0xFF1A0E06)
val Night = Color(0xFF0D0E13)
val NightTop = Color(0xFF1B1D26)
val Panel = Color(0xFF181A22)
val PanelHigh = Color(0xFF252834)
val TextMain = Color(0xFFF4F4F6)
val Muted = Color(0xFF9A9DAA)
val Danger = Color(0xFFFF6B6B)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = OnAccent,
            background = Night,
            onBackground = TextMain,
            surface = Panel,
            onSurface = TextMain,
            surfaceVariant = PanelHigh,
            onSurfaceVariant = Muted,
        ),
    ) {
        // Sans cela, le texte TV serait noir par défaut hors d'un Surface.
        CompositionLocalProvider(LocalContentColor provides TextMain) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(NightTop, Night)))) {
                content()
            }
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm", Locale.FRANCE)
private val dateFormat = SimpleDateFormat("d MMM yyyy", Locale.FRANCE)
fun hhmm(sec: Long): String = timeFormat.format(Date(sec * 1000))
fun dayDate(sec: Long): String = dateFormat.format(Date(sec * 1000))

/** Heure actuelle, rafraîchie toutes les 15 s. */
@Composable
fun rememberClock(): String {
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(15_000); value = System.currentTimeMillis() }
    }
    return timeFormat.format(Date(now))
}
