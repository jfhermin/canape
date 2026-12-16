package com.canape.tv.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel
import com.canape.tv.Section
import com.canape.tv.data.Category
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.LiveChannel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormat = SimpleDateFormat("HH:mm", Locale.FRANCE)
fun hhmm(sec: Long): String = timeFormat.format(Date(sec * 1000))

@Composable
fun HomeScreen(vm: AppViewModel) {
    val section by vm.section.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()

    Row(Modifier.fillMaxSize().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Colonne de gauche : sections + catégories
        Column(Modifier.width(280.dp).fillMaxHeight()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.section.value = Section.LIVE }) { Text("TV direct") }
                Button(onClick = { vm.section.value = Section.MOVIES }) { Text("Films") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = { vm.refresh() }) { Text("Actualiser") }
                Button(onClick = { vm.logout() }) { Text("Déconnexion") }
            }
            Box(Modifier.height(12.dp))
            if (section == Section.LIVE) {
                val cats by vm.liveCategories.collectAsStateWithLifecycle()
                val sel by vm.selectedLiveCategory.collectAsStateWithLifecycle()
                CategoryList(cats, sel) { vm.selectedLiveCategory.value = it }
            } else {
                val cats by vm.vodCategories.collectAsStateWithLifecycle()
                val sel by vm.selectedVodCategory.collectAsStateWithLifecycle()
                CategoryList(cats, sel) { vm.selectedVodCategory.value = it }
            }
        }

        Column(Modifier.weight(1f).fillMaxHeight()) {
            loadError?.let { Text(it, color = androidx.compose.ui.graphics.Color(0xFFFF6B6B)) }
            if (section == Section.LIVE) LiveContent(vm) else MoviesContent(vm)
        }
    }
}

@Composable
private fun CategoryList(cats: List<Category>, selected: String?, onSelect: (String?) -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            ListItem(
                selected = selected == null,
                onClick = { onSelect(null) },
                headlineContent = { Text("Toutes") },
            )
        }
        items(cats, key = { it.id }) { cat ->
            ListItem(
                selected = selected == cat.id,
                onClick = { onSelect(cat.id) },
                headlineContent = { Text(cat.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun LiveContent(vm: AppViewModel) {
    val channels by vm.channels.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    var focused by remember { mutableStateOf<LiveChannel?>(null) }
    val now = System.currentTimeMillis() / 1000

    // Bandeau « en cours / à suivre » de la chaîne survolée
    Column(
        Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(12.dp))
            .background(Panel).padding(16.dp),
    ) {
        val ch = focused
        if (ch == null) {
            Text("${channels.size} chaînes", color = Muted)
        } else {
            val list = epg[ch.id].orEmpty().filter { it.end > now }
            Text(ch.name, style = MaterialTheme.typography.titleLarge, maxLines = 1)
            list.getOrNull(0)?.let { ProgramLine("Maintenant", it) }
            list.getOrNull(1)?.let { ProgramLine("Ensuite", it) }
            if (list.isEmpty()) Text("Pas de guide pour cette chaîne", color = Muted)
        }
    }
    Box(Modifier.height(12.dp))

    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(channels, key = { _, ch -> ch.id }) { index, ch ->
            val current = epg[ch.id]?.firstOrNull { now in it.start until it.end }
            ListItem(
                selected = false,
                onClick = { vm.openLive(index) },
                modifier = Modifier.onFocusChanged {
                    if (it.isFocused) { focused = ch; vm.requestEpg(ch) }
                },
                leadingContent = {
                    AsyncImage(
                        model = ch.logo, contentDescription = null,
                        contentScale = ContentScale.Fit, modifier = Modifier.size(56.dp, 36.dp),
                    )
                },
                headlineContent = {
                    Text("${ch.number}  ${ch.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                supportingContent = if (current != null) ({
                    Text("${hhmm(current.start)} ${current.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }) else null,
                trailingContent = if (ch.hasCatchup) ({ Text("⟲", color = Muted) }) else null,
            )
        }
    }
}

@Composable
fun ProgramLine(label: String, e: EpgEntry) {
    Text(
        "$label · ${hhmm(e.start)}–${hhmm(e.end)}  ${e.title}",
        maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted,
    )
}

@Composable
private fun MoviesContent(vm: AppViewModel) {
    val items by vm.vod.collectAsStateWithLifecycle()
    Text("${items.size} films", color = Muted)
    Box(Modifier.height(8.dp))
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        gridItems(items, key = { _, v -> v.id }) { _, item ->
            Card(onClick = { vm.openVod(item) }, modifier = Modifier.width(150.dp)) {
                AsyncImage(
                    model = item.poster, contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                )
                Text(
                    item.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(6.dp).align(Alignment.Start),
                )
            }
        }
    }
}
