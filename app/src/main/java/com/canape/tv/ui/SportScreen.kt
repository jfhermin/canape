package com.canape.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel

/** Tout le sport des prochaines 48 h, lu dans le guide : matchs en direct en cartes, puis à venir par jour. */
@Composable
fun SportSection(vm: AppViewModel) {
    val sport by vm.sport.collectAsStateWithLifecycle()
    val status by vm.guideStatus.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val reminders = remember(prefs.reminders) { prefs.reminders.map { "${it.channelId}@${it.start}" }.toSet() }
    val premium by vm.premium.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    if (!premium) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PremiumCard(vm, "L'onglet Sport", first = first) }
        TakeFocus(vm, first)
        return
    }
    val now = rememberNow()
    val live = remember(sport, now) { sport.filter { it.second.start <= now && it.second.end > now } }
    val next = remember(sport, now) { sport.filter { it.second.start > now } }
    TakeFocus(vm, first, ready = live.isNotEmpty() || next.isNotEmpty())

    Column(Modifier.fillMaxSize().padding(top = EdgeV)) {
        PageTitle("Sport", Modifier.padding(end = EdgeH), detail = "48 prochaines heures")
        if (live.isEmpty() && next.isEmpty()) {
            CenteredMessage(
                status ?: "Aucun sport trouvé dans le guide",
                "Les matchs sont repérés dans le guide des 48 prochaines heures (football, rugby, tennis, F1…).",
            )
            return@Column
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 10.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (live.isNotEmpty()) {
                item(key = "live") {
                    Text("En direct", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(start = 4.dp, end = EdgeH, top = 4.dp, bottom = 4.dp)) {
                        itemsIndexed(live, key = { _, it -> "l${it.first.id}@${it.second.start}" }) { i, (ch, e) ->
                            ChannelCard(ch, e, now, if (i == 0) Modifier.focusRequester(first) else Modifier,
                                title = e.title, sub = ch.name) { vm.watchChannel(ch) }
                        }
                    }
                }
            }
            next.groupBy { dayName(it.second.start) }.entries.forEachIndexed { g, (day, matches) ->
                item(key = "day$day") {
                    Text(day, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
                }
                itemsIndexed(matches, key = { _, it -> "n${it.first.id}@${it.second.start}" }) { i, (ch, e) ->
                    val has = "${ch.id}@${e.start}" in reminders
                    CanapeListItem(
                        selected = has,
                        onClick = { vm.toggleReminder(ch, e) },
                        modifier = Modifier.padding(end = EdgeH)
                            .then(if (live.isEmpty() && g == 0 && i == 0) Modifier.focusRequester(first) else Modifier),
                        headline = { Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
                        supporting = { SubText(ch.name) },
                        leading = { Text(hhmm(e.start), style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(50.dp)) },
                        trailing = {
                            Icon(if (has) Icons.BellOn else Icons.Bell, if (has) "Rappel posé, OK pour le retirer" else "OK pour un rappel",
                                Modifier.size(20.dp))
                        },
                    )
                }
            }
        }
    }
}
