package com.canape.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel

/** Tout le sport des prochaines 48 h, lu dans le guide : matchs en direct puis à venir. */
@Composable
fun RowScope.SportSection(vm: AppViewModel) {
    val sport by vm.sport.collectAsStateWithLifecycle()
    val status by vm.guideStatus.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val reminders = remember(prefs.reminders) { prefs.reminders.map { "${it.channelId}@${it.start}" }.toSet() }
    val premium by vm.premium.collectAsStateWithLifecycle()
    if (!premium) {
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            PremiumCard(vm, "L'onglet Sport")
        }
        return
    }
    val now = System.currentTimeMillis() / 1000
    val live = sport.filter { it.second.start <= now }
    val next = sport.filter { it.second.start > now }

    Column(Modifier.weight(1f).fillMaxHeight()) {
        if (sport.isEmpty()) {
            CenteredMessage(
                status ?: "Aucun sport trouvé dans le guide",
                "Les matchs sont repérés dans le guide des 48 prochaines heures (football, rugby, tennis, F1…).",
            )
            return@Column
        }
        LazyColumn(Modifier.weight(1f)) {
            if (live.isNotEmpty()) {
                item { SectionTitle("En direct maintenant", Modifier.padding(top = 4.dp)) }
                items(live, key = { "l${it.first.id}@${it.second.start}" }) { (ch, e) ->
                    CanapeListItem(
                        selected = false,
                        onClick = { vm.watchChannel(ch) },
                        headline = { Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium) },
                        supporting = {
                            Column {
                                Text("${ch.name} · jusqu'à ${hhmm(e.end)}", maxLines = 1)
                                ProgressLine(e.progress(now), Modifier.padding(top = 4.dp))
                            }
                        },
                        leading = { ChannelLogo(ch.logo, ch.name, 64.dp, 40.dp) },
                        trailing = { Text("● DIRECT", color = Danger, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
            if (next.isNotEmpty()) {
                item { SectionTitle("À venir · OK pour un rappel", Modifier.padding(top = 16.dp)) }
                items(next, key = { "n${it.first.id}@${it.second.start}" }) { (ch, e) ->
                    val has = "${ch.id}@${e.start}" in reminders
                    CanapeListItem(
                        selected = has,
                        onClick = { vm.toggleReminder(ch, e) },
                        headline = { Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supporting = { Text("${dayName(e.start)} ${hhmm(e.start)} · ${ch.name}", maxLines = 1) },
                        leading = { ChannelLogo(ch.logo, ch.name, 64.dp, 40.dp) },
                        trailing = if (has) ({ Text("🔔") }) else null,
                    )
                }
            }
        }
    }
}

internal fun dayName(sec: Long): String {
    val cal = java.util.Calendar.getInstance()
    val today = cal.get(java.util.Calendar.DAY_OF_YEAR)
    cal.timeInMillis = sec * 1000
    return when (cal.get(java.util.Calendar.DAY_OF_YEAR) - today) {
        0 -> "Aujourd'hui"; 1 -> "Demain"
        else -> java.text.SimpleDateFormat("EEEE", java.util.Locale.FRANCE).format(java.util.Date(sec * 1000))
            .replaceFirstChar { it.uppercase() }
    }
}
