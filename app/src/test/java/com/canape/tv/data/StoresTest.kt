package com.canape.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/** Copies locales des listes et du guide : rien ne doit se perdre, et un fichier abîmé ne doit jamais bloquer l'app. */
class StoresTest {
    @get:Rule val tmp = TemporaryFolder()

    private val movies = listOf(
        VodItem(1, "Été à l'île 🎬", "http://img/1.jpg", "3", "mkv", "7.5", 1_700_000_000),
        VodItem(2, "Sans rien", null, null, "mp4", null, null),
    )

    @Test fun `listes - relues a l'identique`() {
        val store = ListStore(tmp.root)
        store.write("films", ListStore.movies, movies)
        assertEquals(movies, store.read("films", ListStore.movies))
        val chans = listOf(LiveChannel(1, 5, "TF1", "http://l/1.png", "2", "tf1.fr", true, 3), LiveChannel(2, 0, "X", null, null, null, false))
        store.write("tv", ListStore.channels, chans)
        assertEquals(chans, store.read("tv", ListStore.channels))
        val series = listOf(Series(1, "S", null, "1", "é".repeat(600), null, "2021", 5), Series(2, "T", "http://c", null, "", "8", null))
        store.write("series", ListStore.series, series)
        assertEquals(series, store.read("series", ListStore.series))
        val cats = listOf(Category("1", "FR | Cinéma"))
        store.write("cats", ListStore.categories, cats)
        assertEquals(cats, store.read("cats", ListStore.categories))
    }

    @Test fun `listes - copie absente, coupee ou etrangere ignoree`() {
        val store = ListStore(tmp.root)
        assertNull(store.read("films", ListStore.movies)); assertNull(store.age("films"))
        store.write("films", ListStore.movies, movies)
        assertTrue(store.age("films")!! < 60_000)
        val f = File(tmp.root, "films.bin")
        val bytes = f.readBytes()
        f.writeBytes(bytes.copyOf(bytes.size - 6)); assertNull(store.read("films", ListStore.movies))
        f.writeText("""[{"stream_id":1}]"""); assertNull(store.read("films", ListStore.movies))
        f.setLastModified(System.currentTimeMillis() + 3_600_000); assertNull("horloge reculée", store.age("films"))
    }

    private fun xml(vararg p: String) = "<tv>" + p.joinToString("")
    private fun prog(ch: String, h: Int, title: String = "T$h", desc: String = "D$h") =
        """<programme start="202612%02d0000 +0000" stop="202612%02d0000 +0000" channel="$ch"><title>$title</title><desc>$desc</desc></programme>"""
            .format(1600 + h, 1601 + h)

    private val from = XmltvParser.parseTime("20261216000000 +0000")!!

    @Test fun `guide - converti puis relu pour les seules chaines voulues`() {
        val g = GuideStore(File(tmp.root, "guide.bin"))
        val text = xml(prog("TF1.fr", 20), prog("m6", 20), prog("tf1.fr", 22), prog("tf1.fr", 21), prog("tf1.fr", 21), prog("ailleurs", 1)) + "</tv>"
        assertTrue(g.import(text.byteInputStream(), setOf("tf1.fr", "TF1.FR", "m6"), from, from + 86_400))
        assertNotNull(g.age())
        val all = g.read(setOf("tf1.fr", "TF1.FR", "m6", "absente"), from, from + 86_400)!!
        assertEquals(setOf("tf1.fr", "TF1.FR", "m6"), all.keys)
        assertEquals(listOf("T20", "T21", "T22"), all.getValue("TF1.FR").map { it.title })
        assertEquals("D21", all.getValue("tf1.fr")[1].description)
        assertEquals(3600L, all.getValue("m6")[0].let { it.end - it.start })
        val part = g.read(setOf("tf1.fr"), from + 21 * 3600 + 60, from + 86_400, descriptionBudget = 0)!!
        assertEquals(listOf("T21", "T22"), part.getValue("tf1.fr").map { it.title })
        assertEquals("", part.getValue("tf1.fr")[0].description)
    }

    @Test fun `guide - un telechargement coupe ne remplace pas le guide recent`() {
        val g = GuideStore(File(tmp.root, "guide.bin"))
        val good = xml(prog("a", 1), prog("a", 2)) + "</tv>"
        val cut = xml(prog("a", 1)) + "<programme start=\"2026"
        assertTrue("sans rien d'autre, mieux vaut un début de guide", g.import(cut.byteInputStream(), setOf("a"), from, from + 86_400))
        assertTrue(g.import(good.byteInputStream(), setOf("a"), from, from + 86_400))
        assertFalse(g.import(cut.byteInputStream(), setOf("a"), from, from + 86_400))
        assertFalse(g.import("<html>".byteInputStream(), setOf("a"), from, from + 86_400))
        assertEquals(2, g.read(setOf("a"), from, from + 86_400)!!.getValue("a").size)
        File(tmp.root, "guide.bin").writeText("abîmé"); assertNull(g.read(setOf("a"), from, from + 86_400))
    }

    @Test fun `dates du guide - memes resultats que SimpleDateFormat`() {
        val f = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        for (s in listOf("20240229235959 +0100", "20261216200000 -0530", "20250330013000 +0000", "20000101000000 +0000", "20261231233000 +0200"))
            assertEquals(s, f.parse(s)!!.time / 1000, XmltvParser.parseTime(s))
        val local = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        assertEquals(local.parse("20260716203000")!!.time / 1000, XmltvParser.parseTime("20260716203000"))
        assertNull(XmltvParser.parseTime("2026")); assertNull(XmltvParser.parseTime("2026121x200000 +0000")); assertNull(XmltvParser.parseTime(null))
    }

    @Test fun `reprise - positions relues apres ecriture groupee`() {
        val f = File(tmp.root, "p.json")
        ProgressStore(f).putAll((1..310).map { WatchProgress("movie:$it", "F$it", null, null, 100_000, 200_000, it.toLong()) })
        val back = ProgressStore(f).all()
        assertEquals(300, back.size); assertEquals("movie:310", back.first().key)
    }
}
