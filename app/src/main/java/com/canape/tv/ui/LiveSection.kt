package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.FAVORITES
import com.canape.tv.FOR_YOU
import com.canape.tv.RESUME
import com.canape.tv.data.Category
import com.canape.tv.data.LiveChannel

// ---------------------------------------------------------------- Catégories

/** Ligne de la colonne des catégories : rubrique spéciale ou catégorie du fournisseur. */
private class CategoryEntry(val key: String?, val label: String, val icon: ImageVector?, val category: Category?)

/** Colonne des catégories. La survoler suffit à changer de liste ; OK ou droite y entre. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CategoryColumn(
    vm: AppViewModel, kind: String, title: String, cats: List<Category>, selected: String?,
    showFavorites: Boolean = false, showResume: Boolean = false, showForYou: Boolean = false,
    onSelect: (String?) -> Unit,
) {
    val focus = LocalFocusManager.current
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val global by vm.global.collectAsStateWithLifecycle()
    var actionsFor by remember { mutableStateOf<Category?>(null) }
    val rows = remember(cats, prefs, global, showFavorites, showResume, showForYou, selected) {
        buildList {
            if (showResume) add(CategoryEntry(RESUME, "Reprendre", Icons.Play, null))
            if (showForYou) add(CategoryEntry(FOR_YOU, "Pour vous", Icons.Sparkle, null))
            if (showFavorites) add(CategoryEntry(FAVORITES, "Favoris", Icons.StarFill, null))
            add(CategoryEntry(null, "Toutes", Icons.All, null))
            cats.forEach { c ->
                add(CategoryEntry(c.id, c.name, when {
                    vm.isLocked(kind, c) -> Icons.Lock
                    "$kind:${c.id}" in prefs.pinnedCategories -> Icons.Pin
                    else -> null
                }, c))
            }
        }
    }
    val selectedIndex = rows.indexOfFirst { it.key == selected }
    val state = rememberLazyListState((selectedIndex - 4).coerceAtLeast(0))
    val current = remember { FocusRequester() }

    Column(Modifier.width(184.dp).fillMaxHeight()) {
        PageTitle(title)
        Spacer(Modifier.height(10.dp))
        // Pas de focusRestorer ici : en Compose 1.7 il fait planter les listes quand
        // elles sont retirées de l'écran (« Release should only be called once »).
        Box(
            Modifier.weight(1f)
                // En revenant de la liste, on retombe sur la catégorie ouverte, jamais sur sa voisine.
                .focusProperties {
                    enter = {
                        if (state.layoutInfo.visibleItemsInfo.any { it.index == selectedIndex }) current else FocusRequester.Default
                    }
                }
                .focusGroup(),
        ) {
            LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(rows, key = { _, r -> r.key ?: "__toutes__" }) { i, row ->
                    val cat = row.category
                    // Une catégorie verrouillée ne s'ouvre pas au simple survol : OK demande le code.
                    val locked = cat != null && vm.isLocked(kind, cat)
                    CanapeListItem(
                        selected = i == selectedIndex,
                        onClick = { vm.withPin(kind, cat) { onSelect(row.key); focus.moveFocus(FocusDirection.Right) } },
                        onLongClick = cat?.let { { actionsFor = it } },
                        headline = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (cat == null) row.icon?.let { Icon(it, null, Modifier.size(18.dp)) }
                                Text(row.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                            }
                        },
                        // Cadenas et épingle à droite : les noms restent alignés.
                        trailing = if (cat != null && row.icon != null) ({ Icon(row.icon, null, Modifier.size(16.dp)) }) else null,
                        modifier = (if (i == selectedIndex) Modifier.focusRequester(current) else Modifier)
                            .onFocusChanged { if (it.isFocused && !locked && row.key != selected) onSelect(row.key) },
                        minHeight = 36.dp,
                    )
                }
            }
        }
        Hints { KeyHint("OK long", "options") }
    }

    actionsFor?.let { cat ->
        val key = "$kind:${cat.id}"
        val pinned = key in prefs.pinnedCategories
        val locked = key in prefs.lockedCategories
        ActionSheet(
            title = cat.name,
            actions = listOf(
                SheetAction(if (pinned) "Ne plus épingler" else "Épingler en tête", Icons.Pin) { vm.togglePinned(kind, cat.id) },
                SheetAction("Masquer cette catégorie", Icons.Hide, "À réafficher depuis les réglages") {
                    vm.toggleHidden(kind, cat.id); if (selected == cat.id) onSelect(null)
                },
                SheetAction(if (locked) "Retirer le verrou" else "Verrouiller", if (locked) Icons.LockOpen else Icons.Lock, "Avec le code parental") {
                    vm.toggleLocked(kind, cat.id)
                },
            ),
            onDismiss = { actionsFor = null },
        )
    }
}

/** Ligne d'aide au bas d'une colonne, à hauteur constante. */
@Composable
fun Hints(content: @Composable () -> Unit) {
    Row(Modifier.height(34.dp).padding(start = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp)) { content() }
}

