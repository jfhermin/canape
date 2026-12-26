package com.canape.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel

private const val COLUMNS = 5

@Composable
fun MoviesSection(vm: AppViewModel, modifier: Modifier) {
    val cats by vm.vodCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedVodCategory.collectAsStateWithLifecycle()
    val items by vm.vod.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val byKey = remember(progress) { progress.associateBy { it.key } }

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        CategoryColumn(vm, "vod", "Films", cats, sel, showResume = progress.any { it.key.startsWith("movie:") && it.isResumable }) {
            vm.selectedVodCategory.value = it
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val shownFor = remember(items) { sel }
            key(shownFor) {
                PosterGrid(vm, "vod", items, { it.id }, if (items.size > 1) "${items.size} films" else "${items.size} film",
                    empty = if (loading) "Chargement des films…" else "Aucun film dans cette catégorie",
                    poster = { PosterData(it.id, it.name, it.poster, it.rating?.let { r -> "Note $r" }, byKey["movie:${it.id}"]?.fraction) },
                    onClick = vm::openVod)
            }
        }
    }
}

@Composable
fun SeriesSection(vm: AppViewModel, modifier: Modifier) {
    val cats by vm.seriesCategories.collectAsStateWithLifecycle()
    val sel by vm.selectedSeriesCategory.collectAsStateWithLifecycle()
    val items by vm.series.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        CategoryColumn(vm, "series", "Séries", cats, sel, showResume = progress.any { it.seriesId != null }) {
            vm.selectedSeriesCategory.value = it
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val shownFor = remember(items) { sel }
            key(shownFor) {
                PosterGrid(vm, "series", items, { it.id }, if (items.size > 1) "${items.size} séries" else "${items.size} série",
                    empty = if (loading) "Chargement des séries…" else "Aucune série dans cette catégorie",
                    poster = { PosterData(it.id, it.name, it.cover, it.year, null, it.rating?.let { r -> "Note $r" }) },
                    onClick = vm::openSeries)
            }
        }
    }
}

data class PosterData(val id: Int, val name: String, val image: String?, val caption: String?, val progress: Float?,
    val detail: String? = null)

/** Grille d'affiches ; [poster] n'est appelé que pour les affiches à l'écran. Le titre complet de l'affiche survolée est toujours écrit en haut. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun <T> PosterGrid(
    vm: AppViewModel, kind: String, items: List<T>, id: (T) -> Int, count: String, empty: String,
    poster: (T) -> PosterData, onClick: (T) -> Unit,
) {
    if (items.isEmpty()) { CenteredMessage(empty); return }
    // Au retour d'une lecture, la grille se rouvre sur la même affiche.
    val start = remember { (vm.lastPoster[kind]?.let { last -> items.indexOfFirst { id(it) == last } } ?: 0).coerceAtLeast(0) }
    val state = rememberLazyGridState(start / COLUMNS * COLUMNS)
    val jump = remember { FocusJump(start) }
    var focused by remember { mutableStateOf<PosterData?>(null) }
    TakeFocus(vm, jump.requester)
    JumpEffect(jump) { state.scrollToItem(it / COLUMNS * COLUMNS) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(focused?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                focused?.let { f -> (f.detail ?: f.caption)?.let { Text(it, maxLines = 1, style = MaterialTheme.typography.bodyMedium) } }
            }
            Text(count, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp))
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(COLUMNS),
            state = state,
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.weight(1f)
                .pageKeys { dir -> jump.target = (jump.current + dir * COLUMNS * 2).coerceIn(0, items.lastIndex) }
                .focusProperties {
                    enter = {
                        if (state.layoutInfo.visibleItemsInfo.any { it.index == jump.current }) jump.requester else FocusRequester.Default
                    }
                }
                .focusGroup(),
        ) {
            itemsIndexed(items, key = { _, it -> id(it) }) { i, item ->
                val data = poster(item)
                PosterCard(data, Modifier.fillMaxWidth().jumpTarget(jump, i).onFocusChanged {
                    if (it.isFocused) {
                        if (jump.target < 0) jump.current = i
                        focused = data; vm.lastPoster[kind] = data.id
                    }
                }) { onClick(item) }
            }
        }
    }
}

private val tmdbSize = Regex("(image\\.tmdb\\.org/t/p/)[^/]+/")

/** Les affiches de TMDB existent en petit : à cette taille d'écran, inutile de télécharger les grandes. */
internal fun smallPoster(url: String): String =
    if ("image.tmdb.org/t/p/" in url) url.replace(tmdbSize, "$1w342/") else url

/** Affiche avec son titre dessous : une jaquette seule est souvent illisible de loin. */
@Composable
fun PosterCard(item: PosterData, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column {
        FocusCard(onClick, modifier.aspectRatio(2f / 3f)) {
            Text(item.name, color = Muted, maxLines = 4, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            if (item.image != null) AsyncImage(model = remember(item.image) { smallPoster(item.image) }, contentDescription = item.name,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            item.progress?.takeIf { it > 0.01f }?.let { p ->
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.75f to Color.Transparent, 1f to Color(0xCC000000))))
                ProgressLine(p, Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
        }
        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 7.dp))
        item.caption?.let { SubText(it) }
    }
}
