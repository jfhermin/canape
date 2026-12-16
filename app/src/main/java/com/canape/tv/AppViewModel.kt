package com.canape.tv

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.canape.tv.data.AccountInfo
import com.canape.tv.data.Category
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.Episode
import com.canape.tv.data.Playable
import com.canape.tv.data.ProgressStore
import com.canape.tv.data.Series
import com.canape.tv.data.SeriesInfo
import com.canape.tv.data.WatchProgress
import com.canape.tv.data.XmltvParser
import com.canape.tv.data.JsonCache
import com.canape.tv.data.LiveChannel
import com.canape.tv.data.SettingsStore
import com.canape.tv.data.VodItem
import com.canape.tv.data.XtreamClient
import com.canape.tv.player.PlayerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

sealed interface Screen {
    data object Loading : Screen
    data object Login : Screen
    data object Home : Screen
    data class PlayLive(val channelId: Int) : Screen
    data class PlayVod(val item: Playable) : Screen
    data class SeriesDetail(val series: Series) : Screen
}

enum class Section(val label: String) {
    LIVE("TV en direct"), GUIDE("Guide TV"), MOVIES("Films"), SERIES("Séries"), SEARCH("Recherche")
}

const val FAVORITES = "__favoris__"
const val RESUME = "__reprendre__"

