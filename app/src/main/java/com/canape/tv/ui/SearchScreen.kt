package com.canape.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel

/** Recherche globale : chaînes, émissions du guide, films et séries, sans tenir compte des accents. */
@Composable
fun SearchSection(vm: AppViewModel) {
    val query by vm.searchQuery.collectAsStateWithLifecycle()
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val list = remember { FocusRequester() }
    // Au retour d'une lecture, on revient aux résultats sans rouvrir le clavier.
    TakeFocus(vm, if (results.isEmpty) field else list, ready = query.trim().length < 2 || !results.isEmpty)
    val now = rememberNow()
    val reminders = remember(prefs.reminders) { prefs.reminders.map { "${it.channelId}@${it.start}" }.toSet() }
    fun opened(action: () -> Unit): () -> Unit = { vm.rememberSearch(); action() }

    Column(Modifier.fillMaxSize().padding(top = EdgeV)) {
        OutlinedTextField(
            value = query,
            onValueChange = vm::search,
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium,
            leadingIcon = { Icon(Icons.Search, null, Modifier.size(22.dp), tint = Muted) },
            placeholder = { androidx.compose.material3.Text("Chaîne, film, série ou émission") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { focus.moveFocus(FocusDirection.Down) }),
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = TextMain, unfocusedTextColor = TextMain, cursorColor = Accent,
                focusedBorderColor = Focus, unfocusedBorderColor = PanelHigh,
                focusedContainerColor = Panel, unfocusedContainerColor = Panel,
                focusedPlaceholderColor = Muted, unfocusedPlaceholderColor = Muted,
            ),
            modifier = Modifier.padding(end = EdgeH).fillMaxWidth().focusRequester(field).onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) focus.moveFocus(FocusDirection.Down) else false
            },
        )
        when {
            query.trim().length < 2 -> LazyColumn(Modifier.fillMaxSize().padding(top = 18.dp, end = EdgeH), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (prefs.recentSearches.isEmpty()) item {
                    Text("Deux lettres suffisent. Les accents ne comptent pas, et les émissions à venir du guide sont trouvées aussi.",
                        color = Muted, modifier = Modifier.padding(start = 12.dp))
                } else {
                    item { SectionTitle("Recherches récentes") }
                    items(prefs.recentSearches) { q ->
                        CanapeListItem(false, { vm.search(q) }, { Text(q, style = MaterialTheme.typography.titleSmall) },
                            leading = { Icon(Icons.Replay, null, Modifier.size(20.dp)) })
                    }
                    item {
                        CanapeListItem(false, { vm.clearRecentSearches() }, { Text("Effacer l'historique", style = MaterialTheme.typography.titleSmall) },
                            leading = { Icon(Icons.Delete, null, Modifier.size(20.dp)) })
                    }
                }
            }
            results.isEmpty -> CenteredMessage("Aucun résultat pour « ${query.trim()} »", "Essayez un seul mot, ou le nom de la chaîne.")
            else -> LazyColumn(Modifier.fillMaxSize().focusRequester(list).focusGroup(), contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                row("Chaînes", results.channels, { it.id }) { ch ->
                    // Guide demandé dès que la carte apparaît, pour savoir ce qui passe avant d'ouvrir.
                    LaunchedEffect(ch.id) { vm.requestEpg(ch) }
                    val e = remember(full, epg[ch.id], now) { vm.programsFor(ch).firstOrNull { now in it.start until it.end } }
                    ChannelCard(ch, e, now, onClick = opened { vm.watchChannel(ch) })
                }
                row("Films", results.movies, { it.id }) { m ->
                    Box(Modifier.width(112.dp)) {
                        PosterCard(PosterData(m.id, m.name, m.poster, null, null), Modifier.fillMaxWidth(), opened { vm.openVod(m) })
                    }
                }
                row("Séries", results.series, { it.id }) { s ->
                    Box(Modifier.width(112.dp)) {
                        PosterCard(PosterData(s.id, s.name, s.cover, s.year, null), Modifier.fillMaxWidth(), opened { vm.openSeries(s) })
                    }
                }
                if (results.programs.isNotEmpty()) {
                    item { Text("Dans le guide", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp)) }
                    items(results.programs, key = { "p${it.first.id}-${it.second.start}" }) { (ch, e) ->
                        val live = e.start <= now
                        val has = "${ch.id}@${e.start}" in reminders
                        CanapeListItem(has, opened { if (live) vm.watchChannel(ch) else vm.toggleReminder(ch, e) },
                            modifier = Modifier.padding(end = EdgeH),
                            headline = { Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
                            supporting = { SubText("${ch.name}  ·  ${if (live) "en cours" else "${dayName(e.start)} ${hhmm(e.start)}"}") },
                            leading = { ChannelLogo(ch.logo, ch.name, 54.dp, 32.dp) },
                            trailing = {
                                Icon(if (live) Icons.Play else if (has) Icons.BellOn else Icons.Bell,
                                    if (live) "Regarder" else if (has) "Rappel posé" else "OK pour un rappel", Modifier.size(20.dp))
                            })
                    }
                }
            }
        }
    }
}

private fun <T> LazyListScope.row(title: String, list: List<T>, id: (T) -> Any, card: @Composable (T) -> Unit) {
    if (list.isEmpty()) return
    item(key = title) {
        Column(Modifier.padding(bottom = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(start = 4.dp, end = EdgeH, top = 4.dp, bottom = 4.dp)) {
                items(list, key = { id(it) }) { card(it) }
            }
        }
    }
}
