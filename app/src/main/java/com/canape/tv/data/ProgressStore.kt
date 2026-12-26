package com.canape.tv.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** Positions de lecture des films et épisodes (« Reprendre »), dans un petit fichier JSON. */
class ProgressStore(private val file: File) {
    private val items = LinkedHashMap<String, WatchProgress>()

    init {
        runCatching {
            (Json.parseToJsonElement(file.readText()) as? JsonArray)?.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val key = o.str("key") ?: return@forEach
                items[key] = WatchProgress(
                    key = key,
                    title = o.str("title").orEmpty(),
                    subtitle = o.str("subtitle"),
                    poster = o.str("poster"),
                    positionMs = o.str("pos")?.toLongOrNull() ?: 0,
                    durationMs = o.str("dur")?.toLongOrNull() ?: 0,
                    updatedAt = o.str("at")?.toLongOrNull() ?: 0,
                    seriesId = o.int("series"),
                )
            }
        }
    }

    @Synchronized fun get(key: String): WatchProgress? = items[key]

    @Synchronized fun all(): List<WatchProgress> = items.values.sortedByDescending { it.updatedAt }

    fun put(p: WatchProgress) = putAll(listOf(p))

    /** Seule la mise à jour en mémoire est verrouillée : l'affichage n'attend jamais l'écriture sur le disque. */
    fun putAll(list: List<WatchProgress>) {
        synchronized(this) {
            list.forEach { items[it.key] = it }
            // On garde les 300 plus récents.
            if (items.size > 300) all().drop(300).forEach { items.remove(it.key) }
        }
        save()
    }

    fun clear() = synchronized(disk) { synchronized(this) { items.clear() }; file.delete(); Unit }

    private val disk = Any()

    private fun save() = synchronized(disk) {
        val snapshot = synchronized(this) { items.values.toList() }
        val arr = JsonArray(snapshot.map { p ->
            buildJsonObject {
                put("key", p.key); put("title", p.title); p.subtitle?.let { put("subtitle", it) }
                p.poster?.let { put("poster", it) }
                put("pos", JsonPrimitive(p.positionMs.toString())); put("dur", JsonPrimitive(p.durationMs.toString()))
                put("at", JsonPrimitive(p.updatedAt.toString())); p.seriesId?.let { put("series", it) }
            }
        })
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file)
        }
    }
}
