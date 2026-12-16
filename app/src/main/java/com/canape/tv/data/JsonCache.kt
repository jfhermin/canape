package com.canape.tv.data

import java.io.File

/**
 * Cache disque des listes (chaînes, catégories, films) : l'app affiche
 * instantanément la dernière liste connue puis la rafraîchit en arrière-plan.
 * Les fichiers sont lus en flux, jamais chargés entiers en mémoire.
 */
class JsonCache(private val dir: File) {
    fun file(key: String): File? = File(dir, key).takeIf { it.exists() && it.length() > 0 }
    fun temp(key: String): File = File(dir.apply { mkdirs() }, "$key.tmp")
    fun commit(key: String, tmp: File) { tmp.renameTo(File(dir, key)) }
    fun clear() { dir.deleteRecursively() }
}
