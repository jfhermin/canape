package com.canape.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.LiveChannel
import com.canape.tv.data.Playable
import kotlinx.coroutines.delay

private val digitKeys = mapOf(
    Key.Zero to 0, Key.One to 1, Key.Two to 2, Key.Three to 3, Key.Four to 4,
    Key.Five to 5, Key.Six to 6, Key.Seven to 7, Key.Eight to 8, Key.Nine to 9,
    Key.NumPad0 to 0, Key.NumPad1 to 1, Key.NumPad2 to 2, Key.NumPad3 to 3, Key.NumPad4 to 4,
    Key.NumPad5 to 5, Key.NumPad6 to 6, Key.NumPad7 to 7, Key.NumPad8 to 8, Key.NumPad9 to 9,
)

/**
 * Lecteur direct.
 *  ▲ / ▼ (ou CH+ / CH−) : chaîne précédente / suivante, avec bandeau d'infos
 *  OK ou ◀ : liste des chaînes par-dessus l'image
 *  Menu : options (audio, sous-titres, format, favori, minuterie)   Chiffres : aller au numéro de chaîne
 *  Retour : ferme la liste, sinon revient à l'accueil
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePlayerScreen(vm: AppViewModel, channelId: Int) {
    val channels = remember { vm.zapList(channelId) }
    if (channels.isEmpty()) {
        LaunchedEffect(Unit) { vm.backToHome() }
        return
    }
    var index by remember { mutableIntStateOf(channels.indexOfFirst { it.id == channelId }.coerceAtLeast(0)) }
    var previous by remember { mutableIntStateOf(-1) }
    var showInfo by remember { mutableStateOf(true) }
    var infoTick by remember { mutableIntStateOf(0) }
    var showList by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var digits by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf<String?>(null) } // null, "main", "audio", "text", "sleep"
    val epg by vm.epg.collectAsStateWithLifecycle()
    val error by vm.playerManager.error.collectAsStateWithLifecycle()
    val buffering by vm.playerManager.buffering.collectAsStateWithLifecycle()
    val rootFocus = remember { FocusRequester() }
    val channel = channels[index]

    fun goTo(i: Int) { if (i != index) { previous = index; index = i } }

    LaunchedEffect(index) {
        vm.playLive(channel)
        vm.requestEpg(channel)
        // Pré-charge le guide des voisines : bandeau instantané au zapping suivant.
        channels.getOrNull(index + 1)?.let(vm::requestEpg)
        channels.getOrNull(index - 1)?.let(vm::requestEpg)
        showInfo = true; infoTick++
    }
    LaunchedEffect(infoTick) { delay(5_000); showInfo = false }
    LaunchedEffect(toast) { if (toast != null) { delay(2_500); toast = null } }
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(1_500)
        val target = channels.indexOfFirst { it.number == digits.toIntOrNull() }
        if (target >= 0) goTo(target) else toast = "Chaîne $digits introuvable"
        digits = ""
    }
    LaunchedEffect(showList, menu) {
        if (!showList && menu == null) { withFrameNanos { }; runCatching { rootFocus.requestFocus() } }
    }
    BackHandler { if (showList) showList = false else vm.backToHome() }

    fun zap(delta: Int) { goTo((index + delta).mod(channels.size)) }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(rootFocus).focusable()
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown || showList) return@onKeyEvent false
                digitKeys[ev.key]?.let { d -> if (digits.length < 5) digits += d; return@onKeyEvent true }
                when (ev.key) {
                    Key.DirectionUp, Key.ChannelUp -> { zap(-1); true }
                    Key.DirectionDown, Key.ChannelDown -> { zap(+1); true }
                    Key.DirectionCenter, Key.Enter, Key.DirectionLeft -> { showList = true; true }
                    Key.DirectionRight, Key.Info -> { showInfo = !showInfo; if (showInfo) infoTick++; true }
                    // ⏪ : retour à la chaîne précédente (va-et-vient entre deux chaînes).
                    Key.MediaRewind, Key.MediaPrevious -> {
                        if (previous in channels.indices) goTo(previous) else toast = "Pas de chaîne précédente"; true
                    }
                    // ⏯ : favori
                    Key.MediaPlayPause -> {
                        vm.toggleFavorite(channel)
                        toast = if (channel.id in vm.favorites.value) "★ Ajoutée aux favoris" else "Retirée des favoris"; true
                    }
                    Key.Menu, Key.Settings -> { menu = "main"; true }
                    else -> false
                }
            },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    keepScreenOn = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    player = vm.playerManager.player
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )

        if (buffering && error == null) {
            Pill("Chargement…", Modifier.align(Alignment.Center))
        }
        error?.let {
            Column(
                Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Color(0xE6151C2E)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(it, color = Danger, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text("Menu → Format du flux : essayer l'autre format · ▲▼ : autre chaîne", color = Muted, modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (digits.isNotEmpty()) {
            Text(digits, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).padding(40.dp))
        }
        toast?.let { Pill(it, Modifier.align(Alignment.TopCenter).padding(top = 32.dp)) }

        AnimatedVisibility(
            visible = showInfo && !showList,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            InfoBar(channel, epg)
        }

        AnimatedVisibility(
            visible = showList,
            enter = slideInHorizontally { -it } + fadeIn(),
            exit = slideOutHorizontally { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            ChannelOverlay(vm, channels, index, epg) { picked -> goTo(picked); showList = false }
        }
    }
    menu?.let { m -> LiveOptions(vm, channel, m, { menu = it }) { toast = it } }
}

@OptIn(UnstableApi::class)
@Composable
private fun LiveOptions(
    vm: AppViewModel, channel: LiveChannel, menu: String, setMenu: (String?) -> Unit, say: (String) -> Unit,
) {
    val player = vm.playerManager.player
    val close = { setMenu(null) }
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val sleepAtState by vm.sleepAt.collectAsStateWithLifecycle()
    when (menu) {
        "main" -> {
            val fav = channel.id in favorites
            val format = prefs.liveFormat
            val sleepAt = sleepAtState
            ActionDialog(
                title = channel.name,
                subtitle = "Options de lecture",
                actions = listOf(
                    "🔊  Piste audio : ${currentTrack(player, C.TRACK_TYPE_AUDIO) ?: "auto"}" to { setMenu("audio") },
                    "💬  Sous-titres : ${currentTrack(player, C.TRACK_TYPE_TEXT) ?: "désactivés"}" to { setMenu("text") },
                    "⇄  Format du flux : ${if (format == "ts") "TS" else "HLS"} (changer)" to {
                        val f = vm.toggleLiveFormat()
                        say("Format du flux : ${if (f == "m3u8") "HLS" else "TS"}")
                        vm.playLive(channel)
                    },
                    (if (fav) "★  Retirer des favoris" else "☆  Ajouter aux favoris") to {
                        vm.toggleFavorite(channel); say(if (fav) "Retirée des favoris" else "★ Ajoutée aux favoris")
                    },
                    "🌙  Minuterie : ${sleepAt?.let { "arrêt à ${hhmm(it / 1000)}" } ?: "désactivée"}" to { setMenu("sleep") },
                ),
                onDismiss = { if (menu == "main") close() },
            )
        }
        "audio", "text" -> {
            val type = if (menu == "audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
            val options = trackOptions(player, type)
            ActionDialog(
                title = if (menu == "audio") "Piste audio" else "Sous-titres",
                subtitle = if (options.size <= (if (type == C.TRACK_TYPE_TEXT) 1 else 0)) "Aucune autre piste sur cette chaîne." else null,
                actions = options,
                onDismiss = close,
            )
        }
        "sleep" -> ActionDialog(
            title = "Minuterie de veille",
            actions = listOf(30, 60, 90, 120).map { m -> "$m minutes" to { vm.setSleepTimer(m) } } +
                ("Désactiver" to { vm.setSleepTimer(null) }),
            onDismiss = close,
        )
    }
}

/** Nom de la piste en cours d'un type donné (audio ou sous-titres), ou null. */
@OptIn(UnstableApi::class)
private fun currentTrack(player: ExoPlayer, type: Int): String? {
    for (g in player.currentTracks.groups) {
        if (g.type != type) continue
        for (i in 0 until g.length) if (g.isTrackSelected(i)) return trackLabel(g.getTrackFormat(i), i)
    }
    return null
}

