package com.canape.tv.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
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
import java.io.IOException

/**
 * Client minimal de l'API Xtream Codes (player_api.php).
 * Les réponses Xtream sont peu fiables (nombres en texte, champs null, objets vides
 * à la place de tableaux) : on lit donc le JSON à la main, champ par champ.
 */
class XtreamClient(private val http: OkHttpClient, val credentials: Credentials) {

    private val base: HttpUrl = credentials.server.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Adresse du serveur invalide")

    private fun apiUrl(action: String?, vararg params: Pair<String, String>): HttpUrl =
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
            val request = Request.Builder().url(apiUrl(action, *params)).build()
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Erreur serveur HTTP ${resp.code}")
                resp.body?.string() ?: throw IOException("Réponse vide")
            }
        }

    suspend fun authenticate(): AccountInfo {
        val root = parse(raw(null)) as? JsonObject
            ?: throw IOException("Réponse inattendue : est-ce bien un serveur Xtream ?")
        val user = root["user_info"] as? JsonObject
            ?: throw IOException("Réponse inattendue : est-ce bien un serveur Xtream ?")
        if (user.int("auth") != 1) throw IOException("Identifiant ou mot de passe refusé")
        val status = user.str("status")
        if (status != null && !status.equals("Active", ignoreCase = true)) {
            throw IOException("Abonnement non actif ($status)")
        }
        return AccountInfo(
            status = status,
            expiresAt = user.str("exp_date")?.toLongOrNull(),
            maxConnections = user.int("max_connections"),
            allowedFormats = (user["allowed_output_formats"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList(),
        )
    }

    suspend fun shortEpg(streamId: Int, limit: Int = 4): List<EpgEntry> {
        val root = parse(raw("get_short_epg", "stream_id" to "$streamId", "limit" to "$limit")) as? JsonObject
            ?: return emptyList()
        val listings = root["epg_listings"] as? JsonArray ?: return emptyList()
        return listings.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            EpgEntry(
                title = decodeB64(o.str("title")),
                description = decodeB64(o.str("description")),
                start = o.str("start_timestamp")?.toLongOrNull() ?: return@mapNotNull null,
                end = o.str("stop_timestamp")?.toLongOrNull() ?: return@mapNotNull null,
            )
        }
    }

    fun liveUrl(streamId: Int, format: String): String =
        base.newBuilder()
            .addPathSegments("live/${credentials.username}/${credentials.password}/$streamId.$format")
            .build().toString()

    fun vodUrl(item: VodItem): String =
        base.newBuilder()
            .addPathSegments("movie/${credentials.username}/${credentials.password}/${item.id}.${item.extension}")
            .build().toString()

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parse(raw: String): JsonElement = json.parseToJsonElement(raw)

        fun parseCategories(raw: String): List<Category> =
            (parse(raw) as? JsonArray).orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                Category(o.str("category_id") ?: return@mapNotNull null, o.str("category_name") ?: "?")
            }

        fun parseLiveStreams(raw: String): List<LiveChannel> =
            (parse(raw) as? JsonArray).orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                LiveChannel(
                    id = o.int("stream_id") ?: return@mapNotNull null,
                    number = o.int("num") ?: 0,
                    name = o.str("name")?.trim() ?: "?",
                    logo = o.str("stream_icon")?.takeIf { it.isNotBlank() },
                    categoryId = o.str("category_id"),
                    epgChannelId = o.str("epg_channel_id"),
                    hasCatchup = o.int("tv_archive") == 1,
                )
            }

        fun parseVodStreams(raw: String): List<VodItem> =
            (parse(raw) as? JsonArray).orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                VodItem(
                    id = o.int("stream_id") ?: return@mapNotNull null,
                    name = o.str("name")?.trim() ?: "?",
                    poster = o.str("stream_icon")?.takeIf { it.isNotBlank() },
                    categoryId = o.str("category_id"),
                    extension = o.str("container_extension")?.takeIf { it.isNotBlank() } ?: "mp4",
                    rating = o.str("rating")?.takeIf { it.isNotBlank() && it != "0" },
                )
            }

        /**
         * Accepte « http://hote:port », « hote:port » ou une URL M3U complète
         * (get.php?username=…&password=…) et en extrait les identifiants.
         */
        fun parseUserInput(server: String, username: String, password: String): Credentials {
            var s = server.trim()
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            val url = s.toHttpUrlOrNull() ?: throw IllegalArgumentException("Adresse du serveur invalide")
            val user = username.trim().ifEmpty { url.queryParameter("username").orEmpty() }
            val pass = password.ifEmpty { url.queryParameter("password").orEmpty() }
            if (user.isEmpty() || pass.isEmpty()) throw IllegalArgumentException("Identifiant et mot de passe requis")
            val root = HttpUrl.Builder().scheme(url.scheme).host(url.host).port(url.port).build()
            return Credentials(root.toString().trimEnd('/'), user, pass)
        }

        private fun decodeB64(s: String?): String {
            if (s.isNullOrEmpty()) return ""
            return try {
                String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                s
            }
        }
    }
}

internal fun JsonObject.str(key: String): String? {
    val v = this[key] ?: return null
    if (v is JsonNull) return null
    return (v as? JsonPrimitive)?.content
}

internal fun JsonObject.int(key: String): Int? = str(key)?.trim()?.toDoubleOrNull()?.toInt()
