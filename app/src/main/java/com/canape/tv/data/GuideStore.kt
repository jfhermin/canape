package com.canape.tv.data

import com.canape.tv.data.ListStore.Companion.text
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream

/**
 * Copie locale du guide. Le fichier XMLTV du fournisseur (souvent des centaines de Mo) n'est lu qu'une fois,
 * en flux ; ensuite seules les chaînes et les heures utiles sont relues depuis ce format compact.
 */
class GuideStore(private val file: File) {

    /** Âge du guide (ms), ou null s'il n'y en a pas ou si l'horloge a reculé. */
    fun age(): Long? =
        file.lastModified().takeIf { it > 0 }?.let { System.currentTimeMillis() - it }?.takeIf { it >= 0 }

    /**
     * Convertit un fichier XMLTV. Un fichier coupé ne remplace pas un guide récent.
     * Renvoie faux si rien n'a été gardé.
     */
    fun import(xml: InputStream, wantedChannels: Set<String>, fromSec: Long, toSec: Long): Boolean {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        val ids = HashMap<String, Int>()
        val wanted = wantedChannels.mapTo(HashSet()) { it.lowercase() }
        var count = 0
        val complete: Boolean
        try {
            DataOutputStream(tmp.outputStream().buffered(ListStore.BUFFER)).use { d ->
                d.writeInt(VERSION)
                complete = XmltvParser.scan(xml, { c -> c.lowercase().takeIf { it in wanted } }, fromSec, toSec, MAX_DESCRIPTION) { ch, e ->
                    val known = ids[ch]
                    d.writeInt(known ?: ids.size)
                    if (known == null) { ids[ch] = ids.size; d.text(ch) }
                    d.writeLong(e.start); d.writeInt((e.end - e.start).toInt()); d.text(e.title); d.text(e.description)
                    count++
                }
                d.writeInt(END)
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        val current = age()
        val keepOld = count == 0 || (!complete && current != null && current < 24 * 3600_000L)
        if (keepOld || !tmp.renameTo(file)) { tmp.delete(); return false }
        return true
    }

    /**
     * Programmes des chaînes demandées entre [fromSec] et [toSec], ou null si le guide manque ou est illisible.
     * Au-delà de [descriptionBudget] caractères, les titres sont gardés mais plus les résumés : la mémoire reste bornée.
     */
    fun read(wantedChannels: Set<String>, fromSec: Long, toSec: Long, descriptionBudget: Int = 16_000_000): Map<String, List<EpgEntry>>? {
        if (!file.exists()) return null
        // Sans tenir compte de la casse : les serveurs ne sont pas cohérents.
        val wanted = wantedChannels.groupBy { it.lowercase() }
        val lists = ArrayList<ArrayList<EpgEntry>?>()
        val names = ArrayList<String>()
        val pool = HashMap<String, String>()
        var budget = descriptionBudget
        try {
            DataInputStream(file.inputStream().buffered(ListStore.BUFFER)).use { d ->
                if (d.readInt() != VERSION) return null
                while (true) {
                    val i = d.readInt()
                    if (i == END) break
                    if (i == lists.size) { val name = d.readUTF(); names += name; lists += if (name in wanted) ArrayList() else null }
                    val start = d.readLong()
                    val end = start + d.readInt()
                    val list = lists[i]
                    if (list == null || end <= fromSec || start >= toSec) { d.skipText(); d.skipText(); continue }
                    val title = d.readUTF().let { t -> pool.getOrPut(t) { t } }
                    val description = if (budget > 0) d.readUTF().let { t -> pool.getOrPut(t) { budget -= t.length; t } } else { d.skipText(); "" }
                    list += EpgEntry(title, description, start, end)
                }
            }
        } catch (_: Exception) {
            return null
        }
        val out = HashMap<String, List<EpgEntry>>()
        lists.forEachIndexed { i, list ->
            if (!list.isNullOrEmpty()) XmltvParser.tidy(list).let { l -> wanted.getValue(names[i]).forEach { out[it] = l } }
        }
        return out
    }

    fun clear() { file.delete() }

    private fun DataInputStream.skipText() {
        var left = readUnsignedShort()
        while (left > 0) { val n = skipBytes(left); if (n <= 0) throw java.io.EOFException(); left -= n }
    }

    private companion object {
        const val VERSION = 0x43_47_00_01
        const val END = -1
        const val MAX_DESCRIPTION = 280
    }
}