/** Pistes disponibles avec l'action qui les sélectionne ; la langue choisie est retenue pour les chaînes suivantes. */
@OptIn(UnstableApi::class)
private fun trackOptions(player: ExoPlayer, type: Int): List<Pair<String, () -> Unit>> {
    val out = ArrayList<Pair<String, () -> Unit>>()
    if (type == C.TRACK_TYPE_TEXT) out += "Désactivés" to {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).setPreferredTextLanguage(null).build()
    }
    for (g in player.currentTracks.groups) {
        if (g.type != type) continue
        for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            val label = trackLabel(f, i) + if (g.isTrackSelected(i)) "  ✓" else ""
            out += label to {
                val b = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                if (type == C.TRACK_TYPE_AUDIO) b.setPreferredAudioLanguage(f.language) else b.setPreferredTextLanguage(f.language)
                player.trackSelectionParameters = b.build()
            }
        }
    }
    return out
}

@OptIn(UnstableApi::class)
private fun trackLabel(f: Format, i: Int): String {
    val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { java.util.Locale(it).getDisplayLanguage(java.util.Locale.FRANCE).replaceFirstChar { c -> c.uppercase() } }
    val name = f.label?.takeIf { it.isNotBlank() } ?: lang ?: "Piste ${i + 1}"
    val extra = when {
        f.channelCount >= 6 -> " · 5.1"
        f.sampleMimeType?.contains("ac3") == true -> " · Dolby"
        else -> ""
    }
    return name + if (lang != null && name != lang) " ($lang)$extra" else extra
}

