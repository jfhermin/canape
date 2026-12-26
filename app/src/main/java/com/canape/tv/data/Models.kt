package com.canape.tv.data

import kotlinx.serialization.Serializable

data class Credentials(val server: String, val username: String, val password: String)

data class AccountInfo(
    val status: String?,
    val expiresAt: Long?,          // secondes epoch, null = illimité
    val maxConnections: Int?,
    val allowedFormats: List<String>,
    val serverTimezone: String? = null, // ex. « Europe/Paris », pour les URL de replay
)

data class Category(val id: String, val name: String)

data class LiveChannel(
    val id: Int,
    val number: Int,
    val name: String,
    val logo: String?,
    val categoryId: String?,
    val epgChannelId: String?,
    val hasCatchup: Boolean,
    val catchupDays: Int = 0,
)

data class EpgEntry(
    val title: String,
    val description: String,
    val start: Long,   // secondes epoch
    val end: Long,
) {
    fun progress(nowSec: Long): Float =
        if (end <= start) 0f else ((nowSec - start).toFloat() / (end - start)).coerceIn(0f, 1f)
}

data class VodItem(
    val id: Int,
    val name: String,
    val poster: String?,
    val categoryId: String?,
    val extension: String,
    val rating: String?,
    val added: Long? = null,       // date d'ajout chez le fournisseur (s)
)

data class Series(
    val id: Int,
    val name: String,
    val cover: String?,
    val categoryId: String?,
    val plot: String,
    val rating: String?,
    val year: String?,
    val updated: Long? = null,     // dernier épisode ajouté (s)
)

data class Episode(
    val id: Int,
    val season: Int,
    val number: Int,
    val title: String,
    val extension: String,
    val plot: String,
    val durationSec: Int,
    val image: String?,
)

/** Saisons triées, chacune avec ses épisodes triés. */
data class SeriesInfo(val seasons: List<Pair<Int, List<Episode>>>) {
    val allEpisodes: List<Episode> get() = seasons.flatMap { it.second }
}

/** Ce que lit le lecteur de films : un film, un épisode ou un replay. */
data class Playable(
    val key: String,          // « movie:12 », « episode:345 », « replay:… »
    val title: String,
    val subtitle: String?,
    val poster: String?,
    val url: String,
    val resumable: Boolean,
    val seriesId: Int? = null,
)

/** Position de lecture mémorisée pour « Reprendre ». */
@Serializable
data class WatchProgress(
    val key: String,
    val title: String,
    val subtitle: String?,
    val poster: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val seriesId: Int? = null,
) {
    val fraction: Float get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    /** Ni à peine commencé, ni presque fini. */
    val isResumable: Boolean get() = positionMs > 60_000 && fraction < 0.93f
}
