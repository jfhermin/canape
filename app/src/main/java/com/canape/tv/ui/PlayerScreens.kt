package com.canape.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.data.VodItem
import kotlinx.coroutines.delay

/** Lecteur direct : ▲/▼ ou CH+/CH- pour zapper, OK pour les infos, Menu pour basculer TS/HLS. */
@Composable
fun LivePlayerScreen(vm: AppViewModel, startIndex: Int) {
    val channels = remember { vm.channels.value }
    if (channels.isEmpty()) {
        LaunchedEffect(Unit) { vm.backToHome() }
        return
    }
    var index by remember { mutableIntStateOf(startIndex.coerceIn(0, channels.lastIndex)) }
    var showInfo by remember { mutableStateOf(true) }
    var infoTick by remember { mutableIntStateOf(0) }
    var toast by remember { mutableStateOf<String?>(null) }
    val epg by vm.epg.collectAsStateWithLifecycle()
    val error by vm.playerManager.error.collectAsStateWithLifecycle()
    val buffering by vm.playerManager.buffering.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val channel = channels[index]

    LaunchedEffect(index) {
        vm.playLive(channel)
        vm.requestEpg(channel)
        // Pré-charge le guide des voisines pour un bandeau instantané au zapping.
        channels.getOrNull(index + 1)?.let(vm::requestEpg)
        channels.getOrNull(index - 1)?.let(vm::requestEpg)
        showInfo = true; infoTick++
    }
    LaunchedEffect(infoTick) { delay(4_000); showInfo = false }
    LaunchedEffect(toast) { if (toast != null) { delay(2_000); toast = null } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler { vm.backToHome() }

    fun zap(delta: Int) { index = (index + delta).mod(channels.size) }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focus).focusable()
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (ev.key) {
                    Key.DirectionUp, Key.ChannelUp -> { zap(-1); true }
                    Key.DirectionDown, Key.ChannelDown -> { zap(+1); true }
                    Key.DirectionCenter, Key.Enter -> { showInfo = !showInfo; if (showInfo) infoTick++; true }
                    Key.Menu -> {
                        val f = vm.toggleLiveFormat()
                        toast = "Format du flux : ${f.uppercase()}"
                        vm.playLive(channel); true
                    }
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
                    player = vm.playerManager.player
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (buffering) Text("Chargement…", modifier = Modifier.align(Alignment.Center))
        error?.let {
            Text("$it\nAppuyez sur Menu pour essayer l'autre format (TS/HLS).",
                color = Color(0xFFFF6B6B), modifier = Modifier.align(Alignment.Center))
        }
        toast?.let { Text(it, modifier = Modifier.align(Alignment.TopCenter).padding(24.dp)) }

        if (showInfo) {
            val now = System.currentTimeMillis() / 1000
            val list = epg[channel.id].orEmpty().filter { it.end > now }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                    .padding(horizontal = 48.dp, vertical = 32.dp),
            ) {
                Text("${channel.number}  ${channel.name}", style = MaterialTheme.typography.headlineSmall)
                list.getOrNull(0)?.let { cur ->
                    Text("${hhmm(cur.start)}–${hhmm(cur.end)}  ${cur.title}", style = MaterialTheme.typography.titleMedium)
                    Box(Modifier.padding(vertical = 6.dp).fillMaxWidth(0.5f).height(4.dp).background(Color(0x33FFFFFF))) {
                        Box(Modifier.fillMaxWidth(cur.progress(now)).height(4.dp).background(Accent))
                    }
                    if (cur.description.isNotBlank()) Text(cur.description, maxLines = 2, color = Muted)
                }
                list.getOrNull(1)?.let { ProgramLine("Ensuite", it) }
            }
        }
    }
}

/** Lecteur films : contrôles Media3 standards (lecture/pause, avance, recul). */
@Composable
fun VodPlayerScreen(vm: AppViewModel, item: VodItem) {
    val error by vm.playerManager.error.collectAsStateWithLifecycle()
    BackHandler { vm.backToHome() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = true
                    keepScreenOn = true
                    player = vm.playerManager.player
                    requestFocus()
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        error?.let { Text(it, color = Color(0xFFFF6B6B), modifier = Modifier.align(Alignment.Center)) }
    }
}