@Composable
private fun InfoBar(channel: LiveChannel, epg: Map<Int, List<EpgEntry>>) {
    val now = System.currentTimeMillis() / 1000
    val list = epg[channel.id].orEmpty().filter { it.end > now }
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF0080B14))))
            .padding(start = 48.dp, end = 48.dp, top = 64.dp, bottom = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(channel.logo, channel.name, 120.dp, 72.dp)
        Column(Modifier.weight(1f).padding(horizontal = 24.dp)) {
            Text("${if (channel.number > 0) "${channel.number}  " else ""}${channel.name}",
                style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val cur = list.firstOrNull()
            if (cur == null) {
                Text("Pas de guide pour cette chaîne", color = Muted)
            } else {
                Text("${hhmm(cur.start)} – ${hhmm(cur.end)}   ${cur.title}", style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                ProgressLine(cur.progress(now), Modifier.padding(vertical = 8.dp).width(420.dp))
                list.getOrNull(1)?.let {
                    Text("Ensuite  ${hhmm(it.start)}  ${it.title}", color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(rememberClock(), style = MaterialTheme.typography.headlineMedium)
            Text("OK : chaînes · ⏪ : précédente · ☰ : options", color = Muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ChannelOverlay(
    vm: AppViewModel,
    channels: List<LiveChannel>,
    current: Int,
    epg: Map<Int, List<EpgEntry>>,
    onPick: (Int) -> Unit,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 4).coerceAtLeast(0))
    val currentReq = remember { FocusRequester() }
    val now = System.currentTimeMillis() / 1000
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { currentReq.requestFocus() } }

    LazyColumn(
        state = state,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.width(460.dp).fillMaxHeight()
            .background(Brush.horizontalGradient(listOf(Color(0xF2080B14), Color(0xCC080B14))))
            .padding(horizontal = 16.dp, vertical = 24.dp),
    ) {
        itemsIndexed(channels, key = { _, ch -> ch.id }) { i, ch ->
            val prog = epg[ch.id]?.firstOrNull { now in it.start until it.end }
            CanapeListItem(
                selected = i == current,
                onClick = { onPick(i) },
                modifier = (if (i == current) Modifier.focusRequester(currentReq) else Modifier)
                    .onFocusChanged { if (it.isFocused) vm.requestEpg(ch) },
                leading = { ChannelLogo(ch.logo, ch.name, 56.dp, 34.dp) },
                headline = {
                    Text("${if (ch.number > 0) "${ch.number}  " else ""}${ch.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                supporting = if (prog != null) ({ Text(prog.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
            )
        }
    }
}

@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.clip(RoundedCornerShape(50)).background(Color(0xCC151C2E)).padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

/**
 * Lecteur films, épisodes et replays : contrôles Media3 standards, reprise automatique,
 * sauvegarde de la position toutes les 10 s et enchaînement de l'épisode suivant.
 */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(vm: AppViewModel, item: Playable) {
    val error by vm.playerManager.error.collectAsStateWithLifecycle()
    val ended by vm.playerManager.ended.collectAsStateWithLifecycle()
    var toast by remember(item.key) { mutableStateOf<String?>(null) }
    val player = vm.playerManager.player

    fun save() { if (player.duration > 0) vm.saveProgress(item, player.currentPosition, player.duration) }

    LaunchedEffect(item.key) {
        vm.resumePositionFor(item.key)?.takeIf { item.resumable && it.isResumable }?.let {
            toast = "Reprise à ${formatDuration(it.positionMs)}"
        }
        while (true) { delay(10_000); save() }
    }
    LaunchedEffect(toast) { if (toast != null) { delay(3_000); toast = null } }
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        if (item.resumable) vm.saveProgress(item, player.duration, player.duration)
        val next = vm.nextEpisode(item)
        if (next != null) {
            toast = "Épisode suivant…"
            delay(2_000)
            vm.playEpisode(next.first, next.second)
        } else {
            vm.closePlayer(item)
        }
    }
    BackHandler { save(); vm.closePlayer(item) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = true
                    keepScreenOn = true
                    controllerShowTimeoutMs = 4_000
                    setShowSubtitleButton(true)
                    this.player = player
                    requestFocus()
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        toast?.let { Pill(it, Modifier.align(Alignment.TopCenter).padding(top = 32.dp)) }
        error?.let {
            Column(
                Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Color(0xE6151C2E)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(item.title, style = MaterialTheme.typography.titleMedium)
                item.subtitle?.let { s -> Text(s, color = Muted) }
                Spacer(Modifier.padding(4.dp))
                Text(it, color = Danger)
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
    return if (h > 0) "%d h %02d".format(h, m) else "%d min %02d".format(m, s)
}
