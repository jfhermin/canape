package com.canape.tv.data

data class Credentials(val server: String, val username: String, val password: String)

data class AccountInfo(
    val status: String?,
    val expiresAt: Long?,          // secondes epoch, null = illimité
    val maxConnections: Int?,
    val allowedFormats: List<String>,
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
)
