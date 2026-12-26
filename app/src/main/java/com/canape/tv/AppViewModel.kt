package com.canape.tv

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.canape.tv.data.AccountInfo
import com.canape.tv.data.Category
import com.canape.tv.data.Credentials
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.Episode
import com.canape.tv.data.GlobalPrefs
import com.canape.tv.data.JsonCache
import com.canape.tv.data.LangChoice
import com.canape.tv.data.LangOption
import com.canape.tv.data.Languages
import com.canape.tv.data.LiveChannel
import com.canape.tv.data.Playable
import com.canape.tv.data.Profile
import com.canape.tv.data.ProfilePrefs
import com.canape.tv.data.ProgressStore
import com.canape.tv.data.Reminder
import com.canape.tv.data.Series
import com.canape.tv.data.SeriesInfo
import com.canape.tv.data.SettingsStore
import com.canape.tv.data.Shelf
import com.canape.tv.data.Smart
import com.canape.tv.data.VodItem
import com.canape.tv.data.WatchProgress
import com.canape.tv.data.XmltvParser
import com.canape.tv.data.XtreamClient
import com.canape.tv.player.PlayerManager
import com.canape.tv.premium.createBilling
import com.canape.tv.remote.WebRemote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.util.Calendar
import java.util.concurrent.TimeUnit

sealed interface Screen {
    data object Loading : Screen
    data class Login(val adding: Boolean = false) : Screen
    data object Home : Screen
    data class PlayLive(val channelId: Int) : Screen
    data class PlayVod(val item: Playable) : Screen
    data class SeriesDetail(val series: Series) : Screen
}

enum class Section(val label: String) {
    SEARCH("Recherche"), HOME("Accueil"), LIVE("TV en direct"), GUIDE("Guide"), SPORT("Sport"),
    MOVIES("Films"), SERIES("Séries"), SETTINGS("Réglages")
}

const val FAVORITES = "__favoris__"
const val RESUME = "__reprendre__"
const val FOR_YOU = "__pour_vous__"

/** Résultats de la recherche globale. */
data class SearchResults(
    val channels: List<LiveChannel> = emptyList(),
    val programs: List<Pair<LiveChannel, EpgEntry>> = emptyList(),
    val movies: List<VodItem> = emptyList(),
    val series: List<Series> = emptyList(),
) {
    val isEmpty get() = channels.isEmpty() && programs.isEmpty() && movies.isEmpty() && series.isEmpty()
}

