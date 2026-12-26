package com.canape.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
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
import java.io.File
import java.io.IOException
import java.io.InputStream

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
     * Télécharge directement dans un fichier, sans tout garder en mémoire :
     * certaines listes de films pèsent des dizaines de Mo.
     */
    suspend fun download(action: String, dest: File) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(apiUrl(action, emptyList())).build()
        try {
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw XtreamException("Erreur du serveur (HTTP ${resp.code})")
                val body = resp.body ?: throw XtreamException("Réponse vide du serveur")
                dest.parentFile?.mkdirs()
                dest.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
        } catch (e: XtreamException) {
            throw e
        } catch (e: IOException) {
            throw XtreamException("Serveur injoignable. Vérifiez l'adresse et votre connexion.")
        }
    }

    suspend fun authenticate(): AccountInfo = parseAccount(raw(null))

    suspend fun shortEpg(streamId: Int, limit: Int = 4): List<EpgEntry> =
        parseShortEpg(raw("get_short_epg", "stream_id" to "$streamId", "limit" to "$limit"))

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
    suspend fun downloadXmltv(dest: File) = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addPathSegment("xmltv.php")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password).build()
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw XtreamException("Guide indisponible (HTTP ${resp.code})")
                val body = resp.body ?: throw XtreamException("Guide vide")
                dest.parentFile?.mkdirs()
                dest.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
        } catch (e: XtreamException) {
            throw e
        } catch (e: IOException) {
            throw XtreamException("Guide injoignable")
        }
    }

    suspend fun seriesInfo(seriesId: Int): SeriesInfo =
        parseSeriesInfo(raw("get_series_info", "series_id" to "$seriesId"))

    fun vodUrl(item: VodItem): String =
        base.newBuilder()
            .addPathSegment("movie")
            .addPathSegment(credentials.username)
            .addPathSegment(credentials.password)
            .addPathSegment("${item.id}.${item.extension}")
            .build().toString()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val safeExtension = Regex("^[a-zA-Z0-9]{2,5}$")

        fun parse(raw: String): JsonElement? =
            try { json.parseToJsonElement(raw) } catch (_: Exception) { null }

        /**
         * Lit un tableau JSON objet par objet (faible mémoire). Un contenu qui n'est pas un
         * tableau ({} ou page d'erreur) donne une liste vide ; un tableau tronqué garde le début.
         */
        @OptIn(ExperimentalSerializationApi::class)
        private inline fun <T> streamArray(input: InputStream, map: (JsonObject) -> T?): List<T> {
            val out = ArrayList<T>()
            try {
                val buffered = input.buffered()
                buffered.mark(64)
                var c = buffered.read()
                while (c != -1 && Character.isWhitespace(c)) c = buffered.read()
                if (c != '['.code) return out
                buffered.reset()
                for (el in json.decodeToSequence(buffered, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)) {
                    (el as? JsonObject)?.let(map)?.let(out::add)
                }
            } catch (_: Exception) {
                // JSON invalide ou coupé : on garde ce qui a été lu.
            }
            return out
        }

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

        fun parseCategories(raw: String): List<Category> = parseCategories(raw.byteInputStream())

        /** Les doublons (même identifiant) sont retirés : ils feraient planter les listes. */
        fun parseCategories(input: InputStream): List<Category> = streamArray(input) { o ->
            Category(o.str("category_id") ?: return@streamArray null, o.str("category_name")?.trim() ?: "?")
        }.distinctBy { it.id }

        fun parseLiveStreams(raw: String): List<LiveChannel> = parseLiveStreams(raw.byteInputStream())

        /** Les doublons (même identifiant) sont retirés : ils feraient planter les listes. */
        fun parseLiveStreams(input: InputStream): List<LiveChannel> = streamArray(input) { o ->
            LiveChannel(
                id = o.int("stream_id") ?: return@streamArray null,
                number = o.int("num") ?: 0,
                name = o.str("name")?.trim().orEmpty().ifEmpty { "Sans nom" },
                logo = webUrl(o.str("stream_icon")),
                categoryId = o.str("category_id"),
                epgChannelId = o.str("epg_channel_id"),
                hasCatchup = o.int("tv_archive") == 1,
                catchupDays = o.int("tv_archive_duration") ?: 0,
            )
        }.distinctBy { it.id }

        fun parseVodStreams(raw: String): List<VodItem> = parseVodStreams(raw.byteInputStream())

        /** Les doublons (même identifiant) sont retirés : ils feraient planter les listes. */
        fun parseVodStreams(input: InputStream): List<VodItem> = streamArray(input) { o ->
            VodItem(
                id = o.int("stream_id") ?: return@streamArray null,
                name = o.str("name")?.trim().orEmpty().ifEmpty { "Sans titre" },
                poster = webUrl(o.str("stream_icon")),
                categoryId = o.str("category_id"),
                extension = o.str("container_extension")?.takeIf { safeExtension.matches(it) } ?: "mp4",
                rating = o.str("rating")?.takeIf { it.isNotBlank() && it != "0" },
                added = o.str("added")?.toLongOrNull(),
            )
        }.distinctBy { it.id }

        fun parseSeries(raw: String): List<Series> = parseSeries(raw.byteInputStream())

        fun parseSeries(input: InputStream): List<Series> = streamArray(input) { o ->
            Series(
                id = o.int("series_id") ?: return@streamArray null,
                name = o.str("name")?.trim().orEmpty().ifEmpty { "Sans titre" },
                cover = webUrl(o.str("cover")),
                categoryId = o.str("category_id"),
                plot = o.str("plot")?.trim().orEmpty().take(600),
                rating = o.str("rating")?.takeIf { it.isNotBlank() && it != "0" },
                year = (o.str("releaseDate") ?: o.str("release_date"))?.take(4)?.takeIf { it.all(Char::isDigit) },
                updated = o.str("last_modified")?.toLongOrNull(),
            )
        }.distinctBy { it.id }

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
