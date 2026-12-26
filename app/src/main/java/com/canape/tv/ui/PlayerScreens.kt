package com.canape.tv.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.FAVORITES
import com.canape.tv.FOR_YOU
import com.canape.tv.data.Category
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
 *  OK ou ◀ : liste des chaînes par-dessus l'image ; encore ◀ : les catégories ; ▶ : les options
 *  Menu ou OK long : options (audio, sous-titres, format, favori, minuterie)   Chiffres : aller au numéro de chaîne
 *  Retour : ferme la liste, sinon revient à l'écran d'où l'on vient
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePlayerScreen(vm: AppViewModel, channelId: Int) {
    // La liste de zapping change quand on choisit une chaîne dans une autre catégorie.
    var channels by remember { mutableStateOf(vm.zapList(channelId)) }
    val initial = remember { channels.firstOrNull { it.id == channelId } ?: channels.firstOrNull() }
    if (initial == null) {
        LaunchedEffect(Unit) { vm.backToHome() }
        return
    }
    var channel by remember { mutableStateOf(initial) }
    var previous by remember { mutableStateOf<LiveChannel?>(null) }
    var showInfo by remember { mutableStateOf(true) }
    var infoTick by remember { mutableIntStateOf(0) }
    var showList by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var digits by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf<String?>(null) } // null, "main", "audio", "text", "sleep"
    // OK agit au relâchement : on peut ainsi distinguer l'appui long.
    var okDown by remember { mutableStateOf(false) }
    val error by vm.playerManager.error.collectAsStateWithLifecycle()
    val buffering by vm.playerManager.buffering.collectAsStateWithLifecycle()
    val rootFocus = remember { FocusRequester() }

    fun goTo(ch: LiveChannel) { if (ch.id != channel.id) { previous = channel; channel = ch } }

    fun zap(delta: Int) {
        val i = channels.indexOfFirst { it.id == channel.id }
        goTo(channels[(i + delta).mod(channels.size)])
    }

    LaunchedEffect(channel.id) {
        vm.playLive(channel)
        vm.requestEpg(channel)
        // Pré-charge le guide des voisines : bandeau instantané au zapping suivant.
        val i = channels.indexOfFirst { it.id == channel.id }
        channels.getOrNull(i + 1)?.let(vm::requestEpg)
        channels.getOrNull(i - 1)?.let(vm::requestEpg)
        showInfo = true; infoTick++
    }
    LaunchedEffect(infoTick) { delay(5_000); showInfo = false }
    LaunchedEffect(toast) { if (toast != null) { delay(2_500); toast = null } }
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(1_500)
        val target = channels.firstOrNull { it.number == digits.toIntOrNull() }
        if (target != null) goTo(target) else toast = "Chaîne $digits introuvable"
        digits = ""
    }
    LaunchedEffect(showList, menu) {
        if (!showList && menu == null) { withFrameNanos { }; runCatching { rootFocus.requestFocus() } }
    }
    BackHandler { if (showList) showList = false else vm.backToHome() }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(rootFocus).focusable()
            .onKeyEvent { ev ->
                if (showList) return@onKeyEvent false
                val ok = ev.key == Key.DirectionCenter || ev.key == Key.Enter
                if (ev.type == KeyEventType.KeyUp && ok && okDown) { okDown = false; showList = true; return@onKeyEvent true }
                if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                digitKeys[ev.key]?.let { d -> if (digits.length < 5) digits += d; return@onKeyEvent true }
                if (ok) {
                    if (ev.nativeKeyEvent.repeatCount == 0) okDown = true
                    else if (okDown) { okDown = false; menu = "main" }
                    return@onKeyEvent true
                }
                when (ev.key) {
                    Key.DirectionUp, Key.ChannelUp -> { zap(-1); true }
                    Key.DirectionDown, Key.ChannelDown -> { zap(+1); true }
                    Key.DirectionLeft -> { showList = true; true }
                    Key.DirectionRight, Key.Info -> { showInfo = !showInfo; if (showInfo) infoTick++; true }
                    // ⏪ : retour à la chaîne précédente (va-et-vient entre deux chaînes).
                    Key.MediaRewind, Key.MediaPrevious -> {
                        previous?.let(::goTo) ?: run { toast = "Pas de chaîne précédente" }; true
                    }
                    // ⏯ : favori
                    Key.MediaPlayPause -> {
                        vm.toggleFavorite(channel)
                        toast = if (channel.id in vm.prefs.value.favorites) "Ajoutée aux favoris" else "Retirée des favoris"; true
                    }
                    Key.Menu, Key.Settings -> { menu = "main"; true }
                    else -> false
                }
            },
    ) {
        VideoSurface(vm)

        if (buffering && error == null) Pill("Chargement…", Modifier.align(Alignment.Center))
        error?.let { PlaybackError(it, "Haut ou bas : autre chaîne.  Menu : essayer l'autre format du flux.") }
        if (digits.isNotEmpty()) {
            Text(digits, style = MaterialTheme.typography.displayMedium,
                modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = EdgeH, vertical = EdgeV)
                    .clip(RoundedCornerShape(14.dp)).background(OverVideo).padding(horizontal = 20.dp, vertical = 8.dp))
        }
        toast?.let { Pill(it, Modifier.align(Alignment.TopCenter).padding(top = 32.dp)) }

        AnimatedVisibility(
            visible = showInfo && !showList && menu == null,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            InfoBar(vm, channel)
        }

        AnimatedVisibility(
            visible = showList,
            enter = slideInHorizontally { -it / 3 } + fadeIn(),
            exit = slideOutHorizontally { -it / 3 } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            ChannelOverlay(vm, channels, channel, onOptions = { showList = false; menu = "main" }) { list, picked ->
                channels = list; goTo(picked); showList = false
            }
        }
    }
    menu?.let { m -> LiveOptions(vm, channel, m, { menu = it }) { toast = it } }
}

