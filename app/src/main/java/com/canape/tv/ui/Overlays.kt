package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** Une ligne d'un panneau d'options. */
class SheetAction(
    val label: String, val icon: ImageVector? = null, val detail: String? = null,
    val checked: Boolean = false, val onClick: () -> Unit,
)

/**
 * Panneau d'options à droite de l'écran : l'image ou la liste reste visible derrière.
 * Le focus se pose sur le choix en cours s'il y en a un, sinon sur le premier.
 */
@Composable
fun ActionSheet(title: String, actions: List<SheetAction>, onDismiss: () -> Unit, subtitle: String? = null) {
    val first = remember { FocusRequester() }
    val start = remember { actions.indexOfFirst { it.checked }.coerceAtLeast(0) }
    val state = rememberLazyListState((start - 3).coerceAtLeast(0))
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0.4f) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            Column(
                Modifier.width(372.dp).fillMaxHeight().background(OverVideo)
                    .padding(start = 20.dp, end = EdgeH - 12.dp, top = EdgeV + 8.dp, bottom = 20.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp))
                subtitle?.let {
                    Text(it, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                }
                Spacer(Modifier.height(14.dp))
                LazyColumn(Modifier.weight(1f), state = state, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(actions) { i, a ->
                        CanapeListItem(
                            selected = false,
                            onClick = { onDismiss(); a.onClick() },
                            modifier = if (i == start) Modifier.focusRequester(first) else Modifier,
                            headline = { Text(a.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supporting = a.detail?.let { { SubText(it) } },
                            leading = a.icon?.let { { Icon(it, null, Modifier.size(22.dp)) } },
                            trailing = if (a.checked) ({ Icon(Icons.Check, "Choisi", Modifier.size(20.dp)) }) else null,
                            minHeight = 44.dp,
                        )
                    }
                }
                Hints { KeyHint("Retour", "fermer") }
            }
        }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    }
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
            if (!onSubmit(pin)) { error = "Code incorrect, réessayez"; pin = "" }
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(300.dp).clip(RoundedCornerShape(20.dp)).background(Panel).padding(24.dp)
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val digit = DIGIT_KEYS[e.key]
                    if (digit != null) { type(digit); true } else false
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) { i ->
                    Box(Modifier.size(16.dp).clip(CircleShape).background(if (i < pin.length) Accent else PanelHigh))
                }
            }
            Text(error ?: " ", color = Danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 10.dp))
            listOf("123", "456", "789", "<0x").forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    row.forEachIndexed { c, ch ->
                        FocusSurface(
                            onClick = {
                                when (ch) {
                                    '<' -> pin = pin.dropLast(1)
                                    'x' -> onDismiss()
                                    else -> type(ch)
                                }
                            },
                            container = PanelHigh, radius = 12.dp,
                            modifier = Modifier.size(76.dp, 46.dp).then(if (r == 0 && c == 0) Modifier.focusRequester(first) else Modifier),
                        ) {
                            val m = Modifier.align(Alignment.Center)
                            when (ch) {
                                '<' -> Icon(Icons.Backspace, "Effacer", m.size(22.dp))
                                'x' -> Icon(Icons.Close, "Annuler", m.size(22.dp))
                                else -> Text("$ch", style = MaterialTheme.typography.titleLarge, modifier = m)
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    }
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
    Box(Modifier.fillMaxSize().padding(bottom = 40.dp), contentAlignment = Alignment.BottomCenter) { Pill(message) }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier) {
    Text(text, color = TextMain, style = MaterialTheme.typography.titleSmall,
        modifier = modifier.clip(RoundedCornerShape(50)).background(Color(0xF0202832)).padding(horizontal = 22.dp, vertical = 11.dp))
}
