package com.canape.tv.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel

/** Recherche globale : chaînes, émissions du guide, films et séries, sans tenir compte des accents. */
@Composable
fun RowScope.SearchSection(vm: AppViewModel) {
    val query by vm.searchQuery.collectAsStateWithLifecycle()
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    val now = System.currentTimeMillis() / 1000

    Column(Modifier.weight(1f).fillMaxHeight()) {
        OutlinedTextField(
            value = query,
            onValueChange = vm::search,
            singleLine = true,
            placeholder = { androidx.compose.material3.Text("Chaîne, film, série ou émission…") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { focus.moveFocus(FocusDirection.Down) }),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = TextMain, unfocusedTextColor = TextMain, cursorColor = Accent,
                focusedBorderColor = Accent, unfocusedBorderColor = PanelHigh,
                focusedContainerColor = Panel, unfocusedContainerColor = Panel,
                focusedPlaceholderColor = Muted, unfocusedPlaceholderColor = Muted,
            ),
            modifier = Modifier.width(560.dp).focusRequester(field).onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) focus.moveFocus(FocusDirection.Down) else false
            },
        )
        Spacer(Modifier.height(12.dp))
        when {
            query.trim().length < 2 -> CenteredMessage("Tapez au moins 2 lettres",
                "Astuce : la recherche ignore les accents et trouve aussi les émissions à venir du guide.")
            results.isEmpty -> CenteredMessage("Aucun résultat pour « ${query.trim()} »")
            else -> LazyColumn(Modifier.fillMaxWidth()) {
                if (results.channels.isNotEmpty()) {
                    item { SectionTitle("Chaînes", Modifier.padding(top = 8.dp)) }
                    items(results.channels, key = { "c${it.id}" }) { ch ->
                        CanapeListItem(false, { vm.watchChannel(ch) },
                            headline = { Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leading = { ChannelLogo(ch.logo, ch.name, 52.dp, 34.dp) })
                    }
                }
                if (results.programs.isNotEmpty()) {
                    item { SectionTitle("Émissions", Modifier.padding(top = 16.dp)) }
                    items(results.programs, key = { "p${it.first.id}-${it.second.start}" }) { (ch, e) ->
                        val live = e.start <= now
                        CanapeListItem(false, { if (live) vm.watchChannel(ch) },
                            headline = { Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supporting = {
                                Text("${ch.name} · ${if (live) "en cours" else "${hhmm(e.start)}"}", maxLines = 1)
                            },
                            leading = { ChannelLogo(ch.logo, ch.name, 52.dp, 34.dp) })
                    }
                }
                if (results.movies.isNotEmpty()) {
                    item { SectionTitle("Films", Modifier.padding(top = 16.dp)) }
                    items(results.movies, key = { "m${it.id}" }) { m ->
                        CanapeListItem(false, { vm.openVod(m) },
                            headline = { Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leading = { Thumb(m.poster) })
                    }
                }
                if (results.series.isNotEmpty()) {
                    item { SectionTitle("Séries", Modifier.padding(top = 16.dp)) }
                    items(results.series, key = { "s${it.id}" }) { s ->
                        CanapeListItem(false, { vm.openSeries(s) },
                            headline = { Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supporting = if (s.year != null) ({ Text(s.year) }) else null,
                            leading = { Thumb(s.cover) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Thumb(url: String?) {
    AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.size(34.dp, 50.dp))
}