@Composable
private fun VideoSurface(vm: AppViewModel) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                isFocusable = false
                keepScreenOn = true
                player = vm.playerManager.player
            }
        },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun BoxScope.PlaybackError(message: String, help: String) {
    Column(
        Modifier.align(Alignment.Center).widthIn(max = 520.dp).clip(RoundedCornerShape(16.dp)).background(OverVideo).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Warning, null, Modifier.size(30.dp), tint = Danger)
        Text(message, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Text(help, color = Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LiveOptions(
    vm: AppViewModel, channel: LiveChannel, menu: String, setMenu: (String?) -> Unit, say: (String) -> Unit,
) {
    val player = vm.playerManager.player
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
    if (menu != "main") {
        TrackOrSleepSheet(vm, menu) { setMenu(null) }
        return
    }
    val fav = channel.id in favorites
    ActionSheet(
        title = channel.name,
        actions = listOf(
            SheetAction(if (fav) "Retirer des favoris" else "Ajouter aux favoris", if (fav) Icons.StarFill else Icons.Star) {
                setMenu(null); vm.toggleFavorite(channel); say(if (fav) "Retirée des favoris" else "Ajoutée aux favoris")
            },
            SheetAction("Piste audio", Icons.Audio, currentTrack(player, C.TRACK_TYPE_AUDIO) ?: "Automatique") { setMenu("audio") },
            SheetAction("Sous-titres", Icons.Subtitles, currentTrack(player, C.TRACK_TYPE_TEXT) ?: "Désactivés") { setMenu("text") },
            SheetAction("Minuterie de veille", Icons.Sleep, sleepAt?.let { "Arrêt à ${hhmm(it / 1000)}" } ?: "Désactivée") { setMenu("sleep") },
            SheetAction("Changer le format du flux", Icons.Swap, "Actuel : ${if (prefs.liveFormat == "ts") "TS" else "HLS"}. À essayer si l'image coupe.") {
                val f = vm.toggleLiveFormat()
                setMenu(null)
                say("Format du flux : ${if (f == "m3u8") "HLS" else "TS"}")
                vm.playLive(channel)
            },
        ),
        onDismiss = { setMenu(null) },
    )
}

/** Panneaux communs au direct et aux films : « audio », « text », « sleep » ou « speed ». */
@Composable
private fun TrackOrSleepSheet(vm: AppViewModel, menu: String, close: () -> Unit) {
    val player = vm.playerManager.player
    val sleepAt by vm.sleepAt.collectAsStateWithLifecycle()
    when (menu) {
        "audio", "text" -> {
            val type = if (menu == "audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
            val options = trackOptions(player, type)
            ActionSheet(
                title = if (menu == "audio") "Piste audio" else "Sous-titres",
                subtitle = if (options.size <= (if (type == C.TRACK_TYPE_TEXT) 1 else 0)) "Rien d'autre n'est proposé ici." else null,
                actions = options.ifEmpty { listOf(SheetAction("Fermer", Icons.Close) { }) },
                onDismiss = close,
            )
        }
        "speed" -> ActionSheet(
            title = "Vitesse de lecture",
            actions = listOf(0.75f, 1f, 1.25f, 1.5f, 2f).map { v ->
                SheetAction(if (v == 1f) "Normale" else "× ${"$v".replace('.', ',')}", checked = player.playbackParameters.speed == v) {
                    player.setPlaybackSpeed(v)
                }
            },
            onDismiss = close,
        )
        "sleep" -> ActionSheet(
            title = "Minuterie de veille",
            subtitle = sleepAt?.let { "Arrêt prévu à ${hhmm(it / 1000)}" },
            actions = listOf(30, 60, 90, 120).map { m -> SheetAction("$m minutes", Icons.Sleep) { vm.setSleepTimer(m) } } +
                SheetAction("Désactiver", Icons.Close) { vm.setSleepTimer(null) },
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
private fun trackOptions(player: ExoPlayer, type: Int): List<SheetAction> {
    val out = ArrayList<SheetAction>()
    if (type == C.TRACK_TYPE_TEXT) out += SheetAction("Désactivés", checked = currentTrack(player, type) == null) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).setPreferredTextLanguage(null).build()
    }
    for (g in player.currentTracks.groups) {
        if (g.type != type) continue
        for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            out += SheetAction(trackLabel(f, i), checked = g.isTrackSelected(i)) {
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

private val BottomFade = Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color(0xD90B0F14), 1f to Color(0xF70B0F14))

@Composable
private fun InfoBar(vm: AppViewModel, channel: LiveChannel) {
    val epg by vm.epg.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val now = rememberNow()
    val list = remember(channel, full, epg[channel.id], now) { vm.programsFor(channel).filter { it.end > now }.take(2) }
    val cur = list.firstOrNull()
    Column(
        Modifier.fillMaxWidth().background(BottomFade).padding(start = EdgeH, end = EdgeH, top = 72.dp, bottom = EdgeV),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(channel.logo, channel.name, 124.dp, 72.dp)
            Column(Modifier.weight(1f).padding(horizontal = 24.dp)) {
                Text("${if (channel.number > 0) "${channel.number}  " else ""}${channel.name}", color = Accent,
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(cur?.title ?: "Pas de guide pour cette chaîne", style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (cur != null) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(hhmm(cur.start), style = MaterialTheme.typography.bodySmall)
                    ProgressLine(cur.progress(now), Modifier.width(300.dp))
                    Text(hhmm(cur.end), style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(rememberClock(), style = MaterialTheme.typography.headlineMedium)
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(list.getOrNull(1)?.let { "Ensuite, à ${hhmm(it.start)} : ${it.title}" }.orEmpty(), color = Muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            KeyHint("OK", "chaînes")
            KeyHint("OK long", "options")
            KeyHint(Icons.Rewind, effect = "chaîne d'avant")
        }
    }
}

/** Liste des chaînes par-dessus l'image. ◀ ouvre les catégories, sans quitter la chaîne en cours. */
@Composable
private fun ChannelOverlay(
    vm: AppViewModel,
    zapping: List<LiveChannel>,
    playing: LiveChannel,
    onOptions: () -> Unit,
    onPick: (List<LiveChannel>, LiveChannel) -> Unit,
) {
    val epg by vm.epg.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val cats by vm.liveCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedLiveCategory.collectAsStateWithLifecycle()
    val hasForYou by vm.hasForYou.collectAsStateWithLifecycle()
    val inCategory by vm.channels.collectAsStateWithLifecycle()
    var browsing by remember { mutableStateOf(false) }  // une catégorie a été choisie ici
    var showCats by remember { mutableStateOf(false) }
    val list = if (browsing) inCategory else zapping
    val now = rememberNow()

    Row(
        Modifier.fillMaxHeight().background(OverVideo).onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (ev.key) {
                Key.DirectionLeft -> { showCats = true; true }
                Key.DirectionRight -> { if (showCats) showCats = false else onOptions(); true }
                Key.Menu -> { onOptions(); true }
                else -> false
            }
        },
    ) {
        Column(Modifier.width(456.dp).padding(start = EdgeH - 12.dp, end = 16.dp, top = EdgeV)) {
            if (showCats) {
                val rows = remember(cats, hasForYou) {
                    buildList<Triple<String?, String, Category?>> {
                        if (hasForYou) add(Triple(FOR_YOU, "Pour vous", null))
                        add(Triple(FAVORITES, "Favoris", null)); add(Triple(null, "Toutes les chaînes", null))
                        cats.forEach { add(Triple(it.id, it.name, it)) }
                    }
                }
                val start = rows.indexOfFirst { it.first == sel }.coerceAtLeast(0)
                val req = remember { FocusRequester() }
                LaunchedEffect(Unit) { withFrameNanos { }; runCatching { req.requestFocus() } }
                Text("Catégories", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp, bottom = 10.dp))
                LazyColumn(Modifier.weight(1f), state = rememberLazyListState((start - 4).coerceAtLeast(0)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(rows, key = { _, r -> r.first ?: "__toutes__" }) { i, (id, name, cat) ->
                        val locked = cat != null && vm.isLocked("live", cat)
                        CanapeListItem(
                            selected = id == sel,
                            onClick = { vm.withPin("live", cat) { vm.selectedLiveCategory.value = id; browsing = true; showCats = false } },
                            modifier = if (i == start) Modifier.focusRequester(req) else Modifier,
                            headline = { Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailing = if (locked) ({ Icon(Icons.Lock, "Verrouillée", Modifier.size(18.dp)) }) else null,
                        )
                    }
                }
                Hints { KeyHint("OK", "voir les chaînes") }
            } else {
                val title = when {
                    !browsing && list !== inCategory -> "Chaînes"
                    sel == null -> "Toutes les chaînes"; sel == FAVORITES -> "Favoris"; sel == FOR_YOU -> "Pour vous"
                    else -> cats.firstOrNull { it.id == sel }?.name ?: "Chaînes"
                }
                Row(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(rememberClock(), style = MaterialTheme.typography.titleMedium)
                }
                if (list.isEmpty()) {
                    // Rien à survoler : la zone garde le focus pour que gauche et retour marchent encore.
                    val empty = remember { FocusRequester() }
                    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { empty.requestFocus() } }
                    Box(Modifier.weight(1f).focusRequester(empty).focusable()) { CenteredMessage("Aucune chaîne ici", "Gauche : choisir une autre catégorie.") }
                } else androidx.compose.runtime.key(list) {
                    val start = remember { list.indexOfFirst { it.id == playing.id }.coerceAtLeast(0) }
                    val state = rememberLazyListState((start - 3).coerceAtLeast(0))
                    val jump = remember { FocusJump(start) }
                    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { jump.requester.requestFocus() } }
                    JumpEffect(jump) { state.scrollToItem((it - 1).coerceAtLeast(0)) }
                    LazyColumn(
                        Modifier.weight(1f).pageKeys { d -> jump.target = (jump.current + d * 7).coerceIn(0, list.lastIndex) },
                        state = state, verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        itemsIndexed(list, key = { _, ch -> ch.id }) { i, ch ->
                            val prog = remember(full, epg[ch.id], now) { vm.programsFor(ch).firstOrNull { now in it.start until it.end } }
                            CanapeListItem(
                                selected = ch.id == playing.id,
                                onClick = { onPick(list, ch) },
                                modifier = Modifier.jumpTarget(jump, i).onFocusChanged {
                                    if (it.isFocused) { if (jump.target < 0) jump.current = i; vm.requestEpgSoon(ch) }
                                },
                                leading = { ChannelLogo(ch.logo, ch.name, 60.dp, 36.dp) },
                                headline = {
                                    Text("${if (ch.number > 0) "${ch.number}  " else ""}${ch.name}", maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                },
                                supporting = if (prog != null) ({
                                    SubText(prog.title)
                                    ProgressLine(prog.progress(now), Modifier.padding(top = 3.dp), height = 3.dp)
                                }) else null,
                                minHeight = 50.dp,
                            )
                        }
                    }
                }
                Hints { KeyHint(Icons.Left, effect = "catégories"); KeyHint(Icons.Right, effect = "options"); KeyHint("OK", "regarder") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Lecteur films, épisodes et replays : reprise automatique, sauvegarde de la position toutes les 10 s
 * et enchaînement de l'épisode suivant.
 *  OK ou ⏯ : pause   ◀ / ▶ ou ⏪ / ⏩ : ∓ 10 s, plus vite si on reste appuyé
 *  ▲ / ▼ : commandes (audio, sous-titres, vitesse, épisode suivant)   Retour : masque les commandes, puis quitte
 */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(vm: AppViewModel, item: Playable) {
    val error by vm.playerManager.error.collectAsStateWithLifecycle()
    val ended by vm.playerManager.ended.collectAsStateWithLifecycle()
    val buffering by vm.playerManager.buffering.collectAsStateWithLifecycle()
    var toast by remember(item.key) { mutableStateOf<String?>(null) }
    val player = vm.playerManager.player
    var bar by remember(item.key) { mutableStateOf(true) }        // titre et avancement visibles
    var buttons by remember(item.key) { mutableStateOf(false) }   // rangée de commandes, avec le focus
    var tick by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(true) }
    var position by remember(item.key) { mutableLongStateOf(0L) }
    var duration by remember(item.key) { mutableLongStateOf(0L) }
    val root = remember { FocusRequester() }
    val playButton = remember { FocusRequester() }
    val next = remember(item.key) { vm.nextEpisode(item) }

    fun save() { if (player.duration > 0) vm.saveProgress(item, player.currentPosition, player.duration) }
    fun refresh() { position = player.currentPosition; duration = player.duration.coerceAtLeast(0); playing = player.playWhenReady }
    fun wake() { bar = true; tick++ }
    fun toggle() { player.playWhenReady = !player.playWhenReady; refresh(); wake() }
    fun seek(direction: Int, repeat: Int) {
        wake()
        if (!player.isCurrentMediaItemSeekable) { toast = "Avance rapide impossible sur ce flux"; return }
        val step = when { repeat > 25 -> 60_000L; repeat > 8 -> 30_000L; else -> 10_000L }
        val max = if (player.duration > 0) (player.duration - 5_000).coerceAtLeast(0) else Long.MAX_VALUE
        player.seekTo((player.currentPosition + direction * step).coerceIn(0, max))
        refresh()
    }

    LaunchedEffect(item.key) {
        vm.resumePositionFor(item.key)?.takeIf { item.resumable && it.isResumable }?.let {
            toast = "Reprise à ${formatDuration(it.positionMs)}"
        }
        while (true) { delay(10_000); save() }
    }
    LaunchedEffect(item.key) { while (true) { refresh(); delay(500) } }
    LaunchedEffect(toast) { if (toast != null) { delay(3_000); toast = null } }
    // Les commandes s'effacent après 5 s sans appui ; elles restent en pause ou quand un panneau est ouvert.
    LaunchedEffect(tick, playing, sheet) {
        if (!playing || sheet != null) return@LaunchedEffect
        delay(5_000); bar = false; buttons = false
    }
    LaunchedEffect(buttons, sheet) {
        if (sheet != null) return@LaunchedEffect
        withFrameNanos { }
        runCatching { (if (buttons) playButton else root).requestFocus() }
    }
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        if (item.resumable) vm.saveProgress(item, player.duration, player.duration)
        val following = vm.nextEpisode(item)
        if (following != null) {
            toast = "Épisode suivant…"
            delay(2_000)
            vm.playEpisode(following.first, following.second)
        } else {
            vm.closePlayer(item)
        }
    }
    // Le même lecteur sert au direct : la vitesse redevient normale en sortant.
    DisposableEffect(Unit) { onDispose { player.setPlaybackSpeed(1f) } }
    BackHandler { if (buttons) { buttons = false; bar = false } else { save(); vm.closePlayer(item) } }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                tick++
                val repeat = ev.nativeKeyEvent.repeatCount
                when (ev.key) {
                    Key.MediaPlayPause -> { if (repeat == 0) toggle(); true }
                    Key.MediaPlay -> { player.playWhenReady = true; refresh(); wake(); true }
                    Key.MediaPause -> { player.playWhenReady = false; refresh(); wake(); true }
                    Key.MediaRewind -> { seek(-1, repeat); true }
                    Key.MediaFastForward -> { seek(+1, repeat); true }
                    else -> false
                }
            }
            .focusRequester(root).focusable()
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown || buttons) return@onKeyEvent false
                val repeat = ev.nativeKeyEvent.repeatCount
                when (ev.key) {
                    Key.DirectionCenter, Key.Enter -> { if (repeat == 0) toggle(); true }
                    Key.DirectionLeft -> { seek(-1, repeat); true }
                    Key.DirectionRight -> { seek(+1, repeat); true }
                    Key.DirectionUp, Key.DirectionDown, Key.Menu -> { wake(); buttons = true; true }
                    else -> false
                }
            },
    ) {
        VideoSurface(vm)
        if (buffering && error == null) Pill("Chargement…", Modifier.align(Alignment.Center))
        toast?.let { Pill(it, Modifier.align(Alignment.TopCenter).padding(top = 32.dp)) }
        error?.let { PlaybackError(it, "${item.title}\nRetour : revenir à la liste.") }

        AnimatedVisibility(bar || buttons, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(Modifier.fillMaxWidth().background(BottomFade).padding(start = EdgeH, end = EdgeH, top = 72.dp, bottom = EdgeV)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!playing) Icon(Icons.Pause, "En pause", Modifier.padding(end = 12.dp).size(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        item.subtitle?.let { Text(it, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
                    }
                    if (duration > 0) Text("Fin à ${hhmm((System.currentTimeMillis() + duration - position) / 1000)}",
                        color = Muted, style = MaterialTheme.typography.bodyMedium)
                }
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(clockTime(position), style = MaterialTheme.typography.labelLarge)
                    ProgressLine(if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f, Modifier.weight(1f), height = 6.dp)
                    if (duration > 0) Text(clockTime(duration), style = MaterialTheme.typography.labelLarge)
                }
                if (buttons) Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RoundButton(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause" else "Lecture", Modifier.focusRequester(playButton)) { toggle() }
                    RoundButton(Icons.Back10, "Reculer de 10 secondes") { seek(-1, 0) }
                    RoundButton(Icons.Forward10, "Avancer de 10 secondes") { seek(+1, 0) }
                    Spacer(Modifier.weight(1f))
                    TvButton("Audio", icon = Icons.Audio) { sheet = "audio" }
                    TvButton("Sous-titres", icon = Icons.Subtitles) { sheet = "text" }
                    TvButton("Vitesse", icon = Icons.Speed) { sheet = "speed" }
                    TvButton("Veille", icon = Icons.Sleep) { sheet = "sleep" }
                    if (next != null) TvButton("Épisode suivant", icon = Icons.Next) { save(); vm.playEpisode(next.first, next.second) }
                } else Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    KeyHint("OK", if (playing) "pause" else "lecture")
                    KeyHint(Icons.Left, Icons.Right, effect = "10 secondes")
                    KeyHint(Icons.Down, effect = "audio, sous-titres et plus")
                }
            }
        }
    }
    sheet?.let { TrackOrSleepSheet(vm, it) { sheet = null; tick++ } }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(onClick, modifier.size(46.dp, 38.dp), radius = 19.dp, container = PanelHigh) {
        Icon(icon, label, Modifier.align(Alignment.Center).size(24.dp))
    }
}

/** 1:23:45 ou 23:45 */
private fun clockTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Durée restante, sans les secondes : « 1 h 05 », « 27 min ». */
fun formatRemaining(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(1)
    return if (min >= 60) "%d h %02d".format(min / 60, min % 60) else "$min min"
}

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
    return if (h > 0) "%d h %02d".format(h, m) else "%d min %02d".format(m, s)
}
