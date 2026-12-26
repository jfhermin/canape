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
import com.canape.tv.data.GuideStore
import com.canape.tv.data.LangChoice
import com.canape.tv.data.LangOption
import com.canape.tv.data.Languages
import com.canape.tv.data.ListStore
import com.canape.tv.data.LiveChannel
import com.canape.tv.data.Parsed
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
import com.canape.tv.data.Work
import com.canape.tv.data.XtreamClient
import com.canape.tv.player.PlayerManager
import com.canape.tv.premium.createBilling
import com.canape.tv.remote.WebRemote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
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

/** Ce qui rend une catégorie visible ou non. Regroupé pour ne recalculer les listes que si l'un des réglages change. */
private data class Locks(val locked: Set<String>, val hidden: Set<String>, val lockAdult: Boolean, val unlocked: Set<String>) {
    /** Catégories verrouillées, moins celles déverrouillées pendant cette session. */
    fun closed(kind: String, cats: List<Category>): Set<String> = cats.filter { c ->
        val key = "$kind:${c.id}"
        key !in unlocked && (key in locked || (lockAdult && Smart.isAdultCategory(c.name)))
    }.mapTo(HashSet()) { it.id }

    /** Verrouillées ou masquées, sans tenir compte des déverrouillages : l'accueil ne montre jamais leur contenu. */
    fun kept(kind: String, cats: List<Category>): Set<String> = cats.filter { c ->
        val key = "$kind:${c.id}"
        key in locked || key in hidden || (lockAdult && Smart.isAdultCategory(c.name))
    }.mapTo(HashSet()) { it.id }
}

/** Réglages dont dépend la liste des chaînes affichée. */
private data class LiveView(val category: String?, val favorites: List<Int>, val stats: Map<String, Int>, val failed: Map<Int, Long>)

