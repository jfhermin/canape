package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.LiveChannel

private const val HOUR_DP = 260f
private const val CHANNEL_DP = 170f
private const val ROW_DP = 56f

/**
 * Guide TV en grille, comme sur Tivimate : une ligne par chaîne, le temps à l'horizontale.
 * OK sur l'émission en cours : regarder. Sur une émission passée : replay si la chaîne le permet.
 * Appui long : ajouter la chaîne aux favoris.
 */
@Composable
fun RowScope.GuideSection(vm: AppViewModel) {
    val channels by vm.channels.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val status by vm.guideStatus.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val reminderKeys = remember(prefs.reminders) { prefs.reminders.map { "${it.channelId}@${it.start}" }.toSet() }
    val now = remember { System.currentTimeMillis() / 1000 }
    val hasReplay = remember(channels) { channels.any { it.hasCatchup } }
    // Origine de la grille : 6 h en arrière si le replay existe, sinon 1 h.
    val origin = remember(hasReplay) { (now - (if (hasReplay) 6 else 1) * 3600L) / 1800 * 1800 }
    val horizon = origin + 30 * 3600L
    var scrollDp by remember { mutableFloatStateOf(((now - origin) / 3600f * HOUR_DP - 60f).coerceAtLeast(0f)) }
    var focused by remember { mutableStateOf<Pair<LiveChannel, EpgEntry>?>(null) }
    val firstFocus = remember { FocusRequester() }

    fun xOf(sec: Long) = (sec - origin) / 3600f * HOUR_DP

    Column(Modifier.weight(1f).fillMaxHeight()) {
        // Détail de l'émission survolée
        Column(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(16.dp)).background(Panel)
            .padding(horizontal = 20.dp, vertical = 12.dp)) {
            val f = focused
            if (f == null) {
                Text(status ?: "Choisissez une émission", style = MaterialTheme.typography.titleMedium)
                Text("OK sur une émission à venir : rappel. Catégorie et favoris : onglet TV.", color = Muted)
            } else {
                val (ch, e) = f
                Text(e.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val state = when {
                    e.end <= now && vm.canReplay(ch, e) -> "OK : revoir en replay"
                    e.end <= now -> "Terminé"
                    e.start <= now -> "En cours · OK : regarder"
                    "${ch.id}@${e.start}" in reminderKeys -> "🔔 Rappel posé · OK : retirer"
                    else -> "À venir · OK : me le rappeler"
                }
                Text("${ch.name} · ${dayLabel(e.start)} ${hhmm(e.start)}–${hhmm(e.end)} · $state", color = Accent,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
                if (e.description.isNotBlank()) {
                    Text(e.description, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        if (channels.isEmpty()) {
            CenteredMessage("Aucune chaîne dans cette catégorie")
        } else if (full.isEmpty()) {
            CenteredMessage(status ?: "Préparation du guide…", "Le guide complet se charge en arrière-plan.")
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewport = maxWidth.value - CHANNEL_DP
            Column {
                TimeRuler(origin, horizon, scrollDp, now)
                LazyColumn {
                    items(channels, key = { it.id }) { ch ->
                        val progs = remember(full, ch.id) {
                            vm.programsFor(ch).filter { it.end > origin && it.start < horizon }
                        }
                        Row(Modifier.height(ROW_DP.dp).fillMaxWidth().padding(vertical = 2.dp)) {
                            ChannelCell(ch, ch.id in favorites)
                            Box(Modifier.fillMaxHeight().weight(1f).clipToBounds()) {
                                if (progs.isEmpty()) {
                                    Text("Pas de programme", color = Muted, style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp))
                                }
                                progs.forEach { e ->
                                    val x = xOf(maxOf(e.start, origin))
                                    val w = (xOf(e.end) - x).coerceAtLeast(6f)
                                    val isFirst = ch == channels.first() && now in e.start until e.end
                                    ProgramCell(
                                        e, now, "${ch.id}@${e.start}" in reminderKeys,
                                        modifier = Modifier
                                            .offset(x = (x - scrollDp).dp)
                                            .width((w - 3f).dp)
                                            .fillMaxHeight()
                                            .then(if (isFirst) Modifier.focusRequester(firstFocus) else Modifier)
                                            .onFocusChanged {
                                                if (!it.isFocused) return@onFocusChanged
                                                focused = ch to e
                                                // Fait défiler la grille pour garder l'émission visible.
                                                val visibleW = minOf(w, viewport * 0.7f)
                                                if (x < scrollDp) scrollDp = (x - 20f).coerceAtLeast(0f)
                                                else if (x + visibleW > scrollDp + viewport) scrollDp = x + visibleW - viewport + 20f
                                            },
                                        onClick = {
                                            when {
                                                e.start <= now && now < e.end -> vm.watchChannel(ch)
                                                e.end <= now && vm.canReplay(ch, e) -> vm.playReplay(ch, e)
                                                e.end <= now -> vm.watchChannel(ch)
                                                else -> vm.toggleReminder(ch, e)
                                            }
                                        },
                                        onLongClick = { vm.toggleFavorite(ch) },
                                    )
                                }
                                // Trait « maintenant »
                                val nx = xOf(now) - scrollDp
                                if (nx in 0f..viewport) {
                                    Box(Modifier.offset(x = nx.dp).width(2.dp).fillMaxHeight().background(Accent))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(full.isNotEmpty(), channels) {
        if (full.isNotEmpty()) { withFrameNanos { }; runCatching { firstFocus.requestFocus() } }
    }
}

@Composable
private fun TimeRuler(origin: Long, horizon: Long, scrollDp: Float, now: Long) {
    Row(Modifier.fillMaxWidth().height(28.dp)) {
        Box(Modifier.width(CHANNEL_DP.dp).fillMaxHeight()) {
            Text(dayLabel(now), color = Muted, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp))
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            var t = origin
            while (t < horizon) {
                val x = (t - origin) / 3600f * HOUR_DP - scrollDp
                Text(hhmm(t), color = Muted, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.offset(x = (x + 4f).dp).align(Alignment.CenterStart))
                t += 1800
            }
        }
    }
}

@Composable
private fun ChannelCell(ch: LiveChannel, favorite: Boolean) {
    Row(
        Modifier.width(CHANNEL_DP.dp).fillMaxHeight().padding(end = 4.dp).clip(RoundedCornerShape(8.dp)).background(Panel),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(ch.logo, ch.name, 52.dp, 34.dp, Modifier.padding(start = 6.dp))
        Column(Modifier.padding(horizontal = 8.dp)) {
            Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium)
            val sub = listOfNotNull(if (ch.number > 0) "${ch.number}" else null, if (favorite) "★" else null,
                if (ch.hasCatchup) "Replay" else null).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ProgramCell(e: EpgEntry, now: Long, reminder: Boolean, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val past = e.end <= now
    val live = e.start <= now && now < e.end
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = when { live -> PanelHigh; past -> Color(0xFF14161D); else -> Panel },
            contentColor = if (past) Muted else TextMain,
            focusedContainerColor = Accent,
            focusedContentColor = OnAccent,
        ),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            Text(if (reminder) "🔔 ${hhmm(e.start)}" else hhmm(e.start), maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun dayLabel(sec: Long): String {
    val day = java.util.Calendar.getInstance().apply { timeInMillis = sec * 1000 }
    val today = java.util.Calendar.getInstance()
    val diff = (day.get(java.util.Calendar.DAY_OF_YEAR) - today.get(java.util.Calendar.DAY_OF_YEAR))
    return when (diff) {
        0 -> "Aujourd'hui"; -1 -> "Hier"; 1 -> "Demain"
        else -> java.text.SimpleDateFormat("EEE d", java.util.Locale.FRANCE).format(java.util.Date(sec * 1000))
    }
}