/** Résultats de la recherche globale. */
data class SearchResults(
    val channels: List<LiveChannel> = emptyList(),
    val programs: List<Pair<LiveChannel, EpgEntry>> = emptyList(),
    val movies: List<VodItem> = emptyList(),
    val series: List<Series> = emptyList(),
) {
    val isEmpty get() = channels.isEmpty() && programs.isEmpty() && movies.isEmpty() && series.isEmpty()
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val store = SettingsStore(app)
    private val cache = JsonCache(File(app.cacheDir, "xtream"))
    private var client: XtreamClient? = null
    private var liveFormat = "ts"

    val playerManager = PlayerManager(app, http)

    val screen = MutableStateFlow<Screen>(Screen.Loading)
    val section = MutableStateFlow(Section.LIVE)
    val busy = MutableStateFlow(false)
    val loginError = MutableStateFlow<String?>(null)
    val loadError = MutableStateFlow<String?>(null)
    val loading = MutableStateFlow(false)
    val account = MutableStateFlow<AccountInfo?>(null)

    /** Erreur ayant fermé l'app la dernière fois, affichée une fois au démarrage. */
    val crashReport = MutableStateFlow<String?>(null)

    val liveCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allChannels = MutableStateFlow<List<LiveChannel>>(emptyList())
    val selectedLiveCategory = MutableStateFlow<String?>(null) // null = toutes, FAVORITES = favoris
    val favorites = MutableStateFlow<Set<Int>>(emptySet())
    val channels: StateFlow<List<LiveChannel>> =
        combine(allChannels, selectedLiveCategory, favorites) { list, cat, fav ->
            when (cat) {
                null -> list
                FAVORITES -> list.filter { it.id in fav }
                else -> list.filter { it.categoryId == cat }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun toggleFavorite(channel: LiveChannel) {
        val next = favorites.value.let { if (channel.id in it) it - channel.id else it + channel.id }
        favorites.value = next
        viewModelScope.launch { store.setFavorites(next) }
    }

    val vodCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allVod = MutableStateFlow<List<VodItem>>(emptyList())
    val selectedVodCategory = MutableStateFlow<String?>(null)
    private val progressStore = ProgressStore(File(app.filesDir, "progress.json"))
    /** Films et épisodes commencés, du plus récent au plus ancien. */
    val progress = MutableStateFlow(progressStore.all())

    val vod: StateFlow<List<VodItem>> =
        combine(allVod, selectedVodCategory, progress) { list, cat, prog ->
            when (cat) {
                null -> list
                RESUME -> {
                    val byId = list.associateBy { it.id }
                    prog.filter { it.isResumable && it.key.startsWith("movie:") }
                        .mapNotNull { byId[it.key.removePrefix("movie:").toIntOrNull()] }
                }
                else -> list.filter { it.categoryId == cat }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---------------- Séries
    val seriesCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allSeries = MutableStateFlow<List<Series>>(emptyList())
    val selectedSeriesCategory = MutableStateFlow<String?>(null)
    val series: StateFlow<List<Series>> =
        combine(allSeries, selectedSeriesCategory, progress) { list, cat, prog ->
            when (cat) {
                null -> list
                RESUME -> {
                    val byId = list.associateBy { it.id }
                    prog.filter { it.isResumable || it.key.startsWith("episode:") }
                        .mapNotNull { it.seriesId }.distinct().mapNotNull { byId[it] }
                }
                else -> list.filter { it.categoryId == cat }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val seriesInfoCache = mutableMapOf<Int, SeriesInfo>()
    val seriesInfo = MutableStateFlow<SeriesInfo?>(null)
    val seriesInfoError = MutableStateFlow<String?>(null)

    // ---------------- Guide complet (XMLTV)
    /** Programmes par identifiant EPG de chaîne, sur quelques jours autour de maintenant. */
    val fullEpg = MutableStateFlow<Map<String, List<EpgEntry>>>(emptyMap())
    val guideStatus = MutableStateFlow<String?>(null)

    fun programsFor(channel: LiveChannel): List<EpgEntry> =
        channel.epgChannelId?.let { fullEpg.value[it] } ?: epg.value[channel.id].orEmpty()

    // ---------------- Recherche
    val searchQuery = MutableStateFlow("")
    val searchResults = MutableStateFlow(SearchResults())
    private var searchJob: kotlinx.coroutines.Job? = null

    /** Guide court (en cours + à suivre) par identifiant de chaîne. */
    val epg = MutableStateFlow<Map<Int, List<EpgEntry>>>(emptyMap())
    private val epgFetchedAt = mutableMapOf<Int, Long>()

    /** Dernière chaîne regardée : sert à replacer le focus au retour et au démarrage. */
    val lastChannelId = MutableStateFlow<Int?>(null)

    /** Demande à la liste des chaînes de reprendre le focus (démarrage, retour du lecteur). */
    val restoreFocus = MutableStateFlow(true)

    init {
        viewModelScope.launch {
            liveFormat = store.liveFormat()
            lastChannelId.value = store.lastChannelId()
            favorites.value = store.favorites()
            if (favorites.value.isNotEmpty()) selectedLiveCategory.value = FAVORITES
            val saved = store.credentials()
            crashReport.value = CrashReporter.takeReport(
                getApplication(), listOfNotNull(saved?.password, saved?.username))
            if (saved == null) {
                screen.value = Screen.Login
            } else {
                client = XtreamClient(http, saved)
                screen.value = Screen.Home
                loadContent()
            }
        }
    }

    fun login(server: String, username: String, password: String) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            loginError.value = null
            try {
                val creds = XtreamClient.parseUserInput(server, username, password)
                val c = XtreamClient(http, creds)
                account.value = c.authenticate()
                store.saveCredentials(creds)
                client = c
                screen.value = Screen.Home
                loadContent()
            } catch (e: Exception) {
                loginError.value = e.message ?: "Connexion impossible"
            } finally {
                busy.value = false
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            playerManager.stop()
            store.clear()
            withContext(Dispatchers.IO) { cache.clear() }
            loadJob?.cancel()
            client = null
            account.value = null
            allChannels.value = emptyList(); liveCategories.value = emptyList()
            allVod.value = emptyList(); vodCategories.value = emptyList()
            selectedLiveCategory.value = null; selectedVodCategory.value = null
            epg.value = emptyMap(); epgFetchedAt.clear()
            lastChannelId.value = null
            favorites.value = emptySet()
            allSeries.value = emptyList(); seriesCategories.value = emptyList(); seriesInfoCache.clear()
            fullEpg.value = emptyMap(); searchResults.value = SearchResults(); searchQuery.value = ""
            withContext(Dispatchers.IO) { progressStore.clear() }
            progress.value = emptyList()
            screen.value = Screen.Login
        }
    }

    fun refresh() {
        loadContent()
    }

    /** Force le retéléchargement du guide complet. */
    fun refreshGuide() {
        val c = client ?: return
        viewModelScope.launch { loadGuide(c, force = true) }
    }

    private var loadJob: kotlinx.coroutines.Job? = null

    private fun loadContent() {
        val c = client ?: return
        if (loadJob?.isActive == true) return
        loadError.value = null
        // Chargements l'un après l'autre (chaînes d'abord) pour limiter la mémoire utilisée.
        loadJob = viewModelScope.launch {
            loading.value = true
            try {
                load(c, "live_categories", "get_live_categories", { s: java.io.InputStream -> XtreamClient.parseCategories(s) }) { liveCategories.value = it }
                load(c, "live_streams", "get_live_streams", { s: java.io.InputStream -> XtreamClient.parseLiveStreams(s) }) { allChannels.value = it }
                runCatching { c.authenticate() }.onSuccess { account.value = it }
                load(c, "vod_categories", "get_vod_categories", { s: java.io.InputStream -> XtreamClient.parseCategories(s) }) { vodCategories.value = it }
                load(c, "vod_streams", "get_vod_streams", { s: java.io.InputStream -> XtreamClient.parseVodStreams(s) }) { allVod.value = it }
                load(c, "series_categories", "get_series_categories", { s: java.io.InputStream -> XtreamClient.parseCategories(s) }) { seriesCategories.value = it }
                load(c, "series", "get_series", { s: java.io.InputStream -> XtreamClient.parseSeries(s) }) { allSeries.value = it }
            } finally {
                loading.value = false
            }
            loadGuide(c, force = false)
        }
    }

    /**
     * Guide complet : réutilise le fichier XMLTV s'il a moins de 12 h, sinon le retélécharge.
     * Fenêtre gardée : jusqu'à 3 jours en arrière (replay) et 2 jours en avant.
     */
    private suspend fun loadGuide(c: XtreamClient, force: Boolean) {
        val channels = allChannels.value
        val wanted = channels.mapNotNull { it.epgChannelId?.takeIf(String::isNotBlank) }.toSet()
        if (wanted.isEmpty()) { guideStatus.value = "Votre fournisseur ne fournit pas de guide pour ces chaînes."; return }
        val now = System.currentTimeMillis() / 1000
        val backDays = channels.maxOfOrNull { it.catchupDays }?.coerceIn(0, 3) ?: 0
        val from = now - maxOf(3 * 3600L, backDays * 86_400L)
        val to = now + 2 * 86_400L
        val file = File(getApplication<Application>().cacheDir, "xtream/xmltv.xml")
        try {
            val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 12 * 3600_000L
            if (force || !fresh) {
                guideStatus.value = "Téléchargement du guide…"
                val tmp = File(file.path + ".tmp")
                c.downloadXmltv(tmp)
                tmp.renameTo(file)
            }
            guideStatus.value = "Préparation du guide…"
            val parsed = withContext(Dispatchers.Default) {
                file.inputStream().buffered().use { XmltvParser.parse(it, wanted, from, to) }
            }
            fullEpg.value = parsed
            guideStatus.value = if (parsed.isEmpty()) "Le guide de votre fournisseur est vide." else null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            guideStatus.value = e.message ?: "Guide indisponible"
        }
    }

    /** Affiche d'abord le cache disque, puis remplace par la version fraîche du serveur. */
    private suspend fun <T> load(
        c: XtreamClient, key: String, action: String,
        parse: (java.io.InputStream) -> List<T>, sink: (List<T>) -> Unit,
    ) {
        val cached = withContext(Dispatchers.IO) {
            cache.file(key)?.let { f -> runCatching { f.inputStream().use(parse) }.getOrNull() }
        }
        if (cached != null) sink(cached)
        try {
            val tmp = cache.temp(key)
            c.download(action, tmp)
            val fresh = withContext(Dispatchers.IO) { tmp.inputStream().use(parse) }
            // Une réponse vide ne remplace pas une liste en cache (serveur momentanément en panne).
            if (fresh.isNotEmpty() || cached == null) {
                sink(fresh)
                cache.commit(key, tmp)
            } else {
                tmp.delete()
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (cached == null) loadError.value = e.message ?: "Chargement impossible"
        }
    }

    /** Charge le guide d'une chaîne s'il manque, s'il a plus de 10 min ou si le programme est fini. */
    fun requestEpg(channel: LiveChannel) {
        val full = channel.epgChannelId?.let { fullEpg.value[it] }
        if (!full.isNullOrEmpty()) {
            if (epg.value[channel.id] !== full) epg.update { it + (channel.id to full) }
            return
        }
        val c = client ?: return
        val now = System.currentTimeMillis()
        val fetched = epgFetchedAt[channel.id]
        val stale = fetched == null || now - fetched > 10 * 60_000 ||
            epg.value[channel.id]?.firstOrNull()?.let { it.end * 1000 < now } == true
        if (!stale) return
        epgFetchedAt[channel.id] = now
        viewModelScope.launch {
            runCatching { c.shortEpg(channel.id) }
                .onSuccess { list -> epg.update { it + (channel.id to list) } }
                .onFailure { epgFetchedAt.remove(channel.id) }
        }
    }

    fun openLive(index: Int) { channels.value.getOrNull(index)?.let { screen.value = Screen.PlayLive(it.id) } }

    /** Liste de zapping : la catégorie affichée si elle contient la chaîne, sinon toutes les chaînes. */
    fun zapList(channelId: Int): List<LiveChannel> =
        channels.value.takeIf { l -> l.any { it.id == channelId } } ?: allChannels.value

    fun playLive(channel: LiveChannel) {
        val c = client ?: return
        lastChannelId.value = channel.id
        viewModelScope.launch { store.setLastChannelId(channel.id) }
        playerManager.play(c.liveUrl(channel.id, liveFormat))
    }

    fun openVod(item: VodItem) {
        val c = client ?: return
        openPlayable(Playable("movie:${item.id}", item.name, null, item.poster, c.vodUrl(item), resumable = true))
    }

    fun openPlayable(p: Playable) {
        screen.value = Screen.PlayVod(p)
        playerManager.play(p.url)
        // Reprise automatique là où on s'était arrêté.
        progressStore.get(p.key)?.takeIf { p.resumable && it.isResumable }?.let { playerManager.player.seekTo(it.positionMs) }
    }

    fun resumePositionFor(key: String): WatchProgress? = progressStore.get(key)

    /** Appelé régulièrement par le lecteur et à la sortie. */
    fun saveProgress(p: Playable, positionMs: Long, durationMs: Long) {
        if (!p.resumable || durationMs <= 0) return
        viewModelScope.launch(Dispatchers.IO) {
            progressStore.put(WatchProgress(p.key, p.title, p.subtitle, p.poster, positionMs, durationMs,
                System.currentTimeMillis(), p.seriesId))
            progress.value = progressStore.all()
        }
    }

    // ---------------- Séries
    fun openSeries(s: Series) {
        screen.value = Screen.SeriesDetail(s)
        seriesInfoError.value = null
        seriesInfo.value = seriesInfoCache[s.id]
        val c = client ?: return
        viewModelScope.launch {
            runCatching { c.seriesInfo(s.id) }
                .onSuccess { seriesInfoCache[s.id] = it; seriesInfo.value = it
                    if (it.seasons.isEmpty()) seriesInfoError.value = "Aucun épisode disponible." }
                .onFailure { if (seriesInfo.value == null) seriesInfoError.value = it.message }
        }
    }

    fun episodePlayable(s: Series, ep: Episode): Playable? {
        val c = client ?: return null
        val sub = "S${ep.season} · É${ep.number}" + if (ep.title.isNotBlank()) " · ${ep.title}" else ""
        return Playable("episode:${ep.id}", s.name, sub, ep.image ?: s.cover, c.episodeUrl(ep), true, s.id)
    }

    fun playEpisode(s: Series, ep: Episode) { episodePlayable(s, ep)?.let(::openPlayable) }

    /** Épisode suivant d'une série (pour l'enchaînement automatique). */
    fun nextEpisode(p: Playable): Pair<Series, Episode>? {
        val sid = p.seriesId ?: return null
        val s = allSeries.value.firstOrNull { it.id == sid } ?: return null
        val eps = seriesInfoCache[sid]?.allEpisodes ?: return null
        val i = eps.indexOfFirst { "episode:${it.id}" == p.key }
        return eps.getOrNull(i + 1)?.let { s to it }
    }

    fun backFromSeries() { screen.value = Screen.Home }

    // ---------------- Replay
    fun canReplay(channel: LiveChannel, e: EpgEntry): Boolean {
        val now = System.currentTimeMillis() / 1000
        val days = channel.catchupDays.coerceAtLeast(1)
        return channel.hasCatchup && e.start < now && e.start > now - days * 86_400L
    }

    fun playReplay(channel: LiveChannel, e: EpgEntry) {
        val c = client ?: return
        val url = c.replayUrl(channel.id, e.start, e.end, account.value?.serverTimezone)
        openPlayable(Playable("replay:${channel.id}:${e.start}", e.title, "${channel.name} · ${hhmmText(e.start)}",
            channel.logo, url, resumable = false))
    }

    private fun hhmmText(sec: Long) =
        java.text.SimpleDateFormat("EEE d MMM HH:mm", java.util.Locale.FRANCE).format(java.util.Date(sec * 1000))

    /** Ouvre une chaîne en direct depuis le guide ou la recherche. */
    fun watchChannel(channel: LiveChannel) { screen.value = Screen.PlayLive(channel.id) }

    /** Quitte le lecteur de films : retour à la fiche de la série pour un épisode. */
    fun closePlayer(p: Playable) {
        playerManager.stop()
        val s = p.seriesId?.let { id -> allSeries.value.firstOrNull { it.id == id } }
        if (s != null) screen.value = Screen.SeriesDetail(s) else backToHome()
    }

    // ---------------- Recherche
    fun search(query: String) {
        searchQuery.value = query
        searchJob?.cancel()
        val q = query.trim()
        if (q.length < 2) { searchResults.value = SearchResults(); return }
        searchJob = viewModelScope.launch(Dispatchers.Default) {
            kotlinx.coroutines.delay(250) // attend la fin de la frappe
            val needle = normalize(q)
            fun match(s: String) = normalize(s).contains(needle)
            val channels = allChannels.value
            val byEpgId = channels.filter { it.epgChannelId != null }.groupBy { it.epgChannelId!! }
            val now = System.currentTimeMillis() / 1000
            val programs = ArrayList<Pair<LiveChannel, EpgEntry>>()
            for ((id, list) in fullEpg.value) {
                val ch = byEpgId[id]?.firstOrNull() ?: continue
                for (e in list) if (e.end > now && match(e.title)) programs += ch to e
                if (programs.size > 200) break
            }
            searchResults.value = SearchResults(
                channels = channels.asSequence().filter { match(it.name) }.take(40).toList(),
                programs = programs.sortedBy { it.second.start }.take(40),
                movies = allVod.value.asSequence().filter { match(it.name) }.take(40).toList(),
                series = allSeries.value.asSequence().filter { match(it.name) }.take(40).toList(),
            )
        }
    }

    private fun normalize(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Bascule TS ↔ HLS : certains fournisseurs sont plus stables avec l'un ou l'autre. */
    fun toggleLiveFormat(): String {
        liveFormat = if (liveFormat == "ts") "m3u8" else "ts"
        viewModelScope.launch { store.setLiveFormat(liveFormat) }
        return liveFormat
    }

    fun backToHome() {
        playerManager.stop()
        restoreFocus.value = true
        screen.value = Screen.Home
    }

    override fun onCleared() {
        playerManager.release()
    }
}
