package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.FAVORITES
import com.canape.tv.FOR_YOU
import com.canape.tv.data.Category
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.LiveChannel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val HOUR_DP = 260f
private const val CHANNEL_DP = 184f
private const val ROW_DP = 52f

/**
 * Guide TV en grille : une ligne par chaîne, le temps à l'horizontale.
 * OK sur l'émission en cours : regarder. Sur une émission passée : replay si la chaîne le permet.
 * Sur une émission à venir : rappel. Appui long : ajouter la chaîne aux favoris.
 */
@Composable
fun GuideSection(vm: AppViewModel, modifier: Modifier) {
    val channels by vm.channels.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val status by vm.guideStatus.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val cats by vm.liveCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedLiveCategory.collectAsStateWithLifecycle()
    val lastId by vm.lastChannelId.collectAsStateWithLifecycle()
    val hasForYou by vm.hasForYou.collectAsStateWithLifecycle()
    val reminderKeys = remember(prefs.reminders) { prefs.reminders.map { "${it.channelId}@${it.start}" }.toSet() }
    val now = rememberNow()
    val hasReplay = remember(channels) { channels.any { it.hasCatchup } }
    // Origine de la grille : 6 h en arrière si le replay existe, sinon 1 h.
    val origin = remember(hasReplay) { (now - (if (hasReplay) 6 else 1) * 3600L) / 1800 * 1800 }
    val horizon = origin + 30 * 3600L
    fun xOf(sec: Long) = (sec - origin) / 3600f * HOUR_DP
    val nowScroll = (xOf(now) - 60f).coerceAtLeast(0f)
    var scrollDp by remember(origin) { mutableFloatStateOf(nowScroll) }
    var focused by remember { mutableStateOf<Pair<LiveChannel, EpgEntry>?>(null) }
    var pickCategory by remember { mutableStateOf(false) }
    val catButton = remember { FocusRequester() }
    val firstFocus = remember { FocusRequester() }
    // On arrive sur la dernière chaîne regardée ; à défaut de programme en cours, sur la suivante qui en a un.
    val startRow = remember(channels, full.isNotEmpty()) {
        val last = channels.indexOfFirst { it.id == lastId }.coerceAtLeast(0)
        (last until minOf(channels.size, last + 40)).firstOrNull { i ->
            vm.programsFor(channels[i]).any { now in it.start until it.end }
        } ?: last
    }
    val state = remember(channels) { LazyListState((startRow - 1).coerceAtLeast(0)) }
    val scope = rememberCoroutineScope()
    var pageTo by remember { mutableStateOf<String?>(null) }
    val pageFocus = remember { FocusRequester() }
    // Position suivie à la main : ligne visée et heure de référence. Monter ou descendre garde ainsi la même heure,
    // alors que la recherche de voisin par défaut dérive vers le passé avec des émissions de longueurs différentes.
    val cursor = remember(channels) { GuideCursor() }
    fun moveTo(row: Int, time: Long): Boolean {
        val ch = channels.getOrNull(row) ?: return false
        val e = vm.programsFor(ch).firstOrNull { time in it.start until it.end } ?: return false
        cursor.row = row; cursor.time = time
        cursor.job?.cancel()
        cursor.job = scope.launch {
            pageTo = "${ch.id}@${e.start}"
            if (state.layoutInfo.visibleItemsInfo.none { it.index == row }) state.scrollToItem((row - 2).coerceAtLeast(0))
            withFrameNanos { }; withFrameNanos { }
            runCatching { pageFocus.requestFocus() }
            pageTo = null
        }
        return true
    }

    Column(modifier) {
        val catName = when (sel) {
            null -> "Toutes les chaînes"; FAVORITES -> "Favoris"; FOR_YOU -> "Pour vous"
            else -> cats.firstOrNull { it.id == sel }?.name ?: "Catégorie"
        }
        PageTitle("Guide") {
            TvButton("Maintenant", icon = Icons.Tv) {
                scrollDp = nowScroll
                scope.launch { state.scrollToItem((startRow - 1).coerceAtLeast(0)); withFrameNanos { }; runCatching { firstFocus.requestFocus() } }
            }
            TvButton(catName, Modifier.widthIn(max = 280.dp).focusRequester(catButton), icon = Icons.All) { pickCategory = true }
        }

        // Détail de l'émission survolée, à hauteur fixe pour que la grille ne bouge pas.
        Column(Modifier.fillMaxWidth().height(88.dp).padding(top = 6.dp)) {
            val f = focused
            if (f == null) {
                Text(status ?: "Choisissez une émission", style = MaterialTheme.typography.titleLarge)
            } else {
                val (ch, e) = f
                val action = when {
                    e.end <= now && vm.canReplay(ch, e) -> "OK : revoir en replay"
                    e.end <= now -> "Terminé"
                    e.start <= now -> "En cours · OK : regarder"
                    "${ch.id}@${e.start}" in reminderKeys -> "Rappel posé · OK : le retirer"
                    else -> "À venir · OK : me le rappeler"
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(e.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Text(action, color = Accent, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                Text("${ch.name}  ·  ${dayName(e.start)} ${hhmm(e.start)} – ${hhmm(e.end)}", maxLines = 1,
                    style = MaterialTheme.typography.bodySmall)
                Text(e.description.replace('\n', ' '), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
            }
        }

        val gridReady = channels.isNotEmpty() && full.isNotEmpty()
        TakeFocus(vm, if (gridReady) firstFocus else catButton, ready = gridReady || status != null || channels.isEmpty())
        if (channels.isEmpty()) {
            CenteredMessage(if (sel == FAVORITES) "Aucun favori" else "Aucune chaîne dans cette catégorie", "Changez de catégorie en haut à droite.")
        } else if (full.isEmpty()) {
            CenteredMessage(status ?: "Préparation du guide…", "Le guide complet se charge en arrière-plan.")
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewport = maxWidth.value - CHANNEL_DP
            Column {
                TimeRuler(origin, horizon, scrollDp, viewport, now)
                LazyColumn(
                    state = state,
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.pageKeys { dir ->
                        // ⏪ / ⏩ : deux heures en arrière ou en avant, sans quitter la chaîne.
                        scrollDp = (scrollDp + dir * 2 * HOUR_DP).coerceIn(0f, xOf(horizon) - viewport)
                        moveTo(cursor.row, origin + ((scrollDp + 60f) / HOUR_DP * 3600).toLong())
                    }.onPreviewKeyEvent { ev ->
                        val dir = when (ev.key) { Key.DirectionUp -> -1; Key.DirectionDown -> 1; else -> return@onPreviewKeyEvent false }
                        // Les chaînes sans programme à cette heure sont sautées ; en haut, on sort vers les boutons.
                        val rows = if (dir < 0) cursor.row - 1 downTo 0 else cursor.row + 1..channels.lastIndex
                        if (ev.type != KeyEventType.KeyDown) false
                        else rows.any { moveTo(it, cursor.time) } || dir > 0
                    },
                ) {
                    itemsIndexed(channels, key = { _, ch -> ch.id }) { row, ch ->
                        val progs = remember(full, ch.id, origin) {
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
                                    // Seules les cases proches de l'écran sont dessinées : grille plus fluide.
                                    if (x + w < scrollDp - viewport || x > scrollDp + 2 * viewport) return@forEach
                                    // Clé par émission : sans elle, le focus glisserait d'une case quand la fenêtre avance.
                                    key(e.start) {
                                    val isFirst = row == startRow && now in e.start until e.end
                                    ProgramCell(
                                        e, now, "${ch.id}@${e.start}" in reminderKeys,
                                        // Le titre d'une émission déjà commencée reste collé au bord visible.
                                        hidden = (scrollDp - x).coerceIn(0f, (w - 90f).coerceAtLeast(0f)),
                                        modifier = Modifier
                                            .offset(x = (x - scrollDp).dp)
                                            .width((w - 3f).coerceAtLeast(3f).dp)
                                            .fillMaxHeight()
                                            .then(if (isFirst) Modifier.focusRequester(firstFocus) else Modifier)
                                            .then(if (pageTo == "${ch.id}@${e.start}") Modifier.focusRequester(pageFocus) else Modifier)
                                            .onFocusChanged {
                                                if (!it.isFocused) return@onFocusChanged
                                                focused = ch to e
                                                if (pageTo == null) {
                                                    cursor.row = row
                                                    val left = origin + ((scrollDp + 10f) / HOUR_DP * 3600).toLong()
                                                    cursor.time = if (now in e.start until e.end) now else e.start.coerceAtLeast(minOf(left, e.end - 1))
                                                }
                                                // Fait défiler la grille pour garder l'émission visible.
                                                val visibleW = minOf(w, viewport * 0.7f)
                                                if (x + w < scrollDp + 90f) scrollDp = (x - 20f).coerceAtLeast(0f)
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

    if (pickCategory) {
        fun open(id: String?, cat: Category? = null) = vm.withPin("live", cat) {
            vm.selectedLiveCategory.value = id
            vm.restoreFocus.value = true
        }
        ActionSheet(
            title = "Chaînes du guide",
            actions = buildList {
                if (hasForYou) add(SheetAction("Pour vous", Icons.Sparkle, checked = sel == FOR_YOU) { open(FOR_YOU) })
                add(SheetAction("Favoris", Icons.StarFill, checked = sel == FAVORITES) { open(FAVORITES) })
                add(SheetAction("Toutes les chaînes", Icons.All, checked = sel == null) { open(null) })
                cats.forEach { c ->
                    add(SheetAction(c.name, if (vm.isLocked("live", c)) Icons.Lock else null, checked = sel == c.id) { open(c.id, c) })
                }
            },
            onDismiss = { pickCategory = false },
        )
    }
}

private class GuideCursor { var row = 0; var time = 0L; var job: Job? = null }

@Composable
private fun TimeRuler(origin: Long, horizon: Long, scrollDp: Float, viewport: Float, now: Long) {
    Row(Modifier.fillMaxWidth().height(28.dp)) {
        Text(dayName(origin + ((scrollDp + 60f) / HOUR_DP * 3600).toLong()), style = MaterialTheme.typography.labelMedium, maxLines = 1,
            modifier = Modifier.width(CHANNEL_DP.dp).align(Alignment.CenterVertically))
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            var t = origin
            while (t < horizon) {
                val x = (t - origin) / 3600f * HOUR_DP - scrollDp
                if (x > -60f && x < viewport) Text(hhmm(t), color = if (now in t until t + 1800) Accent else Muted,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.offset(x = (x + 8f).dp).align(Alignment.CenterStart))
                t += 1800
            }
        }
    }
}

@Composable
private fun ChannelCell(ch: LiveChannel, favorite: Boolean) {
    Row(
        Modifier.width(CHANNEL_DP.dp).fillMaxHeight().padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(ch.logo, ch.name, 50.dp, 32.dp)
        Text(ch.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.weight(1f).padding(start = 10.dp))
        if (favorite) Icon(Icons.StarFill, "Favori", Modifier.size(14.dp), tint = Accent)
        if (ch.hasCatchup) Icon(Icons.Replay, "Replay disponible", Modifier.padding(start = 3.dp).size(15.dp), tint = Muted)
    }
}

@Composable
private fun ProgramCell(
    e: EpgEntry, now: Long, reminder: Boolean, hidden: Float, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit,
) {
    val past = e.end <= now
    val live = e.start <= now && now < e.end
    FocusSurface(
        onClick = onClick, onLongClick = onLongClick, modifier = modifier, radius = 8.dp,
        container = when { live -> PanelHigh; past -> Color(0xFF0F141A); else -> Panel },
        content = if (past) Muted else TextMain,
    ) {
        Column(Modifier.fillMaxSize().padding(start = (10f + hidden).dp, end = 6.dp), verticalArrangement = Arrangement.Center) {
            Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (reminder) Icon(Icons.BellOn, "Rappel posé", Modifier.size(14.dp))
                SubText(hhmm(e.start))
            }
        }
    }
}
