package com.canape.tv.data

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FeaturesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `xmltv - filtre chaines et fenetre, fuseaux, casse`() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
<tv>
  <channel id="tf1.fr"><display-name>TF1</display-name></channel>
  <programme start="20261216200000 +0100" stop="20261216210000 +0100" channel="TF1.fr">
    <title lang="fr">Journal</title><desc>Infos du soir</desc>
  </programme>
  <programme start="20261216210000 +0100" stop="20261216230000 +0100" channel="tf1.fr">
    <title>Film &amp; débat</title><category>Film</category>
  </programme>
  <programme start="20261216200000 +0100" stop="20261216210000 +0100" channel="autre.fr"><title>X</title></programme>
  <programme start="20261201200000 +0100" stop="20261201210000 +0100" channel="tf1.fr"><title>Ancien</title></programme>
</tv>"""
        val from = XmltvParser.parseTime("20261216000000 +0100")!!
        val res = XmltvParser.parse(xml.byteInputStream(), setOf("tf1.fr"), from, from + 86_400)
        assertEquals(setOf("tf1.fr"), res.keys)
        val list = res.getValue("tf1.fr")
        assertEquals(listOf("Journal", "Film & débat"), list.map { it.title })
        assertEquals("Infos du soir", list[0].description)
        assertEquals(3600L, list[0].end - list[0].start)
    }

    @Test fun `xmltv - fichier coupe garde le debut`() {
        val xml = """<tv><programme start="20261216200000 +0000" stop="20261216210000 +0000" channel="a"><title>Un</title></programme><programme start="2026121621"""
        val res = XmltvParser.parse(xml.byteInputStream(), setOf("a"), 0, Long.MAX_VALUE)
        assertEquals(1, res.getValue("a").size)
    }

    @Test fun `series - episodes en objet ou en tableau`() {
        val obj = """{"info":{},"episodes":{"2":[{"id":"21","episode_num":"1","title":"S2E1","container_extension":"mkv","season":2}],
            "1":[{"id":"12","episode_num":2,"title":"S1E2","season":1,"info":{"duration_secs":"2700","movie_image":"http://i/1.jpg"}},
                 {"id":"11","episode_num":1,"title":"S1E1","season":1}]}}"""
        val info = XtreamClient.parseSeriesInfo(obj)
        assertEquals(listOf(1, 2), info.seasons.map { it.first })
        assertEquals(listOf(11, 12, 21), info.allEpisodes.map { it.id })
        assertEquals(2700, info.allEpisodes[1].durationSec)
        assertEquals("mkv", info.allEpisodes[2].extension)
        val arr = """{"episodes":[[{"id":5,"season":1,"episode_num":1}]]}"""
        assertEquals(1, XtreamClient.parseSeriesInfo(arr).allEpisodes.size)
        assertTrue(XtreamClient.parseSeriesInfo("[]").seasons.isEmpty())
    }

    @Test fun `series - liste`() {
        val raw = """[{"series_id":"9","name":"Lupin","cover":"http://c/9.jpg","category_id":"4","plot":"Un voleur","releaseDate":"2021-01-08","rating":"7.5"},
                      {"series_id":9,"name":"doublon"}]"""
        val s = XtreamClient.parseSeries(raw)
        assertEquals(1, s.size)
        assertEquals("2021", s[0].year)
    }

    @Test fun `replay - URL au fuseau du serveur`() {
        val c = XtreamClient(OkHttpClient(), Credentials("http://ex.tv:80", "jeff", "pw"))
        val start = XmltvParser.parseTime("20261216200000 +0000")!!
        val url = c.replayUrl(42, start, start + 3600, "Europe/Paris")
        assertTrue(url, url.endsWith("/timeshift/jeff/pw/60/2026-12-16:21-00/42.ts"))
    }

    @Test fun `reprise - sauvegarde, relecture, seuils`() {
        val f = tmp.newFile("progress.json").apply { delete() }
        val store = ProgressStore(f)
        store.put(WatchProgress("movie:1", "Film", null, null, 600_000, 6_000_000, 10))
        store.put(WatchProgress("episode:2", "Ep", "S1E2", null, 5_900_000, 6_000_000, 20, seriesId = 7))
        val again = ProgressStore(f)
        assertEquals(listOf("episode:2", "movie:1"), again.all().map { it.key })
        assertTrue(again.get("movie:1")!!.isResumable)
        assertTrue(!again.get("episode:2")!!.isResumable) // presque fini
        assertEquals(7, again.get("episode:2")!!.seriesId)
        assertNull(again.get("inconnu"))
    }
}
