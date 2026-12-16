package com.canape.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel
import com.canape.tv.data.Series

/** Fiche d'une série : affiche, résumé, saisons et épisodes avec leur progression. */
@Composable
fun SeriesDetailScreen(vm: AppViewModel, series: Series) {
    val info by vm.seriesInfo.collectAsStateWithLifecycle()
    val error by vm.seriesInfoError.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val byKey = remember(progress) { progress.associateBy { it.key } }
    BackHandler { vm.backFromSeries() }

    // Saison de départ : celle du dernier épisode regardé.
    val seasons = info?.seasons.orEmpty()
    val lastWatched = progress.firstOrNull { it.seriesId == series.id }
    val startSeason = remember(seasons, lastWatched?.key) {
        seasons.indexOfFirst { (_, eps) -> eps.any { "episode:${it.id}" == lastWatched?.key } }.coerceAtLeast(0)
    }
    var seasonIndex by remember(series.id, startSeason) { mutableIntStateOf(startSeason) }
    val resumeReq = remember { FocusRequester() }

    Row(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 32.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.width(240.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp)).background(PanelHigh)) {
                AsyncImage(series.cover, series.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(12.dp))
            Text(series.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(listOfNotNull(series.year, series.rating?.let { "★ $it" }).joinToString("  "), color = Accent)
            if (series.plot.isNotBlank()) {
                Text(series.plot, color = Muted, maxLines = 7, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            when {
                info == null && error == null -> CenteredMessage("Chargement des épisodes…")
                seasons.isEmpty() -> CenteredMessage(error ?: "Aucun épisode disponible.")
                else -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(seasons.size) { i ->
                            Surface(
                                onClick = { seasonIndex = i },
                                modifier = Modifier.onFocusChanged { if (it.isFocused) seasonIndex = i },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = if (i == seasonIndex) AccentSoft else Color.Transparent,
                                    contentColor = if (i == seasonIndex) Accent else TextMain,
                                    focusedContainerColor = Accent, focusedContentColor = OnAccent,
                                ),
                            ) { Text("Saison ${seasons[i].first}", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    val episodes = seasons.getOrNull(seasonIndex)?.second.orEmpty()
                    val resumeIndex = episodes.indexOfFirst { "episode:${it.id}" == lastWatched?.key }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(episodes, key = { it.id }) { ep ->
                            val p = byKey["episode:${ep.id}"]
                            CanapeListItem(
                                selected = "episode:${ep.id}" == lastWatched?.key,
                                onClick = { vm.playEpisode(series, ep) },
                                modifier = if (ep == episodes.getOrNull(resumeIndex.coerceAtLeast(0))) Modifier.focusRequester(resumeReq) else Modifier,
                                leading = { Text("${ep.number}", modifier = Modifier.width(32.dp), fontWeight = FontWeight.Bold) },
                                headline = { Text(ep.title.ifBlank { "Épisode ${ep.number}" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supporting = {
                                    Column {
                                        val meta = listOfNotNull(
                                            if (ep.durationSec > 0) "${ep.durationSec / 60} min" else null,
                                            when { p == null -> null; !p.isResumable && p.fraction > 0.9f -> "Vu"; p.isResumable -> "Reprendre à ${formatDuration(p.positionMs)}"; else -> null },
                                        ).joinToString(" · ")
                                        if (meta.isNotEmpty()) Text(meta, maxLines = 1)
                                        if (p != null && p.fraction > 0.01f) ProgressLine(p.fraction, Modifier.padding(top = 4.dp).width(240.dp))
                                    }
                                },
                            )
                        }
                    }
                    LaunchedEffect(series.id, seasons.size) { withFrameNanos { }; runCatching { resumeReq.requestFocus() } }
                }
            }
        }
    }
}
