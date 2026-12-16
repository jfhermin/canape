package com.canape.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cache disque des listes (chaînes, catégories, films) : l'app affiche
 * instantanément la dernière liste connue puis la rafraîchit en arrière-plan.
 */
class JsonCache(private val dir: File) {
    suspend fun read(key: String): String? = withContext(Dispatchers.IO) {
        File(dir, key).takeIf { it.exists() }?.readText()
    }

    suspend fun write(key: String, value: String) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val tmp = File(dir, "$key.tmp")
        tmp.writeText(value)
        tmp.renameTo(File(dir, key))
    }

    suspend fun clear() = withContext(Dispatchers.IO) { dir.deleteRecursively() }
}
