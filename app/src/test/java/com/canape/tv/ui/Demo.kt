package com.canape.tv.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.canape.tv.AppViewModel
import com.canape.tv.data.Category
import com.canape.tv.data.EpgEntry
import com.canape.tv.data.Episode
import com.canape.tv.data.LiveChannel
import com.canape.tv.data.ProfilePrefs
import com.canape.tv.data.Reminder
import com.canape.tv.data.Series
import com.canape.tv.data.SeriesInfo
import com.canape.tv.data.VodItem
import com.canape.tv.data.WatchProgress

/** Contenu fictif pour les tests d'interface : aucune vraie chaîne, aucun vrai film. */
object Demo {
    private val names = listOf("Horizon 1", "Canal Azur", "Ciné Large", "Sport Arena", "Info Matin", "Terres Sauvages",
        "Jeunesse+", "Musique Live", "Région Ouest", "Histoire & Co", "Série Club", "Cuisine TV", "Voyage", "Sport Arena 2",
        "Ciné Classique", "Docu Science", "Le Direct", "Comédie", "Nature HD", "Automoto") + (21..80).map { "Chaîne découverte $it" }
    private val shows = listOf(
        "Le grand journal du soir" to "Toute l'actualité de la journée, avec reportages, invités en plateau et le point complet sur la météo du lendemain.",
        "Les falaises du nord" to "Une enquêtrice revient dans son village natal après la disparition d'un marin. Les secrets de famille refont surface.",
        "Football : Nantes - Lens" to "Championnat, 17e journée. Deux équipes au coude à coude pour une place européenne.",
        "À table en trente minutes" to "Trois recettes simples et de saison pour les soirs de semaine.",
        "La mer vue du ciel" to "Un survol des côtes atlantiques, de l'estuaire aux îles.",
        "Tennis : finale du tournoi d'hiver" to "La finale en direct, commentée par deux anciens champions.",
        "Questions pour la nuit" to "Le jeu qui récompense les couche-tard.",
    )
    private val films = listOf("La Dernière Marée", "Nuit blanche à Lisbonne", "Le Cartographe", "Les Enfants du rail", "Orage d'été",
        "Une place au soleil couchant", "Le Pont de verre", "Minuit moins une", "L'Archipel", "Sans retour", "Le Jardin d'hiver",
        "Cap au sud", "Les Passagers", "Deux saisons", "Le Silence des dunes", "Altitude", "Rue des Lilas", "Le Veilleur")

