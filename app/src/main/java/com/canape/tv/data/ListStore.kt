package com.canape.tv.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Copie locale des listes (chaînes, films, séries) dans un format binaire compact.
 * Au lancement, elle se relit bien plus vite que le JSON du fournisseur, qui n'est pas relu du tout.
 */
class ListStore(private val dir: File) {

    /** Lecture et écriture d'un type d'élément. Changer un format oblige à changer [VERSION]. */
    class Codec<T>(val write: DataOutputStream.(T) -> Unit, val read: Input.() -> T)

    /** Lecture avec mise en commun des petits textes répétés (catégories, extensions). */
    class Input(private val data: DataInputStream) {
        private val pool = HashMap<String, String>()
        fun int() = data.readInt()
        fun long() = data.readLong()
        fun bool() = data.readBoolean()
        fun text(): String = data.readUTF()
        fun textOrNull(): String? = if (data.readBoolean()) data.readUTF() else null
        fun shared(): String? = textOrNull()?.let { s -> pool.getOrPut(s) { s } }
        fun longOrNull(): Long? = if (data.readBoolean()) data.readLong() else null
    }

    private fun file(key: String) = File(dir, "$key.bin")

    /** Âge de la dernière actualisation (ms), ou null s'il n'y a rien ou si l'horloge a reculé. */
    fun age(key: String): Long? =
        file(key).lastModified().takeIf { it > 0 }?.let { System.currentTimeMillis() - it }?.takeIf { it >= 0 }

    /** La liste du serveur est identique : seule la date change. */
    fun touch(key: String) { file(key).setLastModified(System.currentTimeMillis()) }

    /** Null si la copie manque, vient d'une autre version ou est abîmée. */
    fun <T> read(key: String, codec: Codec<T>): List<T>? {
        val f = file(key)
        if (!f.exists()) return null
        return runCatching {
            DataInputStream(f.inputStream().buffered(BUFFER)).use { d ->
                if (d.readInt() != VERSION) return null
                val n = d.readInt()
                val input = Input(d)
                val out = ArrayList<T>(n.coerceIn(0, 500_000))
                repeat(n) { out += codec.read(input) }
                if (d.readInt() != END) null else out
            }
        }.getOrNull()
    }

    /** Écrit à côté puis remplace : une coupure de courant ne laisse jamais une liste à moitié écrite. */
    fun <T> write(key: String, codec: Codec<T>, items: List<T>) {
        dir.mkdirs()
        val tmp = File(dir, "$key.tmp")
        val ok = runCatching {
            DataOutputStream(tmp.outputStream().buffered(BUFFER)).use { d ->
                d.writeInt(VERSION)
                d.writeInt(items.size)
                for (it in items) codec.write(d, it)
                d.writeInt(END)
            }
        }.isSuccess
        if (!ok || !tmp.renameTo(file(key))) tmp.delete()
    }

    fun clear() { dir.deleteRecursively() }

    companion object {
        private const val VERSION = 0x43_4E_00_01
        private const val END = 0x46_49_4E
        internal const val BUFFER = 64 * 1024

        /** writeUTF refuse les textes de plus de 65 535 octets. */
        internal fun DataOutputStream.text(s: String) = writeUTF(if (s.length > 20_000) s.take(20_000) else s)
        private fun DataOutputStream.textOrNull(s: String?) { writeBoolean(s != null); if (s != null) text(s) }
        private fun DataOutputStream.longOrNull(v: Long?) { writeBoolean(v != null); if (v != null) writeLong(v) }

        val categories = Codec<Category>({ text(it.id); text(it.name) }, { Category(text(), text()) })

        val channels = Codec<LiveChannel>(
            {
                writeInt(it.id); writeInt(it.number); text(it.name); textOrNull(it.logo); textOrNull(it.categoryId)
                textOrNull(it.epgChannelId); writeBoolean(it.hasCatchup); writeInt(it.catchupDays)
            },
            { LiveChannel(int(), int(), text(), textOrNull(), shared(), shared(), bool(), int()) },
        )

        val movies = Codec<VodItem>(
            {
                writeInt(it.id); text(it.name); textOrNull(it.poster); textOrNull(it.categoryId)
                textOrNull(it.extension); textOrNull(it.rating); longOrNull(it.added)
            },
            { VodItem(int(), text(), textOrNull(), shared(), shared() ?: "mp4", shared(), longOrNull()) },
        )

        val series = Codec<Series>(
            {
                writeInt(it.id); text(it.name); textOrNull(it.cover); textOrNull(it.categoryId)
                text(it.plot); textOrNull(it.rating); textOrNull(it.year); longOrNull(it.updated)
            },
            { Series(int(), text(), textOrNull(), shared(), text(), shared(), shared(), longOrNull()) },
        )
    }
}
