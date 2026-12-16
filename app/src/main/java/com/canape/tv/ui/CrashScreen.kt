package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** Affiche l'erreur du dernier plantage pour pouvoir la photographier et la transmettre. */
@Composable
fun CrashScreen(report: String, onContinue: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Canapé s'est fermé la dernière fois", style = MaterialTheme.typography.headlineSmall)
        Text("Prenez cet écran en photo et envoyez-le pour corriger le problème.", color = Muted)
        Button(onClick = onContinue, modifier = Modifier.focusRequester(focus)) { Text("Continuer") }
        Text(
            report.lineSequence().take(18).joinToString("\n"),
            fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextMain,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Panel).padding(16.dp),
        )
    }
}