/** Contenu d'une sauvegarde (sans aucun identifiant ni mot de passe). */
@Serializable
data class Backup(val app: String = "Canapé", val version: Int = 1, val prefs: ProfilePrefs, val progress: List<WatchProgress>)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val store = SettingsStore(app)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private var client: XtreamClient? = null

    // Données propres à la playlist active
    private var profileId: String = ""
    private var cache = JsonCache(File(app.cacheDir, "xtream/none"))
    private var progressStore = ProgressStore(File(app.filesDir, "progress-none.json"))
    val prefs = MutableStateFlow(ProfilePrefs())
    val global = MutableStateFlow(GlobalPrefs())
    val profiles = MutableStateFlow<List<Profile>>(emptyList())
    val activeProfile = MutableStateFlow<Profile?>(null)

    val playerManager = PlayerManager(app, http)

    val screen = MutableStateFlow<Screen>(Screen.Loading)
    val section = MutableStateFlow(Section.HOME)
    val busy = MutableStateFlow(false)
    val loginError = MutableStateFlow<String?>(null)
    val loadError = MutableStateFlow<String?>(null)
    val loading = MutableStateFlow(false)
    val account = MutableStateFlow<AccountInfo?>(null)
    /** Message bref affiché par-dessus l'écran (rappel posé, minuterie…). */
    val toast = MutableStateFlow<String?>(null)

    // ---------------- Premium
    val billing = createBilling(app) { toast.value = it }
    val premium: StateFlow<Boolean> = billing.premium
    /** Fonction Premium demandée sans Premium : affiche la fenêtre d'achat. */
    val premiumPrompt = MutableStateFlow<String?>(null)

    /** Exécute [action] si Premium est débloqué, sinon propose l'achat. */
    fun requirePremium(feature: String, action: () -> Unit) {
        if (premium.value) action() else premiumPrompt.value = feature
    }

    fun buyPremium(activity: android.app.Activity) { premiumPrompt.value = null; billing.buy(activity) }

    /** Erreur ayant fermé l'app la dernière fois, affichée une fois au démarrage. */
    val crashReport = MutableStateFlow<String?>(null)

    // ---------------- Code parental
    /** Catégories verrouillées déjà déverrouillées pendant cette session. */
    private val unlocked = mutableSetOf<String>()
    /** Demande de code en cours : action à exécuter si le code est bon. */
    val pinRequest = MutableStateFlow<(() -> Unit)?>(null)

    fun isLocked(kind: String, cat: Category): Boolean {
        val key = "$kind:${cat.id}"
        if (key in unlocked) return false
        return key in prefs.value.lockedCategories || (global.value.lockAdult && Smart.isAdultCategory(cat.name))
    }

    /** Exécute [action] tout de suite, ou après saisie du code si la catégorie est verrouillée. */
    fun withPin(kind: String, cat: Category?, action: () -> Unit) {
        if (cat == null || !isLocked(kind, cat)) { action(); return }
        if (global.value.pinHash == null) {
            // Pas encore de code : on demande d'en créer un avant d'ouvrir une catégorie adulte.
            toast.value = "Créez d'abord un code parental dans Réglages"
            return
        }
        pinRequest.value = { unlocked += "$kind:${cat.id}"; action() }
    }

    fun checkPin(pin: String): Boolean {
        val ok = global.value.pinHash == SettingsStore.hashPin(pin)
        if (ok) { val a = pinRequest.value; pinRequest.value = null; a?.invoke() }
        return ok
    }

    fun setPin(pin: String?) = updateGlobal { it.copy(pinHash = pin?.let(SettingsStore::hashPin)) }

    // ---------------- Catégories (masquées, épinglées, verrouillées)
    private fun arrange(kind: String, cats: List<Category>, p: ProfilePrefs): List<Category> {
        val visible = cats.filter { "$kind:${it.id}" !in p.hiddenCategories }
        val pinned = p.pinnedCategories.mapNotNull { key -> visible.firstOrNull { "$kind:${it.id}" == key } }
        return pinned + (visible - pinned.toSet())
    }

    /** Nom lisible d'une catégorie à partir de sa clé « live:12 ». */
    fun categoryName(key: String): String {
        val (kind, id) = key.split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val list = when (kind) { "live" -> rawLiveCategories.value; "vod" -> rawVodCategories.value; else -> rawSeriesCategories.value }
        val label = when (kind) { "live" -> "TV"; "vod" -> "Films"; else -> "Séries" }
        return "$label · " + (list.firstOrNull { it.id == id }?.name ?: id)
    }

    fun toggleHidden(kind: String, id: String) = updatePrefs { p ->
        val k = "$kind:$id"
        p.copy(hiddenCategories = if (k in p.hiddenCategories) p.hiddenCategories - k else p.hiddenCategories + k)
    }

    fun togglePinned(kind: String, id: String) = updatePrefs { p ->
        val k = "$kind:$id"
        p.copy(pinnedCategories = if (k in p.pinnedCategories) p.pinnedCategories - k else listOf(k) + p.pinnedCategories)
    }

    fun toggleLocked(kind: String, id: String) {
        val k = "$kind:$id"
        val apply = { updatePrefs { p -> p.copy(lockedCategories = if (k in p.lockedCategories) p.lockedCategories - k else p.lockedCategories + k) } }
        if (global.value.pinHash == null) { toast.value = "Créez d'abord un code parental dans Réglages"; return }
        // Retirer un verrou demande le code.
        if (k in prefs.value.lockedCategories) pinRequest.value = { apply() } else apply()
    }

    // ---------------- Langues
    private val langChoice = prefs.map { it.langChoice }.distinctUntilChanged()

    /** Rubrique filtrée par langue. Liste et filtre arrivent ensemble : rien d'écarté n'apparaît, même un instant. */
    private fun <T> shelf(cats: StateFlow<List<Category>>, items: StateFlow<List<T>>, categoryId: (T) -> String?, name: (T) -> String): StateFlow<Shelf<T>> =
        combine(cats, items, langChoice) { c, i, choice -> Languages.filter(c, i, choice, categoryId, name) }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, Shelf.empty())

    fun toggleLanguage(code: String) = updateLanguages { it.copy(codes = if (code in it.codes) it.codes - code else it.codes + code) }
    fun clearLanguages() = updateLanguages { it.copy(codes = emptySet()) }
    fun setShowUntagged(on: Boolean) = updateLanguages { it.copy(showUntagged = on) }
    fun setSplitEnglish(on: Boolean) = updateLanguages { Languages.withSplit(it, on) }

    private fun updateLanguages(f: (LangChoice) -> LangChoice) {
        updatePrefs { p -> f(p.langChoice).let { p.copy(languages = it.codes, showUntagged = it.showUntagged, splitEnglish = it.splitEnglish) } }
        leaveCategories()
    }

    /** La catégorie ouverte vient peut-être d'être écartée : on repart de « Toutes ». */
    private fun leaveCategories() {
        if (selectedLiveCategory.value !in listOf(FAVORITES, FOR_YOU)) selectedLiveCategory.value = null
        if (selectedVodCategory.value != RESUME) selectedVodCategory.value = null
        if (selectedSeriesCategory.value != RESUME) selectedSeriesCategory.value = null
    }

    // ---------------- Chaînes
    private val rawLiveCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allChannels = MutableStateFlow<List<LiveChannel>>(emptyList())
    private val liveShelf = shelf(rawLiveCategories, allChannels, { it.categoryId }, { it.name })
    val liveCategories: StateFlow<List<Category>> = combine(liveShelf, prefs) { s, p -> arrange("live", s.cats, p) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allLiveCategories: StateFlow<List<Category>> = rawLiveCategories
    val selectedLiveCategory = MutableStateFlow<String?>(null) // null = toutes, FAVORITES, FOR_YOU
    val channels: StateFlow<List<LiveChannel>> =
        combine(liveShelf, selectedLiveCategory, prefs, global) { shelf, cat, p, g ->
            val list = shelf.items
            val hiddenCats = p.hiddenCategories.filter { it.startsWith("live:") }.map { it.removePrefix("live:") }.toSet()
            val dayAgo = System.currentTimeMillis() / 1000 - 86_400
            fun visible(ch: LiveChannel) = ch.categoryId !in hiddenCats &&
                !(g.hideFailedChannels && (p.failedChannels[ch.id] ?: 0) > dayAgo)
            when (cat) {
                null -> {
                    // « Toutes » exclut les catégories verrouillées.
                    val locked = shelf.cats.filter { isLocked("live", it) }.map { it.id }.toSet()
                    list.filter { visible(it) && it.categoryId !in locked }
                }
                // Un favori reste visible quelle que soit sa langue : il a été choisi un par un.
                FAVORITES -> { val byId = shelf.all.associateBy { it.id }; p.favorites.mapNotNull { byId[it] } }
                FOR_YOU -> {
                    val byId = list.associateBy { it.id }
                    Smart.forYou(p.watchStats, Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).mapNotNull { byId[it] }
                }
                else -> list.filter { it.categoryId == cat && visible(it) }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favorites: StateFlow<Set<Int>> = combine(prefs, prefs) { p, _ -> p.favorites.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val failedChannels: StateFlow<Map<Int, Long>> = combine(prefs, prefs) { p, _ -> p.failedChannels }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val hasForYou: StateFlow<Boolean> = combine(prefs, premium) { p, prem ->
        prem && Smart.forYou(p.watchStats, Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).isNotEmpty()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun toggleFavorite(channel: LiveChannel) = updatePrefs { p ->
        p.copy(favorites = if (channel.id in p.favorites) p.favorites - channel.id else p.favorites + channel.id)
    }

    // ---------------- Films
    private val rawVodCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allVod = MutableStateFlow<List<VodItem>>(emptyList())
    private val vodShelf = shelf(rawVodCategories, allVod, { it.categoryId }, { it.name })
    val vodCategories: StateFlow<List<Category>> = combine(vodShelf, prefs) { s, p -> arrange("vod", s.cats, p) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val selectedVodCategory = MutableStateFlow<String?>(null)
    /** Films et épisodes commencés, du plus récent au plus ancien. */
    val progress = MutableStateFlow<List<WatchProgress>>(emptyList())

    val vod: StateFlow<List<VodItem>> =
        combine(vodShelf, selectedVodCategory, progress, prefs) { shelf, cat, prog, _ ->
            val list = shelf.items
            when (cat) {
                null -> {
                    val locked = shelf.cats.filter { isLocked("vod", it) }.map { it.id }.toSet()
                    list.filter { it.categoryId !in locked }
                }
                RESUME -> {
                    val byId = shelf.all.associateBy { it.id }
                    prog.filter { it.isResumable && it.key.startsWith("movie:") }
                        .mapNotNull { byId[it.key.removePrefix("movie:").toIntOrNull()] }
                }
                else -> list.filter { it.categoryId == cat }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---------------- Séries
    private val rawSeriesCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allSeries = MutableStateFlow<List<Series>>(emptyList())
    private val seriesShelf = shelf(rawSeriesCategories, allSeries, { it.categoryId }, { it.name })
    val seriesCategories: StateFlow<List<Category>> = combine(seriesShelf, prefs) { s, p -> arrange("series", s.cats, p) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val selectedSeriesCategory = MutableStateFlow<String?>(null)
    val series: StateFlow<List<Series>> =
        combine(seriesShelf, selectedSeriesCategory, progress, prefs) { shelf, cat, prog, _ ->
            val list = shelf.items
            when (cat) {
                null -> {
                    val locked = shelf.cats.filter { isLocked("series", it) }.map { it.id }.toSet()
                    list.filter { it.categoryId !in locked }
                }
                RESUME -> {
                    val byId = shelf.all.associateBy { it.id }
                    prog.mapNotNull { it.seriesId }.distinct().mapNotNull { byId[it] }
                }
                else -> list.filter { it.categoryId == cat }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Langues repérées dans la playlist. Calculées seulement quand les réglages les affichent ; null = en cours. */
    val languageOptions: StateFlow<List<LangOption>?> =
        combine(liveShelf, vodShelf, seriesShelf, prefs.map { it.splitEnglish }.distinctUntilChanged()) { l, v, s, split ->
            Languages.options(listOf(l, v, s), split,
                { when (it) { is LiveChannel -> it.categoryId; is VodItem -> it.categoryId; is Series -> it.categoryId; else -> null } },
                { when (it) { is LiveChannel -> it.name; is VodItem -> it.name; is Series -> it.name; else -> "" } })
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val seriesInfoCache = mutableMapOf<Int, SeriesInfo>()
    val seriesInfo = MutableStateFlow<SeriesInfo?>(null)
    val seriesInfoError = MutableStateFlow<String?>(null)

    // ---------------- Accueil
    /** Catégories verrouillées, sans tenir compte des déverrouillages : l'accueil ne montre jamais leur contenu. */
    private fun lockedIds(kind: String, cats: List<Category>, p: ProfilePrefs, g: GlobalPrefs): Set<String> =
        cats.filter { c ->
            val key = "$kind:${c.id}"
            key in p.lockedCategories || key in p.hiddenCategories || (g.lockAdult && Smart.isAdultCategory(c.name))
        }.map { it.id }.toSet()

    /** Vos chaînes : la dernière regardée, puis « Pour vous », puis les favoris ; à défaut, le début de la liste. */
    val homeChannels: StateFlow<List<LiveChannel>> =
        combine(liveShelf, prefs, global, premium) { shelf, p, g, prem ->
            val locked = lockedIds("live", shelf.allCats, p, g)
            val open = shelf.items.filter { it.categoryId !in locked }
            val byId = shelf.all.filter { it.categoryId !in locked }.associateBy { it.id }
            val forYou = if (prem) Smart.forYou(p.watchStats, Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).filter(open.mapTo(HashSet()) { it.id }::contains) else emptyList()
            val mine = (listOfNotNull(p.lastChannelId) + forYou + p.favorites).distinct().mapNotNull { byId[it] }
            (if (mine.size >= 4) mine else (mine + open.take(12)).distinctBy { it.id }).take(20)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Films et séries à finir (un seul épisode par série), hors catégories verrouillées. */
    val continueWatching: StateFlow<List<WatchProgress>> =
        combine(progress, combine(allVod, rawVodCategories) { a, b -> a to b },
            combine(allSeries, rawSeriesCategories) { a, b -> a to b }, prefs, global) { prog, (vods, vodCats), (sers, serCats), p, g ->
            val lockedVod = lockedIds("vod", vodCats, p, g)
            val lockedSer = lockedIds("series", serCats, p, g)
            val okVod = vods.filter { it.categoryId !in lockedVod }.map { "movie:${it.id}" }.toSet()
            val okSer = sers.filter { it.categoryId !in lockedSer }.map { it.id }.toSet()
            prog.filter { it.isResumable && (it.key in okVod || it.seriesId in okSer) }
                .distinctBy { it.seriesId?.let { id -> "series:$id" } ?: it.key }.take(20)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val recentMovies: StateFlow<List<VodItem>> = combine(vodShelf, prefs, global) { shelf, p, g ->
        val locked = lockedIds("vod", shelf.cats, p, g)
        shelf.items.filter { it.categoryId !in locked && it.poster != null }.sortedByDescending { it.added ?: 0 }.take(20)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val recentSeries: StateFlow<List<Series>> = combine(seriesShelf, prefs, global) { shelf, p, g ->
        val locked = lockedIds("series", shelf.cats, p, g)
        shelf.items.filter { it.categoryId !in locked && it.cover != null }.sortedByDescending { it.updated ?: 0 }.take(20)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Reprend un film là où il s'était arrêté, ou ouvre la fiche de la série sur le bon épisode. */
    fun resume(p: WatchProgress) {
        val sid = p.seriesId
        if (sid != null) allSeries.value.firstOrNull { it.id == sid }?.let(::openSeries)
        else allVod.value.firstOrNull { "movie:${it.id}" == p.key }?.let(::openVod)
    }

    // ---------------- Guide
    /** Guide court (en cours + à suivre) par identifiant de chaîne. */
    val epg = MutableStateFlow<Map<Int, List<EpgEntry>>>(emptyMap())
    private val epgFetchedAt = mutableMapOf<Int, Long>()
    /** Programmes par identifiant EPG de chaîne, sur quelques jours autour de maintenant. */
    val fullEpg = MutableStateFlow<Map<String, List<EpgEntry>>>(emptyMap())
    val guideStatus = MutableStateFlow<String?>(null)

    fun programsFor(channel: LiveChannel): List<EpgEntry> =
        channel.epgChannelId?.let { fullEpg.value[it] } ?: epg.value[channel.id].orEmpty()

    /** Émissions sportives en cours et à venir (48 h), tirées du guide complet. */
    val sport: StateFlow<List<Pair<LiveChannel, EpgEntry>>> = combine(fullEpg, liveShelf) { guide, shelf ->
        val now = System.currentTimeMillis() / 1000
        val byEpg = shelf.items.filter { !it.epgChannelId.isNullOrBlank() }.groupBy { it.epgChannelId!! }
        val out = ArrayList<Pair<LiveChannel, EpgEntry>>()
        for ((id, list) in guide) {
            val ch = byEpg[id]?.firstOrNull() ?: continue
            for (e in list) {
                if (e.end > now && e.start < now + 48 * 3600 && Smart.isSport(e.title, ch.name, e.description)) out += ch to e
            }
        }
        out.sortedWith(compareBy({ it.second.start }, { it.first.number }))
            .distinctBy { "${Smart.normalize(it.second.title)}@${it.second.start}" } // même match sur plusieurs chaînes
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // ---------------- Rappels
    val reminderAlert = MutableStateFlow<Reminder?>(null)

    fun hasReminder(ch: LiveChannel, e: EpgEntry) = prefs.value.reminders.any { it.channelId == ch.id && it.start == e.start }

    fun toggleReminder(ch: LiveChannel, e: EpgEntry) {
        val exists = hasReminder(ch, e)
        if (!exists && !premium.value) { premiumPrompt.value = "Les rappels"; return }
        updatePrefs { p ->
            p.copy(reminders = if (exists) p.reminders.filterNot { it.channelId == ch.id && it.start == e.start }
            else p.reminders + Reminder(ch.id, ch.name, e.title, e.start, e.end))
        }
        toast.value = if (exists) "Rappel retiré" else "Rappel posé : « ${e.title} » à ${clock(e.start)}"
    }

    fun removeReminder(r: Reminder) = updatePrefs { p -> p.copy(reminders = p.reminders - r) }

    fun watchReminder(r: Reminder) {
        reminderAlert.value = null
        allChannels.value.firstOrNull { it.id == r.channelId }?.let(::watchChannel)
    }

    // ---------------- Minuterie de veille
    val sleepAt = MutableStateFlow<Long?>(null)

    fun setSleepTimer(minutes: Int?) {
        if (minutes != null && !premium.value) { premiumPrompt.value = "La minuterie de veille"; return }
        sleepAt.value = minutes?.let { System.currentTimeMillis() + it * 60_000L }
        toast.value = if (minutes == null) "Minuterie désactivée" else "Arrêt de la lecture dans $minutes min"
    }

    // ---------------- Recherche
    val searchQuery = MutableStateFlow("")
    val searchResults = MutableStateFlow(SearchResults())
    private var searchJob: Job? = null

    /** Dernière chaîne regardée : sert à replacer le focus au retour et au démarrage. */
    val lastChannelId = MutableStateFlow<Int?>(null)
    /** Demande à l'écran affiché de prendre le focus (démarrage, choix dans le menu, retour du lecteur). */
    val restoreFocus = MutableStateFlow(true)
    /** Dernière affiche survolée par rubrique (« vod », « series ») : on y revient après la lecture. */
    val lastPoster = mutableMapOf<String, Int>()

    /** Ouvre une rubrique du menu et y place le focus. */
    fun openSection(s: Section) { section.value = s; restoreFocus.value = true }

    fun setStartOnTv(on: Boolean) = updateGlobal { it.copy(startOnTv = on) }

    // ---------------- Télécommande web (téléphone)
    private var webRemote: WebRemote? = null
    val webRemoteInfo = MutableStateFlow<String?>(null)

    private val startup: Job

    init {
        startup = viewModelScope.launch {
            store.migrate()
            global.value = store.globalPrefs()
            val list = store.profiles()
            profiles.value = list
            val active = list.firstOrNull { it.id == store.activeProfileId() } ?: list.firstOrNull()
            val creds = active?.let(store::credentials)
            crashReport.value = CrashReporter.takeReport(getApplication(), listOfNotNull(creds?.password, creds?.username))
            if (active == null || creds == null) screen.value = Screen.Login() else activate(active, creds)
            if (global.value.webRemote && premium.value) startWebRemote()
            billing.refresh()
        }
        // Boucle légère : rappels et minuterie.
        viewModelScope.launch {
            while (true) {
                delay(15_000)
                val now = System.currentTimeMillis() / 1000
                val due = prefs.value.reminders.firstOrNull { it.start - now in -120..60 }
                if (due != null && reminderAlert.value == null) {
                    reminderAlert.value = due
                    updatePrefs { p -> p.copy(reminders = p.reminders - due) }
                }
                // Rappels dépassés depuis longtemps : nettoyage.
                if (prefs.value.reminders.any { it.end < now }) updatePrefs { p -> p.copy(reminders = p.reminders.filter { it.end >= now }) }
                sleepAt.value?.let { at ->
                    if (System.currentTimeMillis() >= at) {
                        sleepAt.value = null
                        if (screen.value is Screen.PlayLive || screen.value is Screen.PlayVod) backToHome()
                        playerManager.stop()
                        toast.value = "Minuterie : lecture arrêtée. Bonne nuit !"
                    }
                }
            }
        }
        // Chaînes en panne : un échec de lecture est noté, une lecture réussie l'efface.
        viewModelScope.launch {
            playerManager.error.collect { err ->
                val id = currentLiveId ?: return@collect
                if (err != null) updatePrefs { p -> p.copy(failedChannels = p.failedChannels + (id to System.currentTimeMillis() / 1000)) }
            }
        }
        viewModelScope.launch {
            playerManager.readyCount.collect {
                val id = currentLiveId ?: return@collect
                if (id in prefs.value.failedChannels) updatePrefs { p -> p.copy(failedChannels = p.failedChannels - id) }
            }
        }
    }

    private fun updatePrefs(f: (ProfilePrefs) -> ProfilePrefs) {
        val next = f(prefs.value)
        prefs.value = next
        val id = profileId
        if (id.isNotEmpty()) viewModelScope.launch { store.saveProfilePrefs(id, next) }
    }

    private fun updateGlobal(f: (GlobalPrefs) -> GlobalPrefs) {
        val next = f(global.value)
        global.value = next
        viewModelScope.launch { store.saveGlobalPrefs(next) }
    }

    fun setPreviewOnHover(on: Boolean) = updateGlobal { it.copy(previewOnHover = on) }
    fun setLockAdult(on: Boolean) = updateGlobal { it.copy(lockAdult = on) }
    fun setHideFailed(on: Boolean) = updateGlobal { it.copy(hideFailedChannels = on) }

    // ---------------- Playlists
    /** Charge une playlist : vide l'état de la précédente puis lit cache et réglages de celle-ci. */
    private suspend fun activate(p: Profile, creds: Credentials) {
        playerManager.stop()
        loadJob?.cancel()
        resetContent()
        profileId = p.id
        activeProfile.value = p
        store.setActive(p.id)
        val app = getApplication<Application>()
        cache = JsonCache(File(app.cacheDir, "xtream/${p.id}"))
        progressStore = withContext(Dispatchers.IO) { ProgressStore(File(app.filesDir, "progress-${p.id}.json")) }
        progress.value = progressStore.all()
        prefs.value = store.profilePrefs(p.id)
        lastChannelId.value = prefs.value.lastChannelId
        selectedLiveCategory.value = if (prefs.value.favorites.isNotEmpty()) FAVORITES else null
        client = XtreamClient(http, creds)
        restoreFocus.value = true
        section.value = if (global.value.startOnTv) Section.LIVE else Section.HOME
        screen.value = Screen.Home
        loadContent()
    }

    private fun resetContent() {
        client = null
        account.value = null
        rawLiveCategories.value = emptyList(); allChannels.value = emptyList()
        rawVodCategories.value = emptyList(); allVod.value = emptyList()
        rawSeriesCategories.value = emptyList(); allSeries.value = emptyList(); seriesInfoCache.clear()
        selectedLiveCategory.value = null; selectedVodCategory.value = null; selectedSeriesCategory.value = null
        epg.value = emptyMap(); epgFetchedAt.clear(); fullEpg.value = emptyMap(); guideStatus.value = null
        searchResults.value = SearchResults(); searchQuery.value = ""
        unlocked.clear(); lastPoster.clear()
        loadError.value = null
    }

    fun switchProfile(p: Profile) {
        if (p.id == profileId) return
        val creds = store.credentials(p) ?: run { toast.value = "Identifiants illisibles : ajoutez à nouveau cette playlist"; return }
        viewModelScope.launch { activate(p, creds) }
    }

    fun startAddingPlaylist() {
        if (profiles.value.isNotEmpty() && !premium.value) { premiumPrompt.value = "Plusieurs playlists"; return }
        loginError.value = null; screen.value = Screen.Login(adding = true) }

    fun cancelLogin() { if (client != null) { restoreFocus.value = true; screen.value = Screen.Home } }

    fun login(server: String, username: String, password: String) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            loginError.value = null
            try {
                val creds = XtreamClient.parseUserInput(server, username, password)
                val acc = XtreamClient(http, creds).authenticate()
                val profile = store.addProfile(creds)
                profiles.value = store.profiles()
                activate(profile, creds)
                account.value = acc
            } catch (e: Exception) {
                loginError.value = e.message ?: "Connexion impossible"
            } finally {
                busy.value = false
            }
        }
    }

    /** Supprime la playlist active et ses données ; passe à la suivante s'il y en a une. */
    fun removeActiveProfile() {
        val id = profileId
        viewModelScope.launch {
            playerManager.stop()
            loadJob?.cancel()
            withContext(Dispatchers.IO) { cache.clear(); progressStore.clear() }
            store.removeProfile(id)
            profiles.value = store.profiles()
            resetContent()
            profileId = ""
            activeProfile.value = null
            prefs.value = ProfilePrefs()
            progress.value = emptyList()
            val next = profiles.value.firstOrNull()
            val creds = next?.let(store::credentials)
            if (next != null && creds != null) activate(next, creds) else screen.value = Screen.Login()
        }
    }

    fun refresh() = loadContent()

    /** Force le retéléchargement du guide complet. */
    fun refreshGuide() {
        val c = client ?: return
        viewModelScope.launch { loadGuide(c, force = true) }
    }

    private var loadJob: Job? = null

    private fun loadContent() {
        val c = client ?: return
        if (loadJob?.isActive == true) return
        loadError.value = null
        // Chargements l'un après l'autre (chaînes d'abord) pour limiter la mémoire utilisée.
        loadJob = viewModelScope.launch {
            loading.value = true
            try {
                load(c, "live_categories", "get_live_categories", { s: java.io.InputStream -> XtreamClient.parseCategories(s) }) { rawLiveCategories.value = it }
                load(c, "live_streams", "get_live_streams", { s: java.io.InputStream -> XtreamClient.parseLiveStreams(s) }) { allChannels.value = it }
                runCatching { c.authenticate() }.onSuccess { account.value = it }
                load(c, "vod_categories", "get_vod_categories", { s: java.io.InputStream -> XtreamClient.parseCategories(s) }) { rawVodCategories.value = it }
                load(c, "vod_streams", "get_vod_streams", { s: java.io.InputStream -> XtreamClient.parseVodStreams(s) }) { allVod.value = it }
                load(c, "series_categories", "get_series_categories", { s: java.io.InputStream -> XtreamClient.parseCategories(s) }) { rawSeriesCategories.value = it }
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
        val file = File(getApplication<Application>().cacheDir, "xtream/$profileId/xmltv.xml")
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
            if (e is CancellationException) throw e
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
            if (e is CancellationException) throw e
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

    // ---------------- Direct
    private var currentLiveId: Int? = null

    fun openLive(index: Int) { channels.value.getOrNull(index)?.let { screen.value = Screen.PlayLive(it.id) } }

    /** Liste de zapping : la catégorie affichée si elle contient la chaîne, sinon toutes les chaînes. */
    fun zapList(channelId: Int): List<LiveChannel> =
        channels.value.takeIf { l -> l.any { it.id == channelId } }
            ?: liveShelf.value.items.takeIf { l -> l.any { it.id == channelId } } ?: allChannels.value

    fun playLive(channel: LiveChannel) {
        val c = client ?: return
        currentLiveId = channel.id
        lastChannelId.value = channel.id
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        updatePrefs { p ->
            val key = Smart.statKey(channel.id, hour)
            p.copy(lastChannelId = channel.id, watchStats = p.watchStats + (key to (p.watchStats[key] ?: 0) + 1))
        }
        playerManager.play(c.liveUrl(channel.id, prefs.value.liveFormat))
    }

    /** Aperçu dans le panneau d'infos : même lecteur, donc aucune connexion supplémentaire. */
    fun preview(channel: LiveChannel) {
        val c = client ?: return
        if (!global.value.previewOnHover || !premium.value) return
        currentLiveId = channel.id
        playerManager.play(c.liveUrl(channel.id, prefs.value.liveFormat))
    }

    fun stopPreview() {
        if (screen.value == Screen.Home) { playerManager.stop(); currentLiveId = null }
    }

    /** Bascule TS ↔ HLS : certains fournisseurs sont plus stables avec l'un ou l'autre. */
    fun toggleLiveFormat(): String {
        val next = if (prefs.value.liveFormat == "ts") "m3u8" else "ts"
        updatePrefs { it.copy(liveFormat = next) }
        return next
    }

    /** Ouvre une chaîne en direct depuis le guide, le sport ou la recherche. */
    fun watchChannel(channel: LiveChannel) { screen.value = Screen.PlayLive(channel.id) }

    // ---------------- Films, épisodes, replays
    fun openVod(item: VodItem) {
        val c = client ?: return
        val cat = rawVodCategories.value.firstOrNull { it.id == item.categoryId }
        withPin("vod", cat) {
            openPlayable(Playable("movie:${item.id}", item.name, null, item.poster, c.vodUrl(item), resumable = true))
        }
    }

    fun openPlayable(p: Playable) {
        currentLiveId = null
        screen.value = Screen.PlayVod(p)
        playerManager.play(p.url, force = true)
        // Reprise automatique là où on s'était arrêté.
        progressStore.get(p.key)?.takeIf { p.resumable && it.isResumable }?.let { playerManager.player.seekTo(it.positionMs) }
    }

    fun resumePositionFor(key: String): WatchProgress? = progressStore.get(key)

    /** Appelé régulièrement par le lecteur et à la sortie. */
    fun saveProgress(p: Playable, positionMs: Long, durationMs: Long) {
        if (!p.resumable || durationMs <= 0) return
        val store = progressStore
        viewModelScope.launch(Dispatchers.IO) {
            store.put(WatchProgress(p.key, p.title, p.subtitle, p.poster, positionMs, durationMs,
                System.currentTimeMillis(), p.seriesId))
            if (store === progressStore) progress.value = store.all()
        }
    }

    fun openSeries(s: Series) {
        val cat = rawSeriesCategories.value.firstOrNull { it.id == s.categoryId }
        withPin("series", cat) {
            screen.value = Screen.SeriesDetail(s)
            seriesInfoError.value = null
            seriesInfo.value = seriesInfoCache[s.id]
            val c = client ?: return@withPin
            viewModelScope.launch {
                runCatching { c.seriesInfo(s.id) }
                    .onSuccess { seriesInfoCache[s.id] = it; seriesInfo.value = it
                        if (it.seasons.isEmpty()) seriesInfoError.value = "Aucun épisode disponible." }
                    .onFailure { if (seriesInfo.value == null) seriesInfoError.value = it.message }
            }
        }
    }

    private fun episodePlayable(s: Series, ep: Episode): Playable? {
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

    fun backFromSeries() { restoreFocus.value = true; screen.value = Screen.Home }

    fun canReplay(channel: LiveChannel, e: EpgEntry): Boolean {
        val now = System.currentTimeMillis() / 1000
        val days = channel.catchupDays.coerceAtLeast(1)
        return channel.hasCatchup && e.start < now && e.start > now - days * 86_400L
    }

    fun playReplay(channel: LiveChannel, e: EpgEntry) {
        val c = client ?: return
        val url = c.replayUrl(channel.id, e.start, e.end, account.value?.serverTimezone)
        openPlayable(Playable("replay:${channel.id}:${e.start}", e.title, "${channel.name} · ${clock(e.start, long = true)}",
            channel.logo, url, resumable = false))
    }

    private fun clock(sec: Long, long: Boolean = false) =
        java.text.SimpleDateFormat(if (long) "EEE d MMM HH:mm" else "HH:mm", java.util.Locale.FRANCE).format(java.util.Date(sec * 1000))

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
            delay(250) // attend la fin de la frappe
            val needle = Smart.normalize(q)
            fun match(s: String) = Smart.normalize(s).contains(needle)
            val lockedLive = rawLiveCategories.value.filter { isLocked("live", it) }.map { it.id }.toSet()
            val lockedVod = rawVodCategories.value.filter { isLocked("vod", it) }.map { it.id }.toSet()
            val lockedSeries = rawSeriesCategories.value.filter { isLocked("series", it) }.map { it.id }.toSet()
            val channels = liveShelf.value.items.filter { it.categoryId !in lockedLive }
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
                movies = vodShelf.value.items.asSequence().filter { it.categoryId !in lockedVod && match(it.name) }.take(40).toList(),
                series = seriesShelf.value.items.asSequence().filter { it.categoryId !in lockedSeries && match(it.name) }.take(40).toList(),
            )
        }
    }

    /** Retient la recherche en cours quand elle a servi à ouvrir quelque chose. */
    fun rememberSearch() {
        val q = searchQuery.value.trim()
        if (q.length >= 2) updatePrefs { p ->
            p.copy(recentSearches = (listOf(q) + p.recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(6))
        }
    }

    fun clearRecentSearches() = updatePrefs { it.copy(recentSearches = emptyList()) }

    /** Recherche envoyée depuis le téléphone. */
    fun remoteSearch(q: String) {
        if (screen.value !is Screen.Home) backToHome()
        openSection(Section.SEARCH)
        search(q)
    }

    // ---------------- Sauvegarde / restauration (via la télécommande web)
    fun exportBackup(): String = json.encodeToString(Backup(prefs = prefs.value, progress = progress.value))

    fun importBackup(text: String): Result<Unit> = runCatching {
        val b = json.decodeFromString<Backup>(text)
        require(b.app == "Canapé") { "Ce fichier n'est pas une sauvegarde Canapé" }
        updatePrefs { b.prefs }
        leaveCategories()
        val store = progressStore
        b.progress.forEach(store::put)
        progress.value = store.all()
        toast.value = "Réglages restaurés"
    }

    fun setWebRemote(on: Boolean) {
        if (on && !premium.value) { premiumPrompt.value = "La télécommande sur le téléphone"; return }
        updateGlobal { it.copy(webRemote = on) }
        if (on) startWebRemote() else { webRemote?.stop(); webRemote = null; webRemoteInfo.value = null }
    }

    private fun startWebRemote() {
        if (webRemote != null) return
        val remote = WebRemote(this, viewModelScope)
        runCatching { remote.start() }
            .onSuccess { webRemote = remote; webRemoteInfo.value = remote.address() }
            .onFailure { webRemoteInfo.value = "Impossible de démarrer : ${it.message}" }
    }

    fun backToHome() {
        playerManager.stop()
        currentLiveId = null
        restoreFocus.value = true
        screen.value = Screen.Home
    }

    /** Remplit l'app sans serveur, pour les tests d'interface (retiré des versions publiées par R8). */
    internal fun showDemo(
        cats: List<Category>, chans: List<LiveChannel>, guide: Map<String, List<EpgEntry>>,
        movieCats: List<Category>, movies: List<VodItem>, seriesCats: List<Category>, shows: List<Series>,
        infos: Map<Int, SeriesInfo>, watched: List<WatchProgress>, p: ProfilePrefs,
    ) {
        startup.cancel() // sinon la lecture des réglages, plus lente, ramènerait à la connexion
        prefs.value = p
        rawLiveCategories.value = cats; allChannels.value = chans; fullEpg.value = guide
        rawVodCategories.value = movieCats; allVod.value = movies
        rawSeriesCategories.value = seriesCats; allSeries.value = shows; seriesInfoCache.putAll(infos)
        progress.value = watched
        lastChannelId.value = p.lastChannelId
        restoreFocus.value = true
        screen.value = Screen.Home
    }

    override fun onCleared() {
        webRemote?.stop()
        playerManager.release()
    }
}