// ---------------------------------------------------------------- TV en direct

/** Catégories à gauche ; à droite, la chaîne survolée en grand, puis la liste. */
@Composable
fun LiveSection(vm: AppViewModel, modifier: Modifier) {
    val cats by vm.liveCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedLiveCategory.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.loadError.collectAsStateWithLifecycle()
    val lastId by vm.lastChannelId.collectAsStateWithLifecycle()
    val hasForYou by vm.hasForYou.collectAsStateWithLifecycle()
    var focused by remember { mutableStateOf<LiveChannel?>(null) }

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        CategoryColumn(vm, "live", "TV en direct", cats, sel, showFavorites = true, showForYou = hasForYou) {
            vm.selectedLiveCategory.value = it
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val shown = remember(channels, focused, lastId) {
                focused?.takeIf { f -> channels.any { it.id == f.id } }
                    ?: channels.firstOrNull { it.id == lastId } ?: channels.firstOrNull()
            }
            when {
                shown != null -> {
                    ChannelHeader(vm, shown, preview = focused != null)
                    Spacer(Modifier.height(14.dp))
                    // Une liste neuve par catégorie, dès que son contenu est arrivé.
                    val shownFor = remember(channels) { sel }
                    Box(Modifier.weight(1f)) { key(shownFor) { ChannelList(vm, channels, lastId) { focused = it } } }
                    Hints {
                        KeyHint("OK", "regarder")
                        KeyHint("OK long", "favori")
                        KeyHint(Icons.Rewind, Icons.Fast, effect = "page")
                    }
                }
                loading -> CenteredMessage("Chargement des chaînes…")
                error != null -> CenteredMessage("Impossible de charger les chaînes", "$error\nMenu à gauche : Actualiser pour réessayer.")
                sel == FAVORITES -> CenteredMessage("Aucun favori", "Sur une chaîne, restez appuyé sur OK pour l'ajouter ici.")
                else -> CenteredMessage("Aucune chaîne dans cette catégorie")
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChannelList(vm: AppViewModel, channels: List<LiveChannel>, lastId: Int?, onFocused: (LiveChannel) -> Unit) {
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val failed by vm.failedChannels.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val start = remember { channels.indexOfFirst { it.id == lastId }.coerceAtLeast(0) }
    val state = rememberLazyListState((start - 2).coerceAtLeast(0))
    val jump = remember { FocusJump(start) }
    val now = rememberNow()

    TakeFocus(vm, jump.requester)
    JumpEffect(jump) { state.scrollToItem((it - 1).coerceAtLeast(0)) }

    LazyColumn(
        state = state,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .pageKeys { dir ->
                val page = (state.layoutInfo.visibleItemsInfo.size - 2).coerceAtLeast(1)
                jump.target = (jump.current + dir * page).coerceIn(0, channels.lastIndex)
            }
            .focusProperties {
                enter = {
                    if (state.layoutInfo.visibleItemsInfo.any { it.index == jump.current }) jump.requester else FocusRequester.Default
                }
            }
            .focusGroup(),
    ) {
        itemsIndexed(channels, key = { _, ch -> ch.id }) { index, ch ->
            val current = remember(full, epg[ch.id], now) { vm.programsFor(ch).firstOrNull { now in it.start until it.end } }
            CanapeListItem(
                selected = ch.id == lastId,
                onClick = { vm.watchChannel(ch) },
                onLongClick = { vm.toggleFavorite(ch) },
                modifier = Modifier.jumpTarget(jump, index)
                    .onFocusChanged { if (it.isFocused) { if (jump.target < 0) jump.current = index; onFocused(ch); vm.requestEpgSoon(ch) } },
                leading = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (ch.number > 0) "${ch.number}" else "", maxLines = 1, softWrap = false,
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(42.dp))
                        ChannelLogo(ch.logo, ch.name, 54.dp, 32.dp)
                    }
                },
                headline = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(0.4f).padding(end = 14.dp))
                        Column(Modifier.weight(0.6f)) {
                            if (current != null) {
                                SubText(current.title)
                                ProgressLine(current.progress(now), Modifier.padding(top = 3.dp), height = 3.dp)
                            }
                        }
                    }
                },
                trailing = {
                    // Largeur fixe : les titres restent alignés d'une ligne à l'autre.
                    Row(Modifier.width(62.dp), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                        if (ch.id in failed) Icon(Icons.Warning, "En panne récemment", Modifier.size(18.dp))
                        if (ch.hasCatchup) Icon(Icons.Replay, "Replay disponible", Modifier.size(18.dp))
                        if (ch.id in favorites) Icon(Icons.StarFill, "Favori", Modifier.size(18.dp))
                    }
                },
            )
        }
    }
}

