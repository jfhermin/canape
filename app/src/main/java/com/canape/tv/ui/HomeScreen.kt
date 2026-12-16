package com.canape.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel
import com.canape.tv.FAVORITES
import com.canape.tv.FOR_YOU
import com.canape.tv.RESUME
import com.canape.tv.R
import com.canape.tv.Section
import com.canape.tv.data.Category
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.LiveChannel

@Composable
fun HomeScreen(vm: AppViewModel) {
    val section by vm.section.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 20.dp)) {
        TopBar(vm, section)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            when (section) {
                Section.LIVE -> LiveSection(vm)
                Section.GUIDE -> GuideSection(vm)
                Section.MOVIES -> MoviesSection(vm)
                Section.SERIES -> SeriesSection(vm)
                Section.SEARCH -> SearchSection(vm)
                Section.SPORT -> SportSection(vm)
                Section.SETTINGS -> SettingsSection(vm)
            }
        }
    }
}

// ---------------------------------------------------------------- Barre du haut

@Composable
private fun TopBar(vm: AppViewModel, section: Section) {
    val account by vm.account.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val profile by vm.activeProfile.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(36.dp))
        Text("Canapé", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 10.dp, end = 20.dp))
        Section.entries.forEach { sec ->
            Chip(sec.label, section == sec) { vm.section.value = sec }
        }
        Spacer(Modifier.weight(1f))
        Chip(if (loading) "…" else "↻", false) { vm.refresh() }
        // Plusieurs playlists : la pastille passe à la suivante.
        if (profiles.size > 1) profile?.let { p ->
            Chip("▤ ${p.name.take(14)}", false) {
                val i = profiles.indexOfFirst { it.id == p.id }
                vm.switchProfile(profiles[(i + 1) % profiles.size])
            }
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 20.dp)) {
            Text(rememberClock(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Light)
            account?.expiresAt?.let {
                Text("Abonnement : ${dayDate(it)}", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Bouton en pastille : orange plein au focus, orange doux quand il est actif. */
@Composable
private fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.padding(end = 8.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AccentSoft else Color.Transparent,
            contentColor = if (selected) Accent else TextMain,
            focusedContainerColor = Accent,
            focusedContentColor = OnAccent,
        ),
    ) {
        Text(text, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

// ---------------------------------------------------------------- Catégories

@Composable
private fun CategoryColumn(
    vm: AppViewModel, kind: String, title: String, cats: List<Category>, selected: String?,
    showFavorites: Boolean = false, showResume: Boolean = false, showForYou: Boolean = false,
    onSelect: (String?) -> Unit,
) {
    val focus = LocalFocusManager.current
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val global by vm.global.collectAsStateWithLifecycle()
    var actionsFor by remember { mutableStateOf<Category?>(null) }
    // Une catégorie verrouillée ne s'ouvre pas au simple survol : OK demande le code.
    fun open(cat: Category) = vm.withPin(kind, cat) { onSelect(cat.id); focus.moveFocus(FocusDirection.Right) }

    Column(Modifier.width(230.dp).fillMaxHeight()) {
        SectionTitle(title)
        // Pas de focusRestorer ici : en Compose 1.7 il fait planter les listes quand
        // elles sont retirées de l'écran (« Release should only be called once »).
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (showResume) item(key = "resume") {
                CategoryRow("▶  Reprendre", selected == RESUME, { onSelect(RESUME) }) { focus.moveFocus(FocusDirection.Right) }
            }
            if (showForYou) item(key = "foryou") {
                CategoryRow("✦  Pour vous", selected == FOR_YOU, { onSelect(FOR_YOU) }) { focus.moveFocus(FocusDirection.Right) }
            }
            if (showFavorites) item(key = "fav") {
                CategoryRow("★  Favoris", selected == FAVORITES, { onSelect(FAVORITES) }) { focus.moveFocus(FocusDirection.Right) }
            }
            item(key = "all") {
                CategoryRow("Toutes", selected == null, { onSelect(null) }) { focus.moveFocus(FocusDirection.Right) }
            }
            items(cats, key = { it.id }) { cat ->
                val key = "$kind:${cat.id}"
                @Suppress("UNUSED_VARIABLE") val watch = prefs to global // recompose quand verrous ou réglages changent
                val locked = vm.isLocked(kind, cat)
                val pinned = key in prefs.pinnedCategories
                val label = (if (pinned) "📌 " else "") + (if (locked) "🔒 " else "") + cat.name
                CategoryRow(label, selected == cat.id,
                    select = { if (!locked) onSelect(cat.id) },
                    onLongClick = { actionsFor = cat },
                    enter = { open(cat) })
            }
        }
        Text("Appui long : options", color = Muted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(start = 12.dp, top = 6.dp))
    }

    actionsFor?.let { cat ->
        val key = "$kind:${cat.id}"
        ActionDialog(
            title = cat.name,
            actions = listOf(
                (if (key in prefs.pinnedCategories) "Ne plus épingler" else "📌 Épingler en tête") to { vm.togglePinned(kind, cat.id) },
                "Masquer cette catégorie" to { vm.toggleHidden(kind, cat.id); if (selected == cat.id) onSelect(null) },
                (if (key in prefs.lockedCategories) "🔓 Retirer le verrou" else "🔒 Verrouiller (code parental)") to { vm.toggleLocked(kind, cat.id) },
            ),
            onDismiss = { actionsFor = null },
        )
    }
}

/** Survoler une catégorie la sélectionne (comme Tivimate) ; OK passe à la liste. */
@Composable
private fun CategoryRow(
    name: String, selected: Boolean, select: () -> Unit,
    onLongClick: (() -> Unit)? = null, enter: () -> Unit,
) {
    CanapeListItem(
        selected = selected,
        onClick = { select(); enter() },
        onLongClick = onLongClick,
        headline = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.onFocusChanged { if (it.isFocused) select() },
    )
}

// ---------------------------------------------------------------- TV en direct

@Composable
private fun RowScope.LiveSection(vm: AppViewModel) {
    val cats by vm.liveCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedLiveCategory.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.loadError.collectAsStateWithLifecycle()
    val lastId by vm.lastChannelId.collectAsStateWithLifecycle()
    var focused by remember { mutableStateOf<LiveChannel?>(null) }

    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val failed by vm.failedChannels.collectAsStateWithLifecycle()
    val hasForYou by vm.hasForYou.collectAsStateWithLifecycle()
    CategoryColumn(vm, "live", "Catégories", cats, sel, showFavorites = true, showForYou = hasForYou) {
        vm.selectedLiveCategory.value = it
    }

    Column(Modifier.weight(1f).fillMaxHeight()) {
        SectionTitle(if (channels.isEmpty()) "Chaînes" else "${channels.size} chaînes")
        when {
            channels.isEmpty() && loading -> CenteredMessage("Chargement des chaînes…")
            channels.isEmpty() && error != null -> CenteredMessage("Impossible de charger les chaînes", error)
            channels.isEmpty() && sel == FAVORITES ->
                CenteredMessage("Aucun favori", "Restez appuyé sur OK sur une chaîne pour l'ajouter.")
            channels.isEmpty() -> CenteredMessage("Aucune chaîne dans cette catégorie")
            else -> Box(Modifier.weight(1f)) { ChannelList(vm, channels, epg, lastId, favorites, failed) { focused = it } }
        }
        Text("OK : regarder   ·   Appui long : favori", color = Muted, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(start = 12.dp, top = 8.dp))
    }

    InfoPanel(vm, focused ?: channels.firstOrNull { it.id == lastId }, epg)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChannelList(
    vm: AppViewModel,
    channels: List<LiveChannel>,
    epg: Map<Int, List<EpgEntry>>,
    lastId: Int?,
    favorites: Set<Int>,
    failed: Map<Int, Long>,
    onFocused: (LiveChannel) -> Unit,
) {
    val startIndex = remember(channels) { channels.indexOfFirst { it.id == lastId }.coerceAtLeast(0) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (startIndex - 3).coerceAtLeast(0))
    val restore = remember { FocusRequester() }
    val now = System.currentTimeMillis() / 1000

    // Au démarrage et au retour du lecteur, le focus revient sur la dernière chaîne regardée.
    LaunchedEffect(Unit) {
        if (vm.restoreFocus.value) {
            withFrameNanos { }
            runCatching { restore.requestFocus() }
            vm.restoreFocus.value = false
        }
    }

    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(channels, key = { _, ch -> ch.id }) { index, ch ->
            val current = epg[ch.id]?.firstOrNull { now in it.start until it.end }
            CanapeListItem(
                selected = ch.id == lastId,
                onClick = { vm.openLive(index) },
                onLongClick = { vm.toggleFavorite(ch) },
                modifier = Modifier
                    .then(if (index == startIndex) Modifier.focusRequester(restore) else Modifier)
                    .onFocusChanged { if (it.isFocused) { onFocused(ch); vm.requestEpg(ch) } },
                leading = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (ch.number > 0) "${ch.number}" else "", color = LocalContentColor.current.copy(alpha = 0.7f),
                            modifier = Modifier.width(44.dp), maxLines = 1)
                        ChannelLogo(ch.logo, ch.name, 64.dp, 40.dp)
                    }
                },
                headline = { Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium) },
                supporting = if (current != null) ({
                    Column {
                        Text("${hhmm(current.start)}  ${current.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val c = LocalContentColor.current
                        Box(Modifier.padding(top = 4.dp).fillMaxWidth(0.6f).height(3.dp).clip(RoundedCornerShape(2.dp))
                            .background(c.copy(alpha = 0.25f))) {
                            Box(Modifier.fillMaxWidth(current.progress(now)).height(3.dp).background(c))
                        }
                    }
                }) else null,
                trailing = if (ch.id in favorites || ch.hasCatchup || ch.id in failed) ({
                    Text(listOfNotNull(
                        if (ch.id in failed) "⚠" else null,
                        if (ch.hasCatchup) "Replay" else null,
                        if (ch.id in favorites) "★" else null,
                    ).joinToString("  "), style = MaterialTheme.typography.labelMedium)
                }) else null,
            )
        }
    }
}

@Composable
private fun InfoPanel(vm: AppViewModel, channel: LiveChannel?, epg: Map<Int, List<EpgEntry>>) {
    val now = System.currentTimeMillis() / 1000
    val global by vm.global.collectAsStateWithLifecycle()
    val premium by vm.premium.collectAsStateWithLifecycle()
    val showPreview = global.previewOnHover && premium
    Column(
        Modifier.width(300.dp).fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(Panel).padding(22.dp),
    ) {
        if (channel == null) {
            CenteredMessage("Choisissez une chaîne", "Son programme s'affiche ici.")
        } else {
            if (showPreview) PreviewBox(vm, channel)
            ChannelDetails(channel, epg, now, compact = showPreview)
        }
    }
}

/** Mini-aperçu : la chaîne survolée démarre après 1,2 s (même lecteur, donc pas de connexion en plus). */
@Composable
private fun PreviewBox(vm: AppViewModel, channel: LiveChannel) {
    var started by remember(channel.id) { mutableStateOf(false) }
    LaunchedEffect(channel.id) {
        kotlinx.coroutines.delay(1_200)
        vm.preview(channel)
        started = true
    }
    DisposableEffect(Unit) { onDispose { vm.stopPreview() } }
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.Black),
        contentAlignment = Alignment.Center) {
        if (started) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = false; player = vm.playerManager.player } },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            ChannelLogo(channel.logo, channel.name, 96.dp, 56.dp)
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun ChannelDetails(channel: LiveChannel, epg: Map<Int, List<EpgEntry>>, now: Long, compact: Boolean) {
    if (!compact) {
        ChannelLogo(channel.logo, channel.name, 120.dp, 72.dp)
        Spacer(Modifier.height(16.dp))
    }
    Text(channel.name, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
        maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
    if (channel.number > 0) Text("Chaîne ${channel.number}", color = Muted)
    Spacer(Modifier.height(if (compact) 10.dp else 24.dp))

    val list = epg[channel.id].orEmpty().filter { it.end > now }
    val cur = list.firstOrNull()
    if (cur == null) {
        Text("Pas de guide disponible pour cette chaîne.", color = Muted)
    } else {
        Text("MAINTENANT", color = Accent, style = MaterialTheme.typography.labelMedium)
        Text(cur.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("${hhmm(cur.start)} – ${hhmm(cur.end)}", color = Muted, modifier = Modifier.padding(vertical = 6.dp))
        ProgressLine(cur.progress(now))
        if (cur.description.isNotBlank()) {
            Text(cur.description, color = Muted, maxLines = if (compact) 3 else 6, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp))
        }
        list.drop(1).take(if (compact) 1 else 2).forEach { next ->
            Spacer(Modifier.height(if (compact) 10.dp else 20.dp))
            Text("${hhmm(next.start)}  ${next.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------------------------------------------------------- Films

@Composable
private fun RowScope.MoviesSection(vm: AppViewModel) {
    val cats by vm.vodCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedVodCategory.collectAsStateWithLifecycle()
    val items by vm.vod.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val byKey = remember(progress) { progress.associateBy { it.key } }

    CategoryColumn(vm, "vod", "Catégories", cats, sel, showResume = progress.any { it.key.startsWith("movie:") && it.isResumable }) {
        vm.selectedVodCategory.value = it
    }
    PosterGrid(
        title = if (items.isEmpty()) "Films" else "${items.size} films",
        empty = if (loading) "Chargement des films…" else "Aucun film dans cette catégorie",
        items = items.map { PosterData(it.id, it.name, it.poster, it.rating?.let { r -> "★ $r" }, byKey["movie:${it.id}"]?.fraction) },
    ) { id -> items.firstOrNull { it.id == id }?.let(vm::openVod) }
}

@Composable
private fun RowScope.SeriesSection(vm: AppViewModel) {
    val cats by vm.seriesCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedSeriesCategory.collectAsStateWithLifecycle()
    val items by vm.series.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()

    CategoryColumn(vm, "series", "Catégories", cats, sel, showResume = progress.any { it.seriesId != null }) {
        vm.selectedSeriesCategory.value = it
    }
    PosterGrid(
        title = if (items.isEmpty()) "Séries" else "${items.size} séries",
        empty = if (loading) "Chargement des séries…" else "Aucune série dans cette catégorie",
        items = items.map { PosterData(it.id, it.name, it.cover, listOfNotNull(it.year, it.rating?.let { r -> "★ $r" }).joinToString("  ").ifEmpty { null }, null) },
    ) { id -> items.firstOrNull { it.id == id }?.let(vm::openSeries) }
}

data class PosterData(val id: Int, val name: String, val image: String?, val caption: String?, val progress: Float?)

@Composable
fun RowScope.PosterGrid(title: String, empty: String, items: List<PosterData>, onClick: (Int) -> Unit) {
    Column(Modifier.weight(1f).fillMaxHeight()) {
        SectionTitle(title)
        if (items.isEmpty()) {
            CenteredMessage(empty)
        } else LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            gridItems(items, key = { it.id }) { item -> PosterCard(item) { onClick(item.id) } }
        }
    }
}

@Composable
fun PosterCard(item: PosterData, onClick: () -> Unit) {
    Column {
        Card(
            onClick = onClick,
            shape = CardDefaults.shape(RoundedCornerShape(12.dp)),
            border = CardDefaults.border(
                focusedBorder = androidx.tv.material3.Border(
                    androidx.compose.foundation.BorderStroke(3.dp, Accent), shape = RoundedCornerShape(12.dp),
                ),
            ),
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(PanelHigh), contentAlignment = Alignment.Center) {
                Text(item.name, color = Muted, maxLines = 4, modifier = Modifier.padding(8.dp))
                if (item.image != null) {
                    AsyncImage(model = item.image, contentDescription = item.name,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                item.progress?.takeIf { it > 0.01f }?.let { p ->
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.dp).background(Color(0x99000000))) {
                        Box(Modifier.fillMaxWidth(p).height(5.dp).background(Accent))
                    }
                }
            }
        }
        Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        item.caption?.let { Text(it, color = Accent, style = MaterialTheme.typography.labelSmall) }
    }
}
