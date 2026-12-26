package com.canape.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.key
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.tv.material3.Icon
import com.canape.tv.data.Episode
import com.canape.tv.data.WatchProgress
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel
import com.canape.tv.data.Series

/** Fiche d'une série : affiche, résumé, saisons et épisodes avec leur progression. */
@OptIn(ExperimentalComposeUiApi::class)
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

    val seasonReq = remember { FocusRequester() }

    Box(Modifier.fillMaxSize()) {
        // L'affiche, agrandie et très assombrie, donne la couleur de l'écran.
        AsyncImage(series.cover, null, contentScale = ContentScale.Crop, alpha = 0.16f, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 1f to Night)))
        Row(Modifier.fillMaxSize().padding(start = EdgeH, end = EdgeH, top = EdgeV + 6.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.width(250.dp)) {
                Box(Modifier.width(150.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(PanelHigh)) {
                    AsyncImage(series.cover, series.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Text(series.name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 14.dp))
                Text(listOfNotNull(series.year, series.rating?.let { "Note $it" }).joinToString("  ·  "),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
                if (series.plot.isNotBlank()) {
                    Text(series.plot, color = Muted, maxLines = 7, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    info == null && error == null -> CenteredMessage("Chargement des épisodes…")
                    seasons.isEmpty() -> CenteredMessage(error ?: "Aucun épisode disponible.")
                    else -> {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            // En remontant des épisodes, on retrouve la saison ouverte.
                            modifier = Modifier.focusProperties { enter = { seasonReq } }.focusGroup(),
                            state = rememberLazyListState(startSeason),
                        ) {
                            items(seasons.size) { i ->
                                TvButton(
                                    "Saison ${seasons[i].first}", selected = i == seasonIndex,
                                    modifier = (if (i == seasonIndex) Modifier.focusRequester(seasonReq) else Modifier)
                                        .onFocusChanged { if (it.isFocused) seasonIndex = i },
                                ) { seasonIndex = i }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        val episodes = seasons.getOrNull(seasonIndex)?.second.orEmpty()
                        val resumeIndex = episodes.indexOfFirst { "episode:${it.id}" == lastWatched?.key }.coerceAtLeast(0)
                        key(seasonIndex) {
                            LazyColumn(state = rememberLazyListState((resumeIndex - 2).coerceAtLeast(0)),
                                contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                itemsIndexed(episodes, key = { _, ep -> ep.id }) { i, ep ->
                                    val p = byKey["episode:${ep.id}"]
                                    EpisodeRow(ep, p, last = "episode:${ep.id}" == lastWatched?.key,
                                        modifier = if (i == resumeIndex) Modifier.focusRequester(resumeReq) else Modifier) {
                                        vm.playEpisode(series, ep)
                                    }
                                }
                            }
                        }
                        LaunchedEffect(series.id, seasons.size) { withFrameNanos { }; runCatching { resumeReq.requestFocus() } }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(ep: Episode, p: WatchProgress?, last: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val seen = p != null && !p.isResumable && p.fraction > 0.9f
    CanapeListItem(
        selected = last,
        onClick = onClick,
        modifier = modifier,
        minHeight = 48.dp,
        leading = { Text("${ep.number}", modifier = Modifier.width(26.dp), style = MaterialTheme.typography.titleMedium) },
        headline = {
            Text(ep.title.ifBlank { "Épisode ${ep.number}" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
        },
        supporting = {
            val meta = listOfNotNull(
                if (ep.durationSec > 0) "${ep.durationSec / 60} min" else null,
                if (p?.isResumable == true) "il reste ${formatRemaining(p.durationMs - p.positionMs)}" else null,
            ).joinToString("  ·  ")
            if (meta.isNotEmpty()) SubText(meta)
            if (p?.isResumable == true) ProgressLine(p.fraction, Modifier.padding(top = 4.dp).width(240.dp), height = 3.dp)
        },
        trailing = {
            if (seen) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SubText("Vu"); Icon(Icons.Check, null, Modifier.size(18.dp))
            } else Icon(Icons.Play, null, Modifier.size(20.dp))
        },
    )
}