    /** [tags] : marques de langue mises devant les catégories, à tour de rôle (« FR | Cinéma »). */
    fun fill(vm: AppViewModel, tags: List<String> = emptyList(), extraChannels: Int = 0, extraFilms: Int = 0) {
        fun tag(i: Int, n: String) = if (tags.isEmpty()) n else tags[i % tags.size].let { if (it.isEmpty()) n else "$it | $n" }
        val now = System.currentTimeMillis() / 1000
        val base = now / 1800 * 1800
        val cats = listOf("Généralistes", "Cinéma", "Sport", "Informations", "Documentaires", "Jeunesse", "Musique", "Régions",
            "Belgique", "Suisse", "Canada", "XXX Adultes", "Radios").mapIndexed { i, n -> Category("$i", tag(i, n)) }
        val chans = names.mapIndexed { i, n ->
            LiveChannel(100 + i, i + 1, n, if (i % 9 == 8) null else "logo:$i:$n", "${i % 10}", "epg$i", i % 3 == 0, if (i % 3 == 0) 3 else 0)
        }
        val more = (0 until extraChannels).map { LiveChannel(10_000 + it, 1_000 + it, "Chaîne lointaine $it", null, "${it % 10}", null, false) }
        val guide = chans.mapIndexed { i, ch ->
            var t = base - 5 * 3600L - (i % 4) * 600
            ch.epgChannelId!! to buildList {
                var k = i
                while (t < now + 40 * 3600) {
                    val len = listOf(1800L, 5400L, 3600L, 6300L, 2700L)[k % 5]
                    val (title, text) = shows[k % shows.size]
                    add(EpgEntry(title, text, t, t + len)); t += len; k++
                }
            }
        }.toMap()
        val movies = films.mapIndexed { i, n -> VodItem(i + 1, n, "poster:$i:$n", "${i % 3}", "mp4", "${5 + i % 4}.${i % 10}", 1_000_000L - i) } +
            (0 until extraFilms).map { VodItem(10_000 + it, "Film d'archives n° $it", null, "${it % 3}", "mp4", null, 1_000L + it) }
        val series = listOf("Port-Gris", "Les Héritiers du phare", "Zone blanche-neige", "Commissaire Vallon", "La Ligne 9", "Outremer", "Hautes Terres")
            .mapIndexed { i, n -> Series(i + 1, n, "poster:${i + 30}:$n", "${i % 2}", "Dans une petite ville portuaire, une série de disparitions réveille " +
                "une affaire vieille de vingt ans. Une jeune policière et un journaliste à la retraite unissent leurs forces.", "7.${i}", "202${i % 6}", 100L - i) }
        val episodes = (1..3).map { s -> s to (1..8).map { e ->
            Episode(s * 100 + e, s, e, listOf("Marée basse", "Le retour", "Sous la digue", "Lettres mortes", "Le témoin", "Brouillard", "La jetée", "Aube")[e - 1], "mp4", "", 3120, null) } }
        vm.showDemo(
            cats, chans + more, guide,
            listOf("Nouveautés", "Drames", "Thrillers").mapIndexed { i, n -> Category("$i", tag(i, n)) }, movies,
            listOf("Séries françaises", "Séries du monde").mapIndexed { i, n -> Category("$i", tag(i, n)) }, series,
            mapOf(1 to SeriesInfo(episodes)),
            listOf(
                WatchProgress("episode:103", "Port-Gris", "S1 · É3 · Sous la digue", "poster:30:Port-Gris", 1_500_000, 3_120_000, 5, 1),
                WatchProgress("movie:3", films[2], null, "poster:2:${films[2]}", 3_600_000, 6_600_000, 4),
                WatchProgress("movie:9", films[8], null, "poster:8:${films[8]}", 1_200_000, 5_400_000, 3),
                WatchProgress("episode:102", "Port-Gris", "S1 · É2", "poster:30:Port-Gris", 3_100_000, 3_120_000, 2, 1),
            ),
            ProfilePrefs(
                lastChannelId = 101, favorites = listOf(100, 101, 103, 105, 109, 113), pinnedCategories = listOf("live:2"),
                failedChannels = mapOf(106 to now),
                reminders = listOf(guide["epg3"]!!.first { it.start > now }.let { Reminder(103, "Sport Arena", it.title, it.start, it.end) }),
                recentSearches = listOf("football", "port-gris"),
            ),
        )
    }

    /** Images dessinées sur place à partir de l'adresse : « logo:3:Nom » ou « poster:3:Titre ». */
    fun installImages(context: Context) {
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    val (kind, i, name) = (chain.request.data as String).split(":", limit = 3)
                    return SuccessResult(draw(kind == "poster", i.toInt(), name).asImage(), chain.request, DataSource.MEMORY)
                }
            })
        }.build())
    }

    private fun draw(poster: Boolean, i: Int, name: String): Bitmap {
        val w = if (poster) 300 else 320; val h = if (poster) 450 else 180
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val hue = (i * 47) % 360f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (poster) {
            p.shader = LinearGradient(0f, 0f, 200f, 450f, Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.75f)), Color.HSVToColor(floatArrayOf((hue + 40) % 360, 0.7f, 0.2f)), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, 300f, 450f, p)
            p.shader = null; p.color = Color.HSVToColor(110, floatArrayOf((hue + 180) % 360, 0.3f, 1f)); c.drawCircle(80f + i * 31 % 160, 170f, 90f, p)
        }
        p.shader = null; p.color = if (poster) Color.WHITE else Color.HSVToColor(floatArrayOf(hue, 0.45f, 1f)); p.isFakeBoldText = true
        p.textSize = if (poster) 34f else 46f; p.textAlign = Paint.Align.CENTER
        val words = name.split(" ")
        val lines = if (words.size > 1) listOf(words.take((words.size + 1) / 2).joinToString(" "), words.drop((words.size + 1) / 2).joinToString(" ")) else listOf(name)
        lines.forEachIndexed { k, l -> c.drawText(l, w / 2f, (if (poster) 370f else h / 2f + 16 - (lines.size - 1) * 26) + k * 48, p) }
        return b
    }
}
