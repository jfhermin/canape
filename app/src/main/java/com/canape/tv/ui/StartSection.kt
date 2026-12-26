package com.canape.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.canape.tv.AppViewModel
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.LiveChannel

/** Ce que décrit le haut de l'accueil : toujours l'élément survolé. */
private data class Spotlight(
    val eyebrow: String, val title: String, val meta: String = "", val text: String = "",
    val image: String? = null, val channel: String? = null, val progress: Float? = null,
)

/**
 * Accueil : reprendre en un appui. La première carte est la dernière chaîne regardée ;
 * dessous, les films et séries à finir, le sport en direct et les nouveautés.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StartSection(vm: AppViewModel) {
    val channels by vm.homeChannels.collectAsStateWithLifecycle()
    val resume by vm.continueWatching.collectAsStateWithLifecycle()
    val movies by vm.recentMovies.collectAsStateWithLifecycle()
    val series by vm.recentSeries.collectAsStateWithLifecycle()
    val sport by vm.sport.collectAsStateWithLifecycle()
    val premium by vm.premium.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.loadError.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val full by vm.fullEpg.collectAsStateWithLifecycle()
    val epg by vm.epg.collectAsStateWithLifecycle()
    val now = rememberNow()
    val first = remember { FocusRequester() }
    var spot by remember { mutableStateOf<Spotlight?>(null) }

    val nothing = channels.isEmpty() && movies.isEmpty() && series.isEmpty()
    if (nothing) {
        when {
            loading -> CenteredMessage("Chargement de vos chaînes…", "La première fois, cela peut prendre une minute.")
            error != null -> CenteredMessage("Impossible de charger les chaînes", "$error\nMenu à gauche : Actualiser pour réessayer.")
            else -> CenteredMessage("Rien à afficher pour l'instant", "Menu à gauche : Actualiser pour recharger les listes.")
        }
        return
    }
    TakeFocus(vm, first, ready = true)

    fun current(ch: LiveChannel): EpgEntry? = vm.programsFor(ch).firstOrNull { now in it.start until it.end }

    val liveSport = if (premium) sport.filter { it.second.start <= now && it.second.end > now }.take(12) else emptyList()

    Box(Modifier.fillMaxSize()) {
        spot?.let { SpotlightHeader(it) }
        account?.expiresAt?.let {
            Text("Abonnement jusqu'au ${dayDate(it)}", color = Muted, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = EdgeV, end = EdgeH))
        }
        // La rangée survolée vient se ranger sous l'en-tête, titre compris ; à l'horizontale, défilement habituel.
        val sideways = LocalBringIntoViewSpec.current
        val titleHeight = with(LocalDensity.current) { 33.dp.toPx() }
        val rowOnTop = remember(titleHeight) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - titleHeight
            }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides rowOnTop) {
        LazyColumn(
            Modifier.fillMaxSize().padding(top = 214.dp),
            contentPadding = PaddingValues(bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            shelf(sideways, "channels", "Vos chaînes", channels, { it.id }) { i, ch ->
                val e = remember(full, epg[ch.id], now) { current(ch) }
                ChannelCard(ch, e, now,
                    Modifier.then(if (i == 0) Modifier.focusRequester(first) else Modifier).onFocusChanged { f ->
                        if (f.isFocused) {
                            vm.requestEpgSoon(ch)
                            spot = channelSpot(ch, e, now, last = i == 0 && ch.id == vm.lastChannelId.value)
                        }
                    },
                    onLongClick = { vm.toggleFavorite(ch); vm.toast.value = if (ch.id in vm.prefs.value.favorites) "Ajoutée aux favoris" else "Retirée des favoris" },
                ) { vm.watchChannel(ch) }
            }
            shelf(sideways, "resume", "À finir", resume, { it.key }) { _, p ->
                WideCard(p.title, p.subtitle ?: "Film", p.poster, p.fraction, Modifier.onFocusChanged { f ->
                    if (f.isFocused) spot = Spotlight(
                        "Reprendre", p.title,
                        listOfNotNull(p.subtitle, "Il reste ${formatRemaining(p.durationMs - p.positionMs)}").joinToString("  ·  "),
                        image = p.poster, progress = p.fraction,
                    )
                }) { vm.resume(p) }
            }
            shelf(sideways, "sport", "Sport en direct", liveSport, { "${it.first.id}@${it.second.start}" }) { _, (ch, e) ->
                ChannelCard(ch, e, now, Modifier.onFocusChanged { f ->
                    if (f.isFocused) spot = channelSpot(ch, e, now, last = false)
                }, title = e.title, sub = ch.name) { vm.watchChannel(ch) }
            }
            shelf(sideways, "movies", "Films ajoutés récemment", movies, { it.id }) { _, m ->
                Box(Modifier.width(112.dp)) { PosterCard(PosterData(m.id, m.name, m.poster, m.rating?.let { "Note $it" }, null), Modifier.fillMaxWidth().onFocusChanged { f ->
                    if (f.isFocused) spot = Spotlight("Film", m.name, m.rating?.let { "Note $it" }.orEmpty(), image = m.poster)
                }) { vm.openVod(m) } }
            }
            shelf(sideways, "series", "Séries mises à jour", series, { it.id }) { _, s ->
                Box(Modifier.width(112.dp)) { PosterCard(PosterData(s.id, s.name, s.cover, s.year, null), Modifier.fillMaxWidth().onFocusChanged { f ->
                    if (f.isFocused) spot = Spotlight("Série", s.name,
                        listOfNotNull(s.year, s.rating?.let { "Note $it" }).joinToString("  ·  "), s.plot, s.cover)
                }) { vm.openSeries(s) } }
            }
        }
        }
    }
}

private fun channelSpot(ch: LiveChannel, e: EpgEntry?, now: Long, last: Boolean) = Spotlight(
    eyebrow = if (last) "Dernière chaîne regardée" else "En direct",
    title = e?.title ?: ch.name,
    meta = if (e == null) "Pas de guide pour cette chaîne" else "${ch.name}  ·  ${hhmm(e.start)} – ${hhmm(e.end)}",
    text = e?.description.orEmpty(), image = ch.logo, channel = ch.name, progress = e?.progress(now),
)

@OptIn(ExperimentalFoundationApi::class)
private fun <T> LazyListScope.shelf(
    sideways: BringIntoViewSpec, key: String, title: String, list: List<T>, id: (T) -> Any, card: @Composable (Int, T) -> Unit,
) {
    if (list.isEmpty()) return
    item(key = key, contentType = "shelf") {
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 8.dp))
            CompositionLocalProvider(LocalBringIntoViewSpec provides sideways) { LazyRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                // Place pour le zoom de la carte survolée, et rangée qui file jusqu'au bord droit.
                contentPadding = PaddingValues(start = 4.dp, end = EdgeH, top = 4.dp, bottom = 4.dp),
            ) { itemsIndexed(list, key = { _, t -> id(t) }) { i, t -> card(i, t) } } }
        }
    }
}

@Composable
private fun SpotlightHeader(s: Spotlight) {
    Box(Modifier.fillMaxWidth().height(232.dp)) {
        if (s.image != null && s.channel == null) {
            // L'affiche se fond dans le décor à droite.
            Box(Modifier.align(Alignment.TopEnd).width(400.dp).fillMaxHeight()) {
                AsyncImage(s.image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night, 0.7f to Night.copy(alpha = 0.35f), 1f to Night.copy(alpha = 0.2f))))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Night)))
            }
        } else if (s.channel != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 66.dp, end = EdgeH).width(176.dp).height(99.dp)
                .clip(RoundedCornerShape(14.dp)).background(Panel)) {
                LogoImage(s.image, s.channel, Modifier.padding(16.dp))
            }
        }
        Column(Modifier.padding(top = EdgeV + 6.dp).width(500.dp)) {
            Text(s.eyebrow, color = Accent, style = MaterialTheme.typography.labelLarge)
            Text(s.title, style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp))
            if (s.meta.isNotBlank()) Text(s.meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            s.progress?.let { ProgressLine(it, Modifier.padding(top = 8.dp).width(260.dp)) }
            if (s.text.isNotBlank()) Text(s.text, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** Carte de chaîne : logo, programme en cours et avancement. */
@Composable
fun ChannelCard(
    ch: LiveChannel, e: EpgEntry?, now: Long, modifier: Modifier = Modifier,
    title: String = ch.name, sub: String? = e?.title, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    Column(Modifier.width(168.dp)) {
        FocusCard(onClick, modifier.fillMaxWidth().aspectRatio(16f / 9f), onLongClick) {
            LogoImage(ch.logo, ch.name, Modifier.padding(horizontal = 32.dp, vertical = 20.dp))
            if (e != null) ProgressLine(e.progress(now), Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp))
        }
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp))
        SubText(sub ?: "Pas de guide")
    }
}

@Composable
private fun WideCard(title: String, sub: String, image: String?, progress: Float, modifier: Modifier, onClick: () -> Unit) {
    Column(Modifier.width(168.dp)) {
        FocusCard(onClick, modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color(0xB3000000))))
            ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp))
        }
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp))
        SubText(sub)
    }
}
