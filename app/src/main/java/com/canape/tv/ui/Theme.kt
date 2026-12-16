package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

val Accent = Color(0xFF2F7BFF)
val Background = Color(0xFF0B1220)
val Panel = Color(0xFF111A2B)
val Muted = Color(0xFF93A1B8)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = Background,
            surface = Panel,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(Background)) { content() }
    }
}
