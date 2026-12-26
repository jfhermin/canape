package com.canape.tv.data

import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.JsonReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64
import okio.buffer
import okio.source
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Liste lue ; [complete] est faux si la réponse était coupée, [networkError] si c'est la connexion qui a lâché. */
class Parsed<T>(val items: List<T>, val complete: Boolean, val networkError: Boolean = false)

/** Erreur à afficher telle quelle à l'utilisateur (sans URL ni identifiant). */
class XtreamException(message: String) : IOException(message)

/**
 * Client de l'API Xtream Codes (player_api.php).
 * Les réponses Xtream sont peu fiables (nombres en texte, champs null, objet vide
 * à la place d'un tableau) : le JSON est donc lu à la main, champ par champ.
 * Aucune URL n'est jamais journalisée : elles contiennent le mot de passe.
 */
class XtreamClient(private val http: OkHttpClient, val credentials: Credentials) {

    private val base: HttpUrl = credentials.server.toHttpUrlOrNull()
        ?: throw XtreamException("Adresse du serveur invalide")

    private fun apiUrl(action: String?, params: List<Pair<String, String>>): HttpUrl =
        base.newBuilder()
            .addPathSegment("player_api.php")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
            .apply {
                if (action != null) addQueryParameter("action", action)
                params.forEach { (k, v) -> addQueryParameter(k, v) }
            }
            .build()

