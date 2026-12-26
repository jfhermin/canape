package com.canape.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.canape.tv.AppViewModel
import com.canape.tv.Section

private val RailItem = 44.dp
private val RailStart = 40.dp
private val ContentStart = RailStart + RailItem + 20.dp

private fun Section.icon(): ImageVector = when (this) {
    Section.SEARCH -> Icons.Search
    Section.HOME -> Icons.Home
    Section.LIVE -> Icons.Tv
    Section.GUIDE -> Icons.Guide
    Section.SPORT -> Icons.Sport
    Section.MOVIES -> Icons.Movie
    Section.SERIES -> Icons.Series
    Section.SETTINGS -> Icons.Settings
}

/**
 * Écran principal : un menu latéral fin, déplié seulement quand on y entre, et le contenu à droite.
 * Retour : du contenu vers le menu, du menu vers l'accueil, de l'accueil vers la Fire TV.
 */
@Composable
fun HomeScreen(vm: AppViewModel) {
    val section by vm.section.collectAsStateWithLifecycle()
    val selected = remember { FocusRequester() }
    var inRail by remember { mutableStateOf(false) }

    BackHandler(enabled = !inRail || section != Section.HOME) {
        if (inRail) vm.section.value = Section.HOME else runCatching { selected.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().padding(start = ContentStart)) {
            // L'accueil et la recherche gèrent leurs marges : leurs rangées vont jusqu'au bord.
            val page = Modifier.fillMaxSize().padding(top = EdgeV, end = EdgeH)
            when (section) {
                Section.HOME -> StartSection(vm)
                Section.LIVE -> LiveSection(vm, page)
                Section.GUIDE -> GuideSection(vm, page)
                Section.MOVIES -> MoviesSection(vm, page)
                Section.SERIES -> SeriesSection(vm, page)
                Section.SEARCH -> SearchSection(vm)
                Section.SPORT -> SportSection(vm)
                Section.SETTINGS -> SettingsSection(vm, page)
            }
        }
        SideMenu(vm, section, selected, inRail) { inRail = it }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SideMenu(vm: AppViewModel, section: Section, selected: FocusRequester, open: Boolean, onOpen: (Boolean) -> Unit) {
    val loading by vm.loading.collectAsStateWithLifecycle()
    val profile by vm.activeProfile.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val width by animateDpAsState(if (open) 196.dp else RailItem, tween(160), label = "menu")

    if (open) Box(
        Modifier.fillMaxHeight().width(420.dp)
            .background(Brush.horizontalGradient(0f to Night, 0.62f to Night.copy(alpha = 0.96f), 1f to Color.Transparent)),
    )
    Column(
        Modifier.fillMaxHeight().padding(start = RailStart, top = EdgeV, bottom = 20.dp).width(width)
            .onFocusChanged { onOpen(it.hasFocus) }
            // On entre toujours dans le menu par la rubrique ouverte.
            .focusProperties { enter = { selected } }
            .focusGroup(),
    ) {
        // L'heure reste visible à la même place sur tous les écrans.
        Box(Modifier.height(40.dp).padding(start = if (open) 12.dp else 0.dp), contentAlignment = Alignment.CenterStart) {
            Text(rememberClock(), style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(10.dp))
        Section.entries.forEach { s ->
            MenuItem(
                s.label, s.icon(), open, active = s == section,
                modifier = (if (s == section) Modifier.focusRequester(selected) else Modifier)
                    // On se promène dans le menu : le contenu ne doit plus reprendre le focus.
                    .onFocusChanged { if (it.isFocused && s != vm.section.value) vm.restoreFocus.value = false },
            ) { vm.openSection(s) }
        }
        Spacer(Modifier.weight(1f))
        if (profiles.size > 1) profile?.let { p ->
            MenuItem(p.name, Icons.Playlist, open) {
                val i = profiles.indexOfFirst { it.id == p.id }
                vm.switchProfile(profiles[(i + 1) % profiles.size])
            }
        }
        MenuItem(if (loading) "Actualisation…" else "Actualiser", Icons.Refresh, open) { vm.refresh() }
    }
}

@Composable
private fun MenuItem(
    label: String, icon: ImageVector, open: Boolean, active: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    FocusSurface(
        onClick = onClick, radius = 12.dp,
        container = if (active) PanelHigh else Color.Transparent,
        content = if (active) TextMain else Muted,
        modifier = modifier.padding(bottom = 2.dp),
    ) {
        if (active) Box(Modifier.align(Alignment.CenterStart).padding(start = 3.dp).width(3.dp).height(18.dp)
            .clip(RoundedCornerShape(2.dp)).background(Accent))
        Row(
            Modifier.height(39.dp).then(if (open) Modifier.width(196.dp) else Modifier.width(RailItem)).padding(start = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, label, Modifier.size(22.dp))
            if (open) Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}
