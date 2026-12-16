package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** Bouton TV générique de Canapé (orange au focus). */
@Composable
fun TvButton(
    text: String, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AccentSoft else PanelHigh,
            contentColor = if (selected) Accent else TextMain,
            focusedContainerColor = Accent,
            focusedContentColor = OnAccent,
        ),
    ) {
        Text(text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
    }
}

/** Fenêtre de choix (actions d'une catégorie, options du lecteur…). */
@Composable
fun ActionDialog(title: String, actions: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit, subtitle: String? = null) {
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(380.dp).clip(RoundedCornerShape(20.dp)).background(Panel).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, color = Muted) }
            Spacer(Modifier.height(6.dp))
            actions.forEachIndexed { i, (label, action) ->
                TvButton(label, Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier)) {
                    onDismiss(); action()
                }
            }
            TvButton("Annuler", Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/**
 * Pavé numérique pour le code parental (4 chiffres). Les touches chiffres de la télécommande marchent aussi.
 * [onSubmit] renvoie false si le code est refusé.
 */
@Composable
fun PinDialog(title: String, onSubmit: (String) -> Boolean, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    fun type(d: Char) {
        if (pin.length >= 4) return
        pin += d
        error = null
        if (pin.length == 4) {
            if (!onSubmit(pin)) { error = "Code incorrect"; pin = "" }
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(340.dp).clip(RoundedCornerShape(20.dp)).background(Panel).padding(24.dp)
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val digit = DIGIT_KEYS[e.key]
                    if (digit != null) { type(digit); true } else false
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("🔒 $title", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) { i ->
                    Box(Modifier.size(18.dp).clip(CircleShape).background(if (i < pin.length) Accent else PanelHigh))
                }
            }
            Text(error ?: " ", color = Danger, modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(8.dp))
            val rows = listOf("123", "456", "789", "⌫0✕")
            rows.forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                    row.forEachIndexed { c, ch ->
                        val m = Modifier.width(72.dp).then(if (r == 0 && c == 0) Modifier.focusRequester(first) else Modifier)
                        Surface(
                            onClick = {
                                when (ch) {
                                    '⌫' -> pin = pin.dropLast(1)
                                    '✕' -> onDismiss()
                                    else -> type(ch)
                                }
                            },
                            modifier = m,
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = PanelHigh, contentColor = TextMain,
                                focusedContainerColor = Accent, focusedContentColor = OnAccent,
                            ),
                        ) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                Text("$ch", style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

private val DIGIT_KEYS = mapOf(
    Key.Zero to '0', Key.One to '1', Key.Two to '2', Key.Three to '3', Key.Four to '4',
    Key.Five to '5', Key.Six to '6', Key.Seven to '7', Key.Eight to '8', Key.Nine to '9',
    Key.NumPad0 to '0', Key.NumPad1 to '1', Key.NumPad2 to '2', Key.NumPad3 to '3', Key.NumPad4 to '4',
    Key.NumPad5 to '5', Key.NumPad6 to '6', Key.NumPad7 to '7', Key.NumPad8 to '8', Key.NumPad9 to '9',
)

/** Message bref en bas de l'écran, qui disparaît seul. */
@Composable
fun ToastHost(message: String?, onDone: () -> Unit) {
    if (message == null) return
    LaunchedEffect(message) { delay(3_500); onDone() }
    Box(Modifier.fillMaxSize().padding(bottom = 40.dp), contentAlignment = Alignment.BottomCenter) {
        Text(
            message,
            color = TextMain,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xEE252834))
                .padding(horizontal = 24.dp, vertical = 12.dp),
        )
    }
}