/** La chaîne survolée : ce qui passe, ce qui suit, et l'aperçu vidéo. */
@Composable
private fun ChannelHeader(vm: AppViewModel, channel: LiveChannel, preview: Boolean) {
    val global by vm.global.collectAsStateWithLifecycle()
    val premium by vm.premium.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val now = rememberNow()
    val list = remember(channel, full, epg[channel.id], now) { vm.programsFor(channel).filter { it.end > now }.take(2) }
    val cur = list.firstOrNull()?.takeIf { it.start <= now }
    val next = if (cur == null) list.firstOrNull() else list.getOrNull(1)

    Row(Modifier.fillMaxWidth().height(144.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp)) {
            Text((if (channel.number > 0) "${channel.number}  " else "") + channel.name, color = Accent,
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(cur?.title ?: "Pas de guide pour cette chaîne", style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            if (cur != null) {
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${hhmm(cur.start)} – ${hhmm(cur.end)}", style = MaterialTheme.typography.bodySmall)
                    ProgressLine(cur.progress(now), Modifier.padding(start = 12.dp).weight(1f))
                }
                Text(cur.description, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            next?.let {
                Text("À ${hhmm(it.start)}  ${it.title}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Panel)) {
            LogoImage(channel.logo, channel.name, Modifier.padding(40.dp))
            if (global.previewOnHover && premium && preview) Preview(vm, channel) {
                Box(Modifier.fillMaxSize().background(Panel)) { LogoImage(channel.logo, channel.name, Modifier.padding(40.dp)) }
            }
        }
    }
}

/** Mini-aperçu : la chaîne survolée démarre après 1,2 s (même lecteur, donc pas de connexion en plus). */
@Composable
private fun Preview(vm: AppViewModel, channel: LiveChannel, waiting: @Composable () -> Unit) {
    val ready by vm.playerManager.readyCount.collectAsStateWithLifecycle()
    var readyBefore by remember(channel.id) { mutableIntStateOf(ready) }
    var started by remember(channel.id) { mutableStateOf(false) }
    LaunchedEffect(channel.id) {
        kotlinx.coroutines.delay(1_200)
        readyBefore = vm.playerManager.readyCount.value
        vm.preview(channel)
        started = true
    }
    DisposableEffect(Unit) { onDispose { vm.stopPreview() } }
    if (!started) return
    AndroidView(
        factory = { ctx -> PlayerView(ctx).apply { useController = false; isFocusable = false; player = vm.playerManager.player } },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxSize(),
    )
    // Le logo reste affiché jusqu'à la première image, plutôt qu'un rectangle noir.
    if (ready == readyBefore) waiting()
}