    /** Télécharge le JSON brut (utile pour le cache disque). */
    suspend fun raw(action: String?, vararg params: Pair<String, String>): String =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(apiUrl(action, params.toList())).build()
            try {
                http.newCall(request).execute().use { resp ->
                    when {
                        resp.code == 401 || resp.code == 403 ->
                            throw XtreamException("Accès refusé par le serveur (${resp.code})")
                        !resp.isSuccessful -> throw XtreamException("Erreur du serveur (HTTP ${resp.code})")
                    }
                    resp.body?.string() ?: throw XtreamException("Réponse vide du serveur")
                }
            } catch (e: XtreamException) {
                throw e
            } catch (e: IOException) {
                // Message générique : l'exception d'origine peut contenir l'URL complète.
                throw XtreamException("Serveur injoignable. Vérifiez l'adresse et votre connexion.")
            }
        }

    /**
     * Télécharge une liste et la lit au fil de l'eau, sans fichier intermédiaire ni copie en mémoire :
     * certaines listes de films pèsent des dizaines de Mo.
     */
    suspend fun <T> fetchList(action: String, read: (InputStream) -> Parsed<T>): Parsed<T> = runInterruptible(Work.dispatcher) {
        val request = Request.Builder().url(apiUrl(action, emptyList())).build()
        try {
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw XtreamException("Erreur du serveur (HTTP ${resp.code})")
                val body = resp.body ?: throw XtreamException("Réponse vide du serveur")
                read(body.byteStream()).also { if (it.items.isEmpty() && it.networkError) throw IOException() }
            }
        } catch (e: XtreamException) {
            throw e
        } catch (e: IOException) {
            throw XtreamException("Serveur injoignable. Vérifiez l'adresse et votre connexion.")
        }
    }

    suspend fun authenticate(): AccountInfo = raw(null).let { withContext(Dispatchers.Default) { parseAccount(it) } }

    suspend fun shortEpg(streamId: Int, limit: Int = 4): List<EpgEntry> =
        raw("get_short_epg", "stream_id" to "$streamId", "limit" to "$limit").let { withContext(Dispatchers.Default) { parseShortEpg(it) } }

    /** Chaque segment est encodé : un mot de passe avec « / », « ? » ou « # » reste valide. */
    fun liveUrl(streamId: Int, format: String): String =
        base.newBuilder()
            .addPathSegment("live")
            .addPathSegment(credentials.username)
            .addPathSegment(credentials.password)
            .addPathSegment("$streamId.${if (format == "m3u8") "m3u8" else "ts"}")
            .build().toString()

    fun episodeUrl(ep: Episode): String =
        base.newBuilder()
            .addPathSegment("series")
            .addPathSegment(credentials.username)
            .addPathSegment(credentials.password)
            .addPathSegment("${ep.id}.${ep.extension}")
            .build().toString()

    /**
     * URL de replay (catch-up) Xtream : /timeshift/user/pass/durée_min/AAAA-MM-JJ:HH-MM/id.ts
     * L'heure de début est exprimée dans le fuseau du serveur.
     */
    fun replayUrl(streamId: Int, startSec: Long, endSec: Long, serverTz: String?): String {
        val zone = serverTz?.let { runCatching { java.util.TimeZone.getTimeZone(it) }.getOrNull() }
            ?: java.util.TimeZone.getDefault()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US).apply { timeZone = zone }
        val minutes = ((endSec - startSec + 59) / 60).coerceAtLeast(1)
        return base.newBuilder()
            .addPathSegment("timeshift")
            .addPathSegment(credentials.username)
            .addPathSegment(credentials.password)
            .addPathSegment("$minutes")
            .addPathSegment(fmt.format(java.util.Date(startSec * 1000)))
            .addPathSegment("$streamId.ts")
            .build().toString()
    }

    /** Guide complet au format XMLTV, téléchargé dans un fichier (souvent volumineux). */
    suspend fun downloadXmltv(dest: File): Unit = runInterruptible(Work.dispatcher) {
        val url = base.newBuilder().addPathSegment("xmltv.php")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password).build()
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw XtreamException("Guide indisponible (HTTP ${resp.code})")
                val body = resp.body ?: throw XtreamException("Guide vide")
                dest.parentFile?.mkdirs()
                dest.outputStream().use { out -> body.byteStream().copyTo(out, 64 * 1024) }
            }
            Unit
        } catch (e: XtreamException) {
            throw e
        } catch (e: IOException) {
            throw XtreamException("Guide injoignable")
        }
    }

    suspend fun seriesInfo(seriesId: Int): SeriesInfo =
        raw("get_series_info", "series_id" to "$seriesId").let { withContext(Dispatchers.Default) { parseSeriesInfo(it) } }

    fun vodUrl(item: VodItem): String =
        base.newBuilder()
            .addPathSegment("movie")
            .addPathSegment(credentials.username)
            .addPathSegment(credentials.password)
            .addPathSegment("${item.id}.${item.extension}")
            .build().toString()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private fun isPlain(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "/._-:?=&%+~,"
        private val safeExtension = Regex("^[a-zA-Z0-9]{2,5}$")

        fun parse(raw: String): JsonElement? =
            try { json.parseToJsonElement(raw) } catch (_: Exception) { null }

        /**
         * Lit un tableau JSON objet par objet, en ne gardant que les champs de [fields] ; les autres sont sautés
         * sans être décodés. Un contenu qui n'est pas un tableau ({} ou page d'erreur) donne une liste vide ;
         * un tableau tronqué garde le début.
         */
        private inline fun <T> streamArray(input: InputStream, fields: JsonReader.Options, count: Int, map: (Array<String?>) -> T?): Parsed<T> {
            val out = ArrayList<T>()
            val values = arrayOfNulls<String>(count)
            var complete = false
            var networkError = false
            try {
                val reader = JsonReader.of(input.source().buffer())
                reader.isLenient = true
                if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) return Parsed(out, complete = false)
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) { reader.skipValue(); continue }
                    values.fill(null)
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val i = reader.selectName(fields)
                        if (i < 0) { reader.skipName(); reader.skipValue() } else values[i] = reader.text()
                    }
                    reader.endObject()
                    map(values)?.let(out::add)
                }
                reader.endArray()
                complete = true
            } catch (_: JsonDataException) {
            } catch (_: JsonEncodingException) {
            } catch (_: EOFException) {
                // JSON invalide ou coupé : on garde ce qui a été lu.
            } catch (_: IOException) {
                networkError = true
            }
            return Parsed(out, complete, networkError)
        }

        private fun JsonReader.text(): String? = when (peek()) {
            JsonReader.Token.STRING, JsonReader.Token.NUMBER -> nextString()
            JsonReader.Token.BOOLEAN -> nextBoolean().toString()
            else -> { skipValue(); null }
        }

        private fun String?.toId(): Int? = this?.trim()?.let { it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt() }

        private fun extension(s: String?): String = when (s) {
            null, "mp4" -> "mp4"
            "mkv" -> "mkv"
            "avi" -> "avi"
            else -> s.takeIf { safeExtension.matches(it) } ?: "mp4"
        }

        /** Un même texte répété des milliers de fois (catégorie, note) n'est gardé qu'une fois en mémoire. */
        private class Pool { private val seen = HashMap<String, String>(); fun of(s: String?): String? = s?.let { seen.getOrPut(it) { it } } }

        private fun rating(s: String?) = s?.takeIf { it.isNotBlank() && it != "0" }

        /** Les doublons (même identifiant) sont retirés : ils feraient planter les listes. */
        private inline fun <T, K> Parsed<T>.unique(id: (T) -> K) = Parsed(items.distinctBy(id), complete, networkError)

        fun parseAccount(raw: String): AccountInfo {
            val user = (parse(raw) as? JsonObject)?.get("user_info") as? JsonObject
                ?: throw XtreamException("Réponse inattendue : est-ce bien un serveur Xtream ?")
            if (user.int("auth") != 1) throw XtreamException("Identifiant ou mot de passe refusé")
            val status = user.str("status")
            if (status != null && !status.equals("Active", ignoreCase = true)) {
                throw XtreamException("Abonnement non actif ($status)")
            }
            val tz = ((parse(raw) as? JsonObject)?.get("server_info") as? JsonObject)?.str("timezone")
            return AccountInfo(
                serverTimezone = tz,
                status = status,
                expiresAt = user.str("exp_date")?.toLongOrNull(),
                maxConnections = user.int("max_connections"),
                allowedFormats = (user["allowed_output_formats"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList(),
            )
        }

        fun parseCategories(raw: String): List<Category> = readCategories(raw.byteInputStream()).items
        fun parseLiveStreams(raw: String): List<LiveChannel> = readLiveStreams(raw.byteInputStream()).items
        fun parseVodStreams(raw: String): List<VodItem> = readVodStreams(raw.byteInputStream()).items
        fun parseSeries(raw: String): List<Series> = readSeries(raw.byteInputStream()).items

        private val categoryFields = JsonReader.Options.of("category_id", "category_name")

        fun readCategories(input: InputStream): Parsed<Category> = streamArray(input, categoryFields, 2) { v ->
            Category(v[0] ?: return@streamArray null, v[1]?.trim() ?: "?")
        }.unique { it.id }

        private val liveFields = JsonReader.Options.of(
            "stream_id", "num", "name", "stream_icon", "category_id", "epg_channel_id", "tv_archive", "tv_archive_duration")

        fun readLiveStreams(input: InputStream): Parsed<LiveChannel> {
            val pool = Pool()
            return streamArray(input, liveFields, 8) { v ->
                LiveChannel(
                    id = v[0].toId() ?: return@streamArray null,
                    number = v[1].toId() ?: 0,
                    name = v[2]?.trim().orEmpty().ifEmpty { "Sans nom" },
                    logo = webUrl(v[3]),
                    categoryId = pool.of(v[4]),
                    epgChannelId = pool.of(v[5]),
                    hasCatchup = v[6].toId() == 1,
                    catchupDays = v[7].toId() ?: 0,
                )
            }.unique { it.id }
        }

        private val vodFields = JsonReader.Options.of(
            "stream_id", "name", "stream_icon", "category_id", "container_extension", "rating", "added")

        fun readVodStreams(input: InputStream): Parsed<VodItem> {
            val pool = Pool()
            return streamArray(input, vodFields, 7) { v ->
                VodItem(
                    id = v[0].toId() ?: return@streamArray null,
                    name = v[1]?.trim().orEmpty().ifEmpty { "Sans titre" },
                    poster = webUrl(v[2]),
                    categoryId = pool.of(v[3]),
                    extension = pool.of(extension(v[4]))!!,
                    rating = pool.of(rating(v[5])),
                    added = v[6]?.toLongOrNull(),
                )
            }.unique { it.id }
        }

        private val seriesFields = JsonReader.Options.of(
            "series_id", "name", "cover", "category_id", "plot", "rating", "releaseDate", "release_date", "last_modified")

        fun readSeries(input: InputStream): Parsed<Series> {
            val pool = Pool()
            return streamArray(input, seriesFields, 9) { v ->
                Series(
                    id = v[0].toId() ?: return@streamArray null,
                    name = v[1]?.trim().orEmpty().ifEmpty { "Sans titre" },
                    cover = webUrl(v[2]),
                    categoryId = pool.of(v[3]),
                    plot = v[4]?.trim().orEmpty().take(600),
                    rating = pool.of(rating(v[5])),
                    year = pool.of((v[6] ?: v[7])?.take(4)?.takeIf { it.all(Char::isDigit) }),
                    updated = v[8]?.toLongOrNull(),
                )
            }.unique { it.id }
        }

        /** « episodes » est tantôt un objet {"1":[…]}, tantôt un tableau à plat selon les serveurs. */
        fun parseSeriesInfo(raw: String): SeriesInfo {
            val root = parse(raw) as? JsonObject ?: return SeriesInfo(emptyList())
            val flat = when (val eps = root["episodes"]) {
                is JsonObject -> eps.values.flatMap { (it as? JsonArray).orEmpty() }
                is JsonArray -> eps.flatMap { if (it is JsonArray) it.toList() else listOf(it) }
                else -> emptyList()
            }
            val episodes = flat.filterIsInstance<JsonObject>().mapNotNull { o ->
                val info = o["info"] as? JsonObject
                Episode(
                    id = o.int("id") ?: return@mapNotNull null,
                    season = o.int("season") ?: 1,
                    number = o.int("episode_num") ?: 0,
                    title = o.str("title")?.trim().orEmpty(),
                    extension = o.str("container_extension")?.takeIf { safeExtension.matches(it) } ?: "mp4",
                    plot = info?.str("plot")?.trim().orEmpty().take(500),
                    durationSec = info?.int("duration_secs") ?: 0,
                    image = webUrl(info?.str("movie_image")),
                )
            }.distinctBy { it.id }
            return SeriesInfo(
                episodes.groupBy { it.season }.toSortedMap()
                    .map { (season, list) -> season to list.sortedBy { it.number } },
            )
        }

        fun parseShortEpg(raw: String): List<EpgEntry> {
            val listings = (parse(raw) as? JsonObject)?.get("epg_listings") as? JsonArray ?: return emptyList()
            return listings.filterIsInstance<JsonObject>().mapNotNull { o ->
                EpgEntry(
                    title = decodeB64(o.str("title")),
                    description = decodeB64(o.str("description")),
                    start = o.str("start_timestamp")?.toLongOrNull() ?: return@mapNotNull null,
                    end = o.str("stop_timestamp")?.toLongOrNull() ?: return@mapNotNull null,
                )
            }.sortedBy { it.start }
        }

        /**
         * Accepte « http://hote:port », « hote:port » ou une URL M3U complète
         * (get.php?username=…&password=…) et en extrait les identifiants.
         */
        fun parseUserInput(server: String, username: String, password: String): Credentials {
            var s = server.trim()
            if (s.isEmpty()) throw XtreamException("Indiquez l'adresse du serveur")
            val hasHttp = s.startsWith("http://", true) || s.startsWith("https://", true)
            // Tout autre schéma (file:, content:, javascript:…) est refusé.
            if (!hasHttp && Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d)").containsMatchIn(s)) {
                throw XtreamException("Adresse du serveur invalide")
            }
            if (!hasHttp) s = "http://$s"
            val url = s.toHttpUrlOrNull() ?: throw XtreamException("Adresse du serveur invalide")
            val user = username.trim().ifEmpty { url.queryParameter("username").orEmpty() }
            val pass = password.ifEmpty { url.queryParameter("password").orEmpty() }
            if (user.isEmpty() || pass.isEmpty()) throw XtreamException("Identifiant et mot de passe requis")
            val root = HttpUrl.Builder().scheme(url.scheme).host(url.host).port(url.port).build()
            return Credentials(root.toString().trimEnd('/'), user, pass)
        }

        /** N'accepte que des images web : pas de file://, content:// ni autre schéma local. */
        internal fun webUrl(s: String?): String? {
            val t = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            // Adresse déjà propre (presque toujours) : l'analyse complète coûte cher sur 100 000 affiches.
            val host = if (t.startsWith("https://")) 8 else if (t.startsWith("http://")) 7 else -1
            if (host > 0 && t.length > host && t[host].isLetterOrDigit() && t.all(::isPlain)) return t
            val u = t.toHttpUrlOrNull() ?: return null
            return u.toString()
        }

        internal fun decodeB64(s: String?): String {
            if (s.isNullOrEmpty()) return ""
            return s.decodeBase64()?.utf8() ?: s
        }
    }
}

internal fun JsonObject.str(key: String): String? {
    val v = this[key] ?: return null
    if (v is JsonNull) return null
    return (v as? JsonPrimitive)?.content
}

internal fun JsonObject.int(key: String): Int? = str(key)?.trim()?.toDoubleOrNull()?.toInt()