/** Listes relues du serveur au bout de ce délai, ou tout de suite avec « Actualiser ». */
private const val LISTS_MAX_AGE = 6 * 3600_000L
private const val GUIDE_MAX_AGE = 12 * 3600_000L

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val store = SettingsStore(app)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private var client: XtreamClient? = null
    /**
     * Toutes les listes affichées sont calculées ici, hors du fil d'affichage : trier 100 000 films
     * sur ce dernier figeait l'écran à chaque changement de réglage ou de position de lecture.
     */
    private val compute: CoroutineScope = viewModelScope + Dispatchers.Default

    // Données propres à la playlist active
    private var profileId: String = ""
    private var lists = ListStore(File(app.noBackupFilesDir, "listes/none"))
    private var guideStore = GuideStore(File(app.noBackupFilesDir, "listes/none/guide.bin"))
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
    private val unlocked = MutableStateFlow<Set<String>>(emptySet())
    /** Demande de code en cours : action à exécuter si le code est bon. */
    val pinRequest = MutableStateFlow<(() -> Unit)?>(null)

    fun isLocked(kind: String, cat: Category): Boolean {
        val key = "$kind:${cat.id}"
        if (key in unlocked.value) return false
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
        pinRequest.value = { unlocked.update { it + "$kind:${cat.id}" }; action() }
    }

    fun checkPin(pin: String): Boolean {
        val ok = global.value.pinHash == SettingsStore.hashPin(pin)
        if (ok) { val a = pinRequest.value; pinRequest.value = null; a?.invoke() }
        return ok
    }

    fun setPin(pin: String?) = updateGlobal { it.copy(pinHash = pin?.let(SettingsStore::hashPin)) }

    /**
     * Les listes se calculent à côté de l'affichage : une liste peut arriver avant les réglages posés juste avant elle.
     * Les calculs relisent donc toujours les réglages du moment ; ces flux ne servent qu'à les relancer.
     */
    private fun locksNow() = prefs.value.let { Locks(it.lockedCategories, it.hiddenCategories, global.value.lockAdult, unlocked.value) }
    private val locks: Flow<Locks> = combine(prefs, global, unlocked) { _, _, _ -> locksNow() }.distinctUntilChanged()

    /**
     * Quand on fait défiler les catégories en gardant la touche enfoncée, seule la dernière est préparée.
     * Un appui isolé n'attend pas.
     */
    private fun <T> Flow<T>.skipWhileScrolling(category: (T) -> String?): Flow<T> {
        var last: String? = null
        var changedAt = 0L
        return transformLatest { v ->
            val c = category(v)
            if (c != last) {
                val now = System.nanoTime() / 1_000_000
                val scrolling = now - changedAt < 200
                last = c; changedAt = now
                if (scrolling) delay(120)
            }
            emit(v)
        }
    }

    // ---------------- Catégories (masquées, épinglées, verrouillées)
    /** Seuls les réglages utiles au rangement, pour ne pas tout refaire à chaque chaîne regardée. */
    private val arrangement: Flow<ProfilePrefs> = prefs
        .map { ProfilePrefs(hiddenCategories = it.hiddenCategories, pinnedCategories = it.pinnedCategories) }.distinctUntilChanged()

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
        combine(cats, items, langChoice) { _, _, _ -> Languages.filter(cats.value, items.value, prefs.value.langChoice, categoryId, name) }
            .stateIn(compute, SharingStarted.Eagerly, Shelf.empty())

    fun toggleLanguage(code: String) = updateLanguages { it.copy(codes = if (code in it.codes) it.codes - code else it.codes + code) }
    fun clearLanguages() = updateLanguages { it.copy(codes = emptySet()) }
    fun setShowUntagged(on: Boolean) = updateLanguages { it.copy(showUntagged = on) }
    fun setSplitEnglish(on: Boolean) = updateLanguages { Languages.withSplit(it, on) }

    private fun updateLanguages(f: (LangChoice) -> LangChoice) {
        updatePrefs { p -> f(p.langChoice).let { p.copy(languages = it.codes, showUntagged = it.showUntagged, splitEnglish = it.splitEnglish) } }
        leaveCategories()
        rereadGuide()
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
    val liveCategories: StateFlow<List<Category>> = combine(liveShelf, arrangement) { s, p -> arrange("live", s.cats, p) }
        .stateIn(compute, SharingStarted.Eagerly, emptyList())
    val allLiveCategories: StateFlow<List<Category>> = rawLiveCategories
    val selectedLiveCategory = MutableStateFlow<String?>(null) // null = toutes, FAVORITES, FOR_YOU
    private val liveView: Flow<LiveView> = combine(selectedLiveCategory, prefs, global) { cat, p, g ->
        LiveView(cat, if (cat == FAVORITES) p.favorites else emptyList(), if (cat == FOR_YOU) p.watchStats else emptyMap(),
            if (g.hideFailedChannels) p.failedChannels else emptyMap())
    }.distinctUntilChanged()
    val channels: StateFlow<List<LiveChannel>> =
        combine(liveShelf, liveView.skipWhileScrolling { it.category }, locks) { shelf, view, _ ->
            val l = locksNow()
            val hidden = l.hidden.filter { it.startsWith("live:") }.mapTo(HashSet()) { it.removePrefix("live:") }
            val dayAgo = System.currentTimeMillis() / 1000 - 86_400
            fun List<LiveChannel>.visible(out: Set<String>): List<LiveChannel> =
                if (out.isEmpty() && view.failed.isEmpty()) this
                else filter { it.categoryId !in out && (view.failed[it.id] ?: 0) <= dayAgo }
            when (val cat = view.category) {
                // « Toutes » exclut les catégories verrouillées.
                null -> shelf.items.visible(hidden + l.closed("live", shelf.cats))
                // Un favori reste visible quelle que soit sa langue : il a été choisi un par un.
                FAVORITES -> shelf.all.pick(view.favorites) { it.id }
                FOR_YOU -> shelf.items.pick(Smart.forYou(view.stats, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))) { it.id }
                else -> shelf.byCategory[cat].orEmpty().visible(hidden)
            }
        }.stateIn(compute, SharingStarted.Eagerly, emptyList())

    /** Les éléments demandés, dans l'ordre demandé, en un seul passage sur la liste. */
    private fun <T> List<T>.pick(ids: List<Int>, id: (T) -> Int): List<T> {
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toHashSet()
        val found = HashMap<Int, T>()
        for (it in this) if (id(it) in wanted) found[id(it)] = it
        return ids.mapNotNull { found[it] }
    }

    val favorites: StateFlow<Set<Int>> = prefs.map { it.favorites }.distinctUntilChanged().map { it.toSet() }
        .stateIn(compute, SharingStarted.Eagerly, emptySet())
    val failedChannels: StateFlow<Map<Int, Long>> = prefs.map { it.failedChannels }.distinctUntilChanged()
        .stateIn(compute, SharingStarted.Eagerly, emptyMap())
    val hasForYou: StateFlow<Boolean> = combine(prefs, premium) { p, prem ->
        prem && Smart.forYou(p.watchStats, Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).isNotEmpty()
    }.stateIn(compute, SharingStarted.Eagerly, false)

    fun toggleFavorite(channel: LiveChannel) = updatePrefs { p ->
        p.copy(favorites = if (channel.id in p.favorites) p.favorites - channel.id else p.favorites + channel.id)
    }

    // ---------------- Films
    private val rawVodCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allVod = MutableStateFlow<List<VodItem>>(emptyList())
    private val vodShelf = shelf(rawVodCategories, allVod, { it.categoryId }, { it.name })
    val vodCategories: StateFlow<List<Category>> = combine(vodShelf, arrangement) { s, p -> arrange("vod", s.cats, p) }
        .stateIn(compute, SharingStarted.Eagerly, emptyList())
    val selectedVodCategory = MutableStateFlow<String?>(null)
    /** Films et épisodes commencés, du plus récent au plus ancien. */
    val progress = MutableStateFlow<List<WatchProgress>>(emptyList())

    /** Catégorie ouverte et, pour « Reprendre » seulement, les lectures en cours : les enregistrer ne refait pas les autres listes. */
    private fun opened(selected: Flow<String?>): Flow<Pair<String?, List<WatchProgress>>> =
        combine(selected, progress) { cat, prog -> cat to if (cat == RESUME) prog else emptyList() }
            .distinctUntilChanged().skipWhileScrolling { it.first }

    val vod: StateFlow<List<VodItem>> =
        combine(vodShelf, opened(selectedVodCategory), locks) { shelf, (cat, prog), _ ->
            val l = locksNow()
            when (cat) {
                null -> l.closed("vod", shelf.cats).let { out -> if (out.isEmpty()) shelf.items else shelf.items.filter { it.categoryId !in out } }
                RESUME -> shelf.all.pick(prog.filter { it.isResumable && it.key.startsWith("movie:") }
                    .mapNotNull { it.key.removePrefix("movie:").toIntOrNull() }) { it.id }
                else -> shelf.byCategory[cat].orEmpty()
            }
        }.stateIn(compute, SharingStarted.Eagerly, emptyList())

    // ---------------- Séries
    private val rawSeriesCategories = MutableStateFlow<List<Category>>(emptyList())
    private val allSeries = MutableStateFlow<List<Series>>(emptyList())
    private val seriesShelf = shelf(rawSeriesCategories, allSeries, { it.categoryId }, { it.name })
    val seriesCategories: StateFlow<List<Category>> = combine(seriesShelf, arrangement) { s, p -> arrange("series", s.cats, p) }
        .stateIn(compute, SharingStarted.Eagerly, emptyList())
    val selectedSeriesCategory = MutableStateFlow<String?>(null)
    val series: StateFlow<List<Series>> =
        combine(seriesShelf, opened(selectedSeriesCategory), locks) { shelf, (cat, prog), _ ->
            val l = locksNow()
            when (cat) {
                null -> l.closed("series", shelf.cats).let { out -> if (out.isEmpty()) shelf.items else shelf.items.filter { it.categoryId !in out } }
                RESUME -> shelf.all.pick(prog.mapNotNull { it.seriesId }.distinct()) { it.id }
                else -> shelf.byCategory[cat].orEmpty()
            }
        }.stateIn(compute, SharingStarted.Eagerly, emptyList())

    /** Langues repérées dans la playlist. Calculées seulement quand les réglages les affichent ; null = en cours. */
    val languageOptions: StateFlow<List<LangOption>?> =
        combine(liveShelf, vodShelf, seriesShelf, prefs.map { it.splitEnglish }.distinctUntilChanged()) { l, v, s, split ->
            Languages.options(listOf(l, v, s), split,
                { when (it) { is LiveChannel -> it.categoryId; is VodItem -> it.categoryId; is Series -> it.categoryId; else -> null } },
                { when (it) { is LiveChannel -> it.name; is VodItem -> it.name; is Series -> it.name; else -> "" } })
        }.stateIn(compute, SharingStarted.WhileSubscribed(5_000), null)

    private val seriesInfoCache = mutableMapOf<Int, SeriesInfo>()
    val seriesInfo = MutableStateFlow<SeriesInfo?>(null)
    val seriesInfoError = MutableStateFlow<String?>(null)

    // ---------------- Accueil
    /** Ce que l'accueil retient des réglages : dernière chaîne, favoris et habitudes. */
    private val habits: Flow<ProfilePrefs> = prefs
        .map { ProfilePrefs(lastChannelId = it.lastChannelId, favorites = it.favorites, watchStats = it.watchStats) }.distinctUntilChanged()

    /** Vos chaînes : la dernière regardée, puis « Pour vous », puis les favoris ; à défaut, le début de la liste. */
    val homeChannels: StateFlow<List<LiveChannel>> =
        combine(liveShelf, habits, locks, premium) { shelf, _, _, prem ->
            val p = prefs.value
            val l = locksNow()
            val locked = l.kept("live", shelf.allCats)
            val forYou = if (prem) shelf.items.pick(Smart.forYou(p.watchStats, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))) { it.id } else emptyList()
            val ids = (listOfNotNull(p.lastChannelId) + forYou.map { it.id } + p.favorites).distinct()
            val mine = shelf.all.pick(ids) { it.id }.filter { it.categoryId !in locked }
            (if (mine.size >= 4) mine
            else (mine + shelf.items.asSequence().filter { it.categoryId !in locked }.take(12)).distinctBy { it.id }).take(20)
        }.stateIn(compute, SharingStarted.Eagerly, emptyList())

    /** Films et séries à finir (un seul épisode par série), hors catégories verrouillées. */
    val continueWatching: StateFlow<List<WatchProgress>> =
        combine(progress, vodShelf, seriesShelf, locks) { prog, vods, sers, _ ->
            val l = locksNow()
            val started = prog.filter { it.isResumable }
            val lockedVod = l.kept("vod", vods.allCats)
            val lockedSer = l.kept("series", sers.allCats)
            val okVod = vods.all.pick(started.mapNotNull { it.key.removePrefix("movie:").toIntOrNull() }) { it.id }
                .filter { it.categoryId !in lockedVod }.mapTo(HashSet()) { "movie:${it.id}" }
            val okSer = sers.all.pick(started.mapNotNull { it.seriesId }.distinct()) { it.id }
                .filter { it.categoryId !in lockedSer }.mapTo(HashSet()) { it.id }
            started.filter { it.key in okVod || it.seriesId in okSer }
                .distinctBy { it.seriesId?.let { id -> "series:$id" } ?: it.key }.take(20)
        }.stateIn(compute, SharingStarted.Eagerly, emptyList())

    val recentMovies: StateFlow<List<VodItem>> = combine(vodShelf, locks) { shelf, _ ->
        val l = locksNow()
        val locked = l.kept("vod", shelf.cats)
        shelf.items.latest({ it.added ?: 0 }) { it.categoryId !in locked && it.poster != null }
    }.stateIn(compute, SharingStarted.Eagerly, emptyList())

    val recentSeries: StateFlow<List<Series>> = combine(seriesShelf, locks) { shelf, _ ->
        val l = locksNow()
        val locked = l.kept("series", shelf.cats)
        shelf.items.latest({ it.updated ?: 0 }) { it.categoryId !in locked && it.cover != null }
    }.stateIn(compute, SharingStarted.Eagerly, emptyList())

    /** Les 20 plus récents, sans trier tout le catalogue. À date égale, l'ordre du fournisseur est gardé. */
    private fun <T> List<T>.latest(date: (T) -> Long, count: Int = 20, keep: (T) -> Boolean): List<T> {
        val top = ArrayList<T>(count + 1)
        for (it in this) {
            if (top.size == count && date(it) <= date(top.last())) continue
            if (!keep(it)) continue
            val at = top.indexOfFirst { t -> date(t) < date(it) }.let { i -> if (i < 0) top.size else i }
            top.add(at, it)
            if (top.size > count) top.removeAt(count)
        }
        return top
    }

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
            val sporty = Smart.isSportChannel(ch.name)
            for (e in list) {
                if (e.end > now && e.start < now + 48 * 3600 && Smart.isSport(e.title, sporty, e.description)) out += ch to e
            }
        }
        out.sortedWith(compareBy({ it.second.start }, { it.first.number }))
            .distinctBy { "${Smart.normalize(it.second.title)}@${it.second.start}" } // même match sur plusieurs chaînes
    }.stateIn(compute, SharingStarted.Lazily, emptyList())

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
            val creds = active?.let { store.credentials(it) }
            crashReport.value = CrashReporter.takeReport(getApplication(), listOfNotNull(creds?.password, creds?.username))
            // Fichiers des versions précédentes, remplacés par les copies compactes.
            launch(Work.dispatcher) { File(getApplication<Application>().cacheDir, "xtream").deleteRecursively() }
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

    private val saveOrder = Mutex()

    private fun updatePrefs(f: (ProfilePrefs) -> ProfilePrefs) {
        val next = f(prefs.value)
        prefs.value = next
        val id = profileId
        if (id.isNotEmpty()) viewModelScope.launch {
            saveOrder.withLock {
                // Un réglage plus récent attend déjà son tour : inutile d'écrire celui-ci.
                if (id != profileId || prefs.value === next) store.saveProfilePrefs(id, next)
            }
        }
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
        val dir = File(app.noBackupFilesDir, "listes/${p.id}")
        lists = ListStore(dir)
        guideStore = GuideStore(File(dir, "guide.bin"))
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

    private fun resetContent() = synchronized(contentLock) {
        content++
        client = null
        account.value = null
        rawLiveCategories.value = emptyList(); allChannels.value = emptyList()
        rawVodCategories.value = emptyList(); allVod.value = emptyList()
        rawSeriesCategories.value = emptyList(); allSeries.value = emptyList(); seriesInfoCache.clear()
        selectedLiveCategory.value = null; selectedVodCategory.value = null; selectedSeriesCategory.value = null
        epg.value = emptyMap(); epgFetchedAt.clear(); fullEpg.value = emptyMap(); guideStatus.value = null
        searchResults.value = SearchResults(); searchQuery.value = ""
        unlocked.value = emptySet(); lastPoster.clear()
        loadError.value = null
    }

    fun switchProfile(p: Profile) {
        if (p.id == profileId) return
        viewModelScope.launch {
            val creds = store.credentials(p)
            if (creds == null) toast.value = "Identifiants illisibles : ajoutez à nouveau cette playlist" else activate(p, creds)
        }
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
            withContext(Dispatchers.IO) { lists.clear(); progressStore.clear() }
            store.removeProfile(id)
            profiles.value = store.profiles()
            resetContent()
            profileId = ""
            activeProfile.value = null
            prefs.value = ProfilePrefs()
            progress.value = emptyList()
            val next = profiles.value.firstOrNull()
            val creds = next?.let { store.credentials(it) }
            if (next != null && creds != null) activate(next, creds) else screen.value = Screen.Login()
        }
    }

    /** « Actualiser » : redemande tout au serveur, même si les listes sont récentes. */
    fun refresh() = loadContent(force = true)

    /** Force le retéléchargement du guide complet. */
    fun refreshGuide() {
        val c = client ?: return
        viewModelScope.launch { downloadGuide(c) }
    }

    private var loadJob: Job? = null
    /** Numéro de la playlist affichée : un chargement en retard ne peut pas écrire dans la suivante. */
    private var content = 0
    private val contentLock = Any()

    /** Une liste du fournisseur : sa copie locale, son adresse et l'endroit où l'afficher. */
    private inner class Source<T>(
        val key: String, val action: String, val codec: ListStore.Codec<T>, val sink: MutableStateFlow<List<T>>,
        val read: (InputStream) -> Parsed<T>,
    ) {
        private fun publish(token: Int, items: List<T>) = synchronized(contentLock) { if (token == content) sink.value = items }

        /** Affiche la copie locale, s'il y en a une. */
        suspend fun restore() {
            val token = content
            val store = lists
            withContext(Work.dispatcher) { store.read(key, codec)?.let { publish(token, it) } }
        }

        /** Redemande la liste au serveur si elle est trop vieille. L'écran ne change que si elle a changé. */
        suspend fun refresh(c: XtreamClient, force: Boolean) {
            val token = content
            val store = lists
            val known = sink.value.isNotEmpty()
            val age = store.age(key)
            if (!force && known && age != null && age < LISTS_MAX_AGE) return
            try {
                val fresh = c.fetchList(action, read)
                // Une réponse vide ou coupée ne remplace pas une liste connue (serveur momentanément en panne).
                if (known && (fresh.items.isEmpty() || !fresh.complete)) return
                withContext(Work.dispatcher) {
                    ensureActive()
                    if (known && fresh.items == sink.value) store.touch(key)
                    else {
                        publish(token, fresh.items)
                        if (fresh.complete && fresh.items.isNotEmpty()) store.write(key, codec, fresh.items)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!known && token == content) loadError.value = e.message ?: "Chargement impossible"
            }
        }
    }

    private val liveSources = listOf(
        Source("live_categories", "get_live_categories", ListStore.categories, rawLiveCategories, XtreamClient::readCategories),
        Source("live_streams", "get_live_streams", ListStore.channels, allChannels, XtreamClient::readLiveStreams),
    )
    private val vodSources = listOf(
        Source("vod_categories", "get_vod_categories", ListStore.categories, rawVodCategories, XtreamClient::readCategories),
        Source("vod_streams", "get_vod_streams", ListStore.movies, allVod, XtreamClient::readVodStreams),
    )
    private val seriesSources = listOf(
        Source("series_categories", "get_series_categories", ListStore.categories, rawSeriesCategories, XtreamClient::readCategories),
        Source("series", "get_series", ListStore.series, allSeries, XtreamClient::readSeries),
    )

    /** Tout ce qui est déjà sur la Fire TV s'affiche d'abord ; le serveur n'est sollicité qu'ensuite, et seulement s'il le faut. */
    private fun loadContent(force: Boolean = false) {
        val c = client ?: return
        if (loadJob?.isActive == true) return
        loadError.value = null
        loadJob = viewModelScope.launch {
            loading.value = true
            try {
                if (allChannels.value.isEmpty()) {
                    liveSources.forEach { it.restore() }
                    coroutineScope {
                        launch { restoreGuide() }
                        (vodSources + seriesSources).forEach { it.restore() }
                    }
                }
                launch { runCatching { c.authenticate() }.onSuccess { if (client === c) account.value = it } }
                // Les chaînes d'abord, puis films et séries en même temps.
                liveSources.forEach { it.refresh(c, force) }
                coroutineScope {
                    launch { vodSources.forEach { it.refresh(c, force) } }
                    launch { seriesSources.forEach { it.refresh(c, force) } }
                }
            } finally {
                loading.value = false
            }
            val age = guideStore.age()
            if (age == null || age > GUIDE_MAX_AGE) downloadGuide(c) else if (fullEpg.value.isEmpty()) restoreGuide()
        }
    }

    private val guideOrder = Mutex()

    private fun guideIds(channels: List<LiveChannel>): Set<String> =
        channels.mapNotNullTo(HashSet()) { ch -> ch.epgChannelId?.takeIf(String::isNotBlank) }

    /**
     * Affiche le guide déjà sur la Fire TV. Fenêtre gardée en mémoire : celle de la grille (6 h en arrière) et
     * deux jours en avant, pour les seules chaînes des langues choisies, les favoris et la dernière regardée.
     */
    private suspend fun restoreGuide(): Boolean = guideOrder.withLock {
        val token = content
        val store = guideStore
        val cats = rawLiveCategories.value
        val channels = allChannels.value
        val p = prefs.value
        withContext(Work.dispatcher) {
            val mine = (p.favorites + listOfNotNull(p.lastChannelId)).toHashSet()
            val ids = guideIds(Languages.filter(cats, channels, p.langChoice, { it.categoryId }, { it.name }).items) +
                guideIds(channels.filter { it.id in mine })
            val now = System.currentTimeMillis() / 1000
            val guide = store.read(ids, now - 7 * 3600, now + 2 * 86_400,
                descriptionBudget = (Runtime.getRuntime().maxMemory() / 16).coerceAtMost(32_000_000).toInt())
            if (guide.isNullOrEmpty()) return@withContext false
            synchronized(contentLock) { if (token == content) fullEpg.value = guide }
            true
        }
    }

    /** D'autres chaînes deviennent visibles (langues, sauvegarde restaurée) : leur guide est relu sur place. */
    private var guideJob: Job? = null
    private fun rereadGuide() {
        guideJob?.cancel()
        guideJob = viewModelScope.launch { delay(1_000); restoreGuide() }
    }

    private suspend fun downloadGuide(c: XtreamClient) {
        val wanted = guideIds(allChannels.value)
        if (wanted.isEmpty()) { guideStatus.value = "Votre fournisseur ne fournit pas de guide pour ces chaînes."; return }
        val store = guideStore
        val xml = File(getApplication<Application>().cacheDir, "guide-$profileId.xml")
        try {
            val changed = guideOrder.withLock {
                try {
                    guideStatus.value = "Téléchargement du guide…"
                    c.downloadXmltv(xml)
                    guideStatus.value = "Préparation du guide…"
                    val now = System.currentTimeMillis() / 1000
                    runInterruptible(Work.dispatcher) { xml.inputStream().use { store.import(it, wanted, now - 7 * 3600, now + 3 * 86_400) } }
                } finally {
                    xml.delete() // des centaines de Mo, inutiles une fois convertis
                }
            }
            if (client !== c) return
            if (changed) restoreGuide()
            guideStatus.value = if (fullEpg.value.isEmpty()) "Le guide de votre fournisseur est vide." else null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (client === c) guideStatus.value = if (fullEpg.value.isEmpty()) e.message ?: "Guide indisponible" else null
        }
    }

    /** Quelques demandes de guide à la fois : au-delà, le serveur ralentit et la vidéo avec. */
    private val epgGate = Semaphore(3)
    private var hoverJob: Job? = null

    /** Guide de la chaîne survolée, demandé seulement si l'on s'y arrête : défiler ne lance plus une requête par ligne. */
    fun requestEpgSoon(channel: LiveChannel) {
        hoverJob?.cancel()
        hoverJob = viewModelScope.launch { delay(250); requestEpg(channel) }
    }

    /** Charge le guide d'une chaîne s'il manque, s'il a plus de 10 min ou si le programme est fini. */
    fun requestEpg(channel: LiveChannel) {
        if (!channel.epgChannelId?.let { fullEpg.value[it] }.isNullOrEmpty()) return
        val c = client ?: return
        val now = System.currentTimeMillis()
        val fetched = epgFetchedAt[channel.id]
        val stale = fetched == null || now - fetched > 10 * 60_000 ||
            epg.value[channel.id]?.firstOrNull()?.let { it.end * 1000 < now } == true
        if (!stale) return
        epgFetchedAt[channel.id] = now
        viewModelScope.launch {
            runCatching { epgGate.withPermit { c.shortEpg(channel.id) } }
                .onSuccess { list -> if (client === c) epg.update { it + (channel.id to list) } }
                .onFailure { epgFetchedAt.remove(channel.id) }
        }
    }

    // ---------------- Direct
    private var currentLiveId: Int? = null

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
        playerManager.play(c.liveUrl(channel.id, prefs.value.liveFormat), live = true)
    }

    /** Aperçu dans le panneau d'infos : même lecteur, donc aucune connexion supplémentaire. */
    fun preview(channel: LiveChannel) {
        val c = client ?: return
        if (!global.value.previewOnHover || !premium.value) return
        currentLiveId = channel.id
        playerManager.play(c.liveUrl(channel.id, prefs.value.liveFormat), live = true)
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
        // Reprise automatique : le film est ouvert directement au bon endroit, sans charger d'abord le début.
        val from = progressStore.get(p.key)?.takeIf { p.resumable && it.isResumable }?.positionMs ?: 0
        playerManager.play(p.url, force = true, startMs = from)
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
            fun match(s: String): Boolean { ensureActive(); return Smart.normalize(s).contains(needle) }
            val lockedLive = rawLiveCategories.value.filter { isLocked("live", it) }.map { it.id }.toSet()
            val lockedVod = rawVodCategories.value.filter { isLocked("vod", it) }.map { it.id }.toSet()
            val lockedSeries = rawSeriesCategories.value.filter { isLocked("series", it) }.map { it.id }.toSet()
            val channels = liveShelf.value.items.filter { it.categoryId !in lockedLive }
            val byEpgId = channels.filter { it.epgChannelId != null }.groupBy { it.epgChannelId!! }
            val now = System.currentTimeMillis() / 1000
            val programs = ArrayList<Pair<LiveChannel, EpgEntry>>()
            for ((id, list) in fullEpg.value) {
                val ch = byEpgId[id]?.firstOrNull() ?: continue
                ensureActive() // une lettre de plus a été tapée : cette recherche ne sert plus
                for (e in list) if (e.end > now && match(e.title)) programs += ch to e
                if (programs.size > 200) break
            }
            val found = SearchResults(
                channels = channels.asSequence().filter { match(it.name) }.take(40).toList(),
                programs = programs.sortedBy { it.second.start }.take(40),
                movies = vodShelf.value.items.asSequence().filter { it.categoryId !in lockedVod && match(it.name) }.take(40).toList(),
                series = seriesShelf.value.items.asSequence().filter { it.categoryId !in lockedSeries && match(it.name) }.take(40).toList(),
            )
            ensureActive()
            searchResults.value = found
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
        viewModelScope.launch(Dispatchers.IO) {
            store.putAll(b.progress)
            if (store === progressStore) progress.value = store.all()
        }
        rereadGuide()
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
