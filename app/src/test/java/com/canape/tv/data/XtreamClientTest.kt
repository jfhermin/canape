package com.canape.tv.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class XtreamClientTest {

    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun client(user: String = "jeff", pass: String = "s3cret") =
        XtreamClient(http, Credentials(server.url("/").toString().trimEnd('/'), user, pass))

    // ---------- Saisie utilisateur ----------

    @Test fun `saisie - ajoute http et garde le port`() {
        val c = XtreamClient.parseUserInput("  exemple.tv:8080/ ", " jeff ", "pw")
        assertEquals("http://exemple.tv:8080", c.server)
        assertEquals("jeff", c.username)
        assertEquals("pw", c.password)
    }

    @Test fun `saisie - URL M3U complete fournit les identifiants`() {
        val c = XtreamClient.parseUserInput(
            "http://exemple.tv:8080/get.php?username=bob&password=xyz&type=m3u_plus&output=ts", "", "")
        assertEquals("http://exemple.tv:8080", c.server)
        assertEquals("bob", c.username)
        assertEquals("xyz", c.password)
    }

    @Test fun `saisie - https conserve et chemin retire`() {
        val c = XtreamClient.parseUserInput("https://exemple.tv/panel/x", "a", "b")
        assertEquals("https://exemple.tv", c.server)
    }

    @Test fun `saisie - erreurs explicites`() {
        expectError("Indiquez") { XtreamClient.parseUserInput("", "a", "b") }
        expectError("requis") { XtreamClient.parseUserInput("exemple.tv", "", "") }
        expectError("invalide") { XtreamClient.parseUserInput("http://", "a", "b") }
    }

    @Test fun `saisie - schemas dangereux refuses`() {
        expectError("invalide") { XtreamClient.parseUserInput("file:///etc/passwd", "a", "b") }
        expectError("invalide") { XtreamClient.parseUserInput("javascript:alert(1)", "a", "b") }
    }

    // ---------- Construction des URL (sécurité) ----------

    @Test fun `url - caracteres speciaux du mot de passe encodes`() {
        val url = client(pass = "a/b?c#d").liveUrl(42, "ts")
        assertTrue(url, url.endsWith("/live/jeff/a%2Fb%3Fc%23d/42.ts"))
    }

    @Test fun `url - format inconnu ramene a ts`() {
        assertTrue(client().liveUrl(1, "../../x").endsWith("/1.ts"))
        assertTrue(client().liveUrl(1, "m3u8").endsWith("/1.m3u8"))
    }

    @Test fun `url - film avec extension`() {
        val item = VodItem(7, "Film", null, null, "mkv", null)
        assertTrue(client().vodUrl(item).endsWith("/movie/jeff/s3cret/7.mkv"))
    }

    // ---------- Analyse JSON tolérante ----------

    @Test fun `chaines - nombres en texte, champs nuls et logos locaux filtres`() {
        val raw = """[
          {"num":"1","name":" TF1 ","stream_id":"101","stream_icon":"http://logo/tf1.png","category_id":"3","tv_archive":1},
          {"num":2,"name":null,"stream_id":102,"stream_icon":"file:///data/data/x","category_id":null},
          {"name":"sans id"},
          "pas un objet"
        ]"""
        val list = XtreamClient.parseLiveStreams(raw)
        assertEquals(2, list.size)
        assertEquals(LiveChannel(101, 1, "TF1", "http://logo/tf1.png", "3", null, true), list[0])
        assertEquals("Sans nom", list[1].name)
        assertNull("file:// doit être ignoré", list[1].logo)
        assertFalse(list[1].hasCatchup)
    }

    @Test fun `listes - objet vide ou JSON invalide donnent une liste vide`() {
        assertTrue(XtreamClient.parseLiveStreams("{}").isEmpty())
        assertTrue(XtreamClient.parseCategories("<html>erreur</html>").isEmpty())
        assertTrue(XtreamClient.parseVodStreams("").isEmpty())
    }

    @Test fun `listes - doublons retires et tableau tronque garde le debut`() {
        val dup = """[{"stream_id":1,"name":"A"},{"stream_id":1,"name":"A bis"},{"stream_id":2,"name":"B"}]"""
        assertEquals(listOf(1, 2), XtreamClient.parseLiveStreams(dup).map { it.id })
        val cats = """[{"category_id":"5","category_name":"x"},{"category_id":"5","category_name":"y"}]"""
        assertEquals(1, XtreamClient.parseCategories(cats).size)
        val cut = """[{"stream_id":1,"name":"A"},{"stream_id":2,"na"""
        assertEquals(listOf(1), XtreamClient.parseVodStreams(cut).map { it.id })
    }

    @Test fun `listes - 200 000 films lus en flux sans saturer la memoire`() {
        val n = 200_000
        val input = object : java.io.InputStream() {
            var i = -1; var buf = "[".toByteArray(); var pos = 0
            override fun read(): Int {
                if (pos >= buf.size) {
                    i++
                    if (i > n) return -1
                    buf = if (i == n) "]".toByteArray()
                    else ((if (i > 0) "," else "") + """{"stream_id":$i,"name":"Film numéro $i","stream_icon":"http://img/$i.jpg","category_id":"${i % 50}","container_extension":"mkv","plot":"${"x".repeat(300)}"}""").toByteArray()
                    pos = 0
                }
                return buf[pos++].toInt() and 0xFF
            }
        }
        assertEquals(n, XtreamClient.readVodStreams(input).items.size)
    }

    @Test fun `listes - une reponse coupee ou une page d'erreur est signalee`() {
        fun read(raw: String) = XtreamClient.readVodStreams(raw.byteInputStream())
        assertTrue(read("""[{"stream_id":1,"name":"A"}]""").complete)
        assertTrue(read("[]").complete)
        assertFalse(read("""[{"stream_id":1,"name":"A"},{"stream_id":2,"na""").complete)
        assertFalse(read("<html>erreur</html>").complete)
        assertFalse(read("""[{"stream_id":1}<br>Warning""").complete)
    }

    @Test fun `listes - champs imbriques et inconnus sautes`() {
        val raw = """[{"category_ids":[1,2],"info":{"stream_id":9},"stream_id":"3","name":["x"],"rating":7.5,"added":"12"}]"""
        assertEquals(VodItem(3, "Sans titre", null, null, "mp4", "7.5", 12), XtreamClient.parseVodStreams(raw).single())
    }

    @Test fun `affiches - adresses gardees, corrigees ou refusees`() {
        assertEquals("http://img/a.jpg?x=1", XtreamClient.webUrl(" http://img/a.jpg?x=1 "))
        assertEquals("http://img/a%20b.jpg", XtreamClient.webUrl("http://img/a b.jpg"))
        assertNull(XtreamClient.webUrl("http://"))
        assertNull(XtreamClient.webUrl("content://img/a"))
        assertNull(XtreamClient.webUrl("n/a"))
    }

    @Test fun `reseau - liste lue au fil de l'eau`() = runBlocking {
        server.enqueue(MockResponse().setBody("""[{"stream_id":1,"name":"A"}]"""))
        assertEquals(1, client().fetchList("get_vod_streams", XtreamClient::readVodStreams).items.size)
        server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST))
        expectError("injoignable") { runBlocking { client().fetchList("get_vod_streams", XtreamClient::readVodStreams) } }
    }

    @Test fun `films - extension non sure remplacee par mp4`() {
        val raw = """[{"stream_id":1,"name":"A","container_extension":"mkv"},
                      {"stream_id":2,"name":"B","container_extension":"mp4/../../x"},
                      {"stream_id":3,"name":"C"}]"""
        assertEquals(listOf("mkv", "mp4", "mp4"), XtreamClient.parseVodStreams(raw).map { it.extension })
    }

    @Test fun `epg - titres base64 decodes et tries`() {
        val raw = """{"epg_listings":[
          {"title":"U3VpdGU=","description":"","start_timestamp":"2000","stop_timestamp":"3000"},
          {"title":"Sm91cm5hbCDDqXTDqQ==","description":"SW5mb3M=","start_timestamp":"1000","stop_timestamp":"2000"},
          {"title":"x","start_timestamp":null}
        ]}"""
        val list = XtreamClient.parseShortEpg(raw)
        assertEquals(listOf("Journal été", "Suite"), list.map { it.title })
        assertEquals("Infos", list[0].description)
    }

    @Test fun `epg - progression bornee`() {
        val e = EpgEntry("t", "", 100, 200)
        assertEquals(0f, e.progress(50), 0f)
        assertEquals(0.5f, e.progress(150), 0.001f)
        assertEquals(1f, e.progress(500), 0f)
        assertEquals(0f, EpgEntry("t", "", 200, 200).progress(200), 0f)
    }

    // ---------- Authentification (serveur simulé) ----------

    @Test fun `auth - succes`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"user_info":{"auth":1,"status":"Active","exp_date":"1767225600","max_connections":"2",
                "allowed_output_formats":["m3u8","ts"]},"server_info":{}}"""))
        val info = client().authenticate()
        assertEquals(2, info.maxConnections)
        assertEquals(listOf("m3u8", "ts"), info.allowedFormats)
        val req = server.takeRequest()
        assertEquals("/player_api.php?username=jeff&password=s3cret", req.path)
    }

    @Test fun `auth - mauvais identifiants`() {
        server.enqueue(MockResponse().setBody("""{"user_info":{"auth":0}}"""))
        expectError("refusé") { runBlocking { client().authenticate() } }
    }

    @Test fun `auth - abonnement expire`() {
        server.enqueue(MockResponse().setBody("""{"user_info":{"auth":1,"status":"Expired"}}"""))
        expectError("Expired") { runBlocking { client().authenticate() } }
    }

    @Test fun `auth - serveur non Xtream`() {
        server.enqueue(MockResponse().setBody("<html>bonjour</html>"))
        expectError("Xtream") { runBlocking { client().authenticate() } }
    }

    @Test fun `erreurs - le message ne contient jamais le mot de passe`() {
        server.enqueue(MockResponse().setResponseCode(500))
        val e1 = runCatching { runBlocking { client().raw("get_live_streams") } }.exceptionOrNull()!!
        assertTrue(e1.message!!.contains("500"))
        assertFalse(e1.message!!.contains("s3cret"))

        server.shutdown() // serveur injoignable
        val e2 = runCatching { runBlocking { client().raw("get_live_streams") } }.exceptionOrNull()!!
        assertTrue(e2 is XtreamException)
        assertFalse(e2.message!!.contains("s3cret"))
        server = MockWebServer().apply { start() }
    }

    private fun expectError(fragment: String, block: () -> Unit) {
        try {
            block(); fail("Exception attendue")
        } catch (e: XtreamException) {
            assertTrue("« ${e.message} » devrait contenir « $fragment »", e.message!!.contains(fragment))
        }
    }
}
