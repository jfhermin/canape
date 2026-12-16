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
    val account = MutableStateFlow<AccountInfo?>(null)

    val liveCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allChannels = MutableStateFlow<List<LiveChannel>>(emptyList())
    val selectedLiveCategory = MutableStateFlow<String?>(null) // null = toutes
    val channels: StateFlow<List<LiveChannel>> =
        combine(allChannels, selectedLiveCategory) { list, cat ->
            if (cat == null) list else list.filter { it.categoryId == cat }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val vodCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allVod = MutableStateFlow<List<VodItem>>(emptyList())
    val selectedVodCategory = MutableStateFlow<String?>(null)
    val vod: StateFlow<List<VodItem>> =
        combine(allVod, selectedVodCategory) { list, cat ->
            if (cat == null) list else list.filter { it.categoryId == cat }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Guide court (en cours + à suivre) par identifiant de chaîne. */
    val epg = MutableStateFlow<Map<Int, List<EpgEntry>>>(emptyMap())
    private val epgRequested = mutableSetOf<Int>()

    init {
        viewModelScope.launch {
            liveFormat = store.liveFormat()
            val saved = store.credentials()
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
            cache.clear()
            client = null
            allChannels.value = emptyList(); liveCategories.value = emptyList()
            allVod.value = emptyList(); vodCategories.value = emptyList()
            epg.value = emptyMap(); epgRequested.clear()
            screen.value = Screen.Login
        }
    }

    fun refresh() = loadContent()

    private fun loadContent() {
        val c = client ?: return
        loadError.value = null
        viewModelScope.launch { load(c, "live_categories", "get_live_categories", XtreamClient::parseCategories) { liveCategories.value = it } }
        viewModelScope.launch { load(c, "live_streams", "get_live_streams", XtreamClient::parseLiveStreams) { allChannels.value = it } }
        viewModelScope.launch { load(c, "vod_categories", "get_vod_categories", XtreamClient::parseCategories) { vodCategories.value = it } }
        viewModelScope.launch { load(c, "vod_streams", "get_vod_streams", XtreamClient::parseVodStreams) { allVod.value = it } }
        if (account.value == null) viewModelScope.launch {
            runCatching { c.authenticate() }.onSuccess { account.value = it }
        }
    }

    /** Affiche d'abord le cache disque, puis remplace par la version fraîche du serveur. */
    private suspend fun <T> load(
        c: XtreamClient, key: String, action: String,
        parse: (String) -> List<T>, sink: (List<T>) -> Unit,
    ) {
        val cached = cache.read(key)
        if (cached != null) {
            runCatching { withContext(Dispatchers.Default) { parse(cached) } }.onSuccess(sink)
        }
        try {
            val raw = c.raw(action)
            val parsed = withContext(Dispatchers.Default) { parse(raw) }
            sink(parsed)
            cache.write(key, raw)
        } catch (e: Exception) {
            if (cached == null) loadError.value = "Chargement impossible : ${e.message}"
        }
    }

    fun requestEpg(channel: LiveChannel) {
        val c = client ?: return
        if (!epgRequested.add(channel.id)) return
        viewModelScope.launch {
            runCatching { c.shortEpg(channel.id) }
                .onSuccess { list -> epg.update { it + (channel.id to list) } }
                .onFailure { epgRequested.remove(channel.id) }
        }
    }

    fun currentProgram(channelId: Int): EpgEntry? {
        val now = System.currentTimeMillis() / 1000
        return epg.value[channelId]?.firstOrNull { now in it.start until it.end }
    }

    fun openLive(index: Int) { screen.value = Screen.PlayLive(index) }

    fun playLive(channel: LiveChannel) {
        val c = client ?: return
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
        screen.value = Screen.Home
    }

    override fun onCleared() {
        playerManager.release()
    }
}
