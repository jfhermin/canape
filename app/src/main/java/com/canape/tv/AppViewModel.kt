package com.canape.tv

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.canape.tv.data.AccountInfo
import com.canape.tv.data.Category
import com.canape.tv.data.EpgEntry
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
    data class PlayLive(val index: Int) : Screen
    data class PlayVod(val item: VodItem) : Screen
}

enum class Section { LIVE, MOVIES }

const val FAVORITES = "__favoris__"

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
    val vod: StateFlow<List<VodItem>> =
        combine(allVod, selectedVodCategory) { list, cat ->
            if (cat == null) list else list.filter { it.categoryId == cat }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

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
            screen.value = Screen.Login
        }
    }

    fun refresh() = loadContent()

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
            } finally {
                loading.value = false
            }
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

    fun openLive(index: Int) { screen.value = Screen.PlayLive(index) }

    fun playLive(channel: LiveChannel) {
        val c = client ?: return
        lastChannelId.value = channel.id
        viewModelScope.launch { store.setLastChannelId(channel.id) }
        playerManager.play(c.liveUrl(channel.id, liveFormat))
    }

    fun openVod(item: VodItem) {
        val c = client ?: return
        screen.value = Screen.PlayVod(item)
        playerManager.play(c.vodUrl(item))
    }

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
