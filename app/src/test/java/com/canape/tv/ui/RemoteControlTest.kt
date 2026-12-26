package com.canape.tv.ui

import android.app.Application
import android.content.pm.PackageManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.canape.tv.App
import com.canape.tv.AppViewModel
import com.canape.tv.FAVORITES
import com.canape.tv.Screen
import com.canape.tv.Section
import com.canape.tv.data.Playable
import com.canape.tv.data.SettingsStore
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Parcourt toute l'app à la télécommande, comme sur le canapé, et photographie chaque écran. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class RemoteControlTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var vm: AppViewModel

    @Before fun start() {
        // Comme sur une vraie Fire TV : change le défilement des listes au focus.
        shadowOf(ApplicationProvider.getApplicationContext<Application>().packageManager)
            .setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Demo.installImages(ApplicationProvider.getApplicationContext())
        vm = AppViewModel(ApplicationProvider.getApplicationContext<Application>())
        rule.setContent { AppTheme { App(vm) } }
        settle()
    }

    private fun demo() { rule.runOnUiThread { Demo.fill(vm) }; settle() }

    /** Laisse finir animations, images et listes calculées en arrière-plan. */
    private fun settle() {
        repeat(4) { rule.waitForIdle(); Thread.sleep(60); rule.mainClock.advanceTimeBy(150) }
        rule.waitForIdle()
    }

    private fun dialog() = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }

    private fun press(code: Int, times: Int = 1) = repeat(times) {
        rule.runOnUiThread {
            val view = (dialog()?.window ?: rule.activity.window).decorView
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        settle()
    }

    private fun up(n: Int = 1) = press(KeyEvent.KEYCODE_DPAD_UP, n)
    private fun down(n: Int = 1) = press(KeyEvent.KEYCODE_DPAD_DOWN, n)
    private fun left(n: Int = 1) = press(KeyEvent.KEYCODE_DPAD_LEFT, n)
    private fun right(n: Int = 1) = press(KeyEvent.KEYCODE_DPAD_RIGHT, n)
    private fun ok() = press(KeyEvent.KEYCODE_DPAD_CENTER)
    private fun back() {
        rule.runOnUiThread { dialog()?.onBackPressed() ?: rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun texts(n: SemanticsNode): List<String> =
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.children.flatMap(::texts)

    /** Tout le texte de l'élément qui a le focus. */
    private fun focused(): String =
        rule.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::texts).joinToString(" | ")

    private fun expect(text: String) = assertTrue("Focus attendu sur « $text », trouvé « ${focused()} »", focused().contains(text))

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shot(name: String) { captureScreenRoboImage("build/captures/$name.png") }

    private fun open(s: Section) {
        rule.runOnUiThread { vm.openSection(s) }; settle()
        assertEquals(Screen.Home, vm.screen.value) // jamais un test réussi sur l'écran de connexion
        assertEquals(s, vm.section.value)
    }

    @Test fun accueil() {
        demo()
        shot("01-accueil")
        ok()
        assertEquals(Screen.PlayLive(101), vm.screen.value) // un seul appui : la dernière chaîne
        back()
        assertEquals(Screen.Home, vm.screen.value)
        down(); shot("02-accueil-a-finir")
        down(2); shot("03-accueil-films")
    }

    @Test fun menuEtRetour() {
        demo()
        back(); expect("Accueil"); shot("04-menu")
        down(); expect("TV en direct"); ok()
        assertEquals(Section.LIVE, vm.section.value)
        back(); expect("TV en direct")
        back(); assertEquals(Section.HOME, vm.section.value)
    }

    @Test fun direct() {
        demo(); open(Section.LIVE)
        expect("Canal Azur"); shot("05-direct")
        down(3); left()
        // On revient sur la catégorie ouverte, pas sur la ligne d'en face.
        expect("Toutes"); assertEquals(null, vm.selectedLiveCategory.value)
        shot("06-direct-categories")
        up(); assertEquals(FAVORITES, vm.selectedLiveCategory.value)
        right(); expect("Canal Azur"); down(2); expect("Terres Sauvages"); shot("07-direct-favoris")
        left(); down(); right(); press(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, 2)
        assertTrue(focused(), focused().isNotEmpty()); shot("08-direct-page")
    }

    @Test fun guide() {
        demo(); open(Section.GUIDE)
        assertTrue(focused(), focused().isNotEmpty()); shot("09-guide")
        right(2); val before = focused(); down(6); up(6); assertEquals(before, focused()) // aucune dérive
        down(); shot("10-guide-a-venir")
        val asked = vm.prefs.value.reminders
        ok(); shot("11-guide-rappel"); assertNotEquals(asked, vm.prefs.value.reminders)
        press(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); assertTrue(focused(), focused().isNotEmpty()); shot("12-guide-page")
        rule.runOnUiThread { vm.openSection(Section.GUIDE) }; settle()
        up(6); shot("13-guide-boutons")
    }

    @Test fun filmsEtSeries() {
        demo(); open(Section.MOVIES)
        expect("La Dernière Marée"); down(); right(2); expect("Minuit moins une"); shot("14-films")
        open(Section.SERIES); shot("15-series")
        ok(); settle(); shot("16-fiche-serie"); expect("Sous la digue")
        up(3); expect("Saison 1"); right(); shot("17-fiche-saison-2")
    }

    @Test fun rechercheEtSport() {
        demo(); open(Section.SPORT); shot("18-sport")
        down(2); shot("19-sport-a-venir")
        open(Section.SEARCH); shot("20-recherche")
        rule.runOnUiThread { vm.search("ma") }; Thread.sleep(500); settle(); shot("21-recherche-resultats")
    }

    @Test fun reglages() {
        demo(); open(Section.SETTINGS); expect("Playlists"); shot("22-reglages")
        down(); shot("23-reglages-affichage")
        right(); expect("Ouvrir sur la liste"); ok(); assertTrue(vm.global.value.startOnTv)
        ok(); down(3); left(); expect("Lecture et affichage")
        down(2); right(); expect("Créer un code"); ok(); shot("24-code-parental"); back()
        left(); down(); shot("25-reglages-rappels")
        down(4); shot("26-reglages-premium")
    }

    @Test fun langues() {
        // Catégories : 0 FR, 1 PL, 2 US, 3 NL, 4 MU, 5 BE, 6 sans marque, 7 FR, 8 PL, 9 US…
        rule.runOnUiThread { Demo.fill(vm, listOf("FR", "PL", "US", "NL", "MU", "BE", "")) }; settle()
        open(Section.SETTINGS); down(2); expect("Langues"); settle(); shot("36-langues")
        right(); expect("Toutes les langues")
        down(); expect("Français (FR)"); ok(); assertEquals(setOf("FR"), vm.prefs.value.languages)
        expect("Français (FR)"); shot("37-langues-choix") // le focus ne bouge pas : on peut en cocher plusieurs
        assertEquals(setOf("0", "6", "7"), vm.channels.value.map { it.categoryId }.toSet())
        rule.runOnUiThread { vm.setShowUntagged(false) }; settle()
        assertEquals(setOf("0", "7"), vm.channels.value.map { it.categoryId }.toSet())
        assertEquals(setOf("0"), vm.vod.value.map { it.categoryId }.toSet())
        assertEquals(setOf("0"), vm.series.value.map { it.categoryId }.toSet())
        assertEquals(setOf("0"), vm.recentMovies.value.map { it.categoryId }.toSet())
        assertTrue(vm.liveCategories.value.all { it.name.startsWith("FR") })
        rule.runOnUiThread { vm.search("ca") }; Thread.sleep(500); settle()
        assertTrue(vm.searchResults.value.channels.all { it.categoryId in setOf("0", "7") })
        open(Section.LIVE); shot("38-direct-langue"); left(); up()
        assertEquals(FAVORITES, vm.selectedLiveCategory.value)
        assertEquals(vm.prefs.value.favorites, vm.channels.value.map { it.id }) // les favoris ne sont jamais écartés
        rule.runOnUiThread { vm.clearLanguages(); vm.selectedLiveCategory.value = null }; settle()
        assertTrue(vm.channels.value.map { it.categoryId }.containsAll(listOf("1", "2", "3")))
    }

    /** 15 000 chaînes et 120 000 films : enregistrer une lecture ou un favori ne doit jamais bloquer l'écran. */
    @Test fun grosCatalogue() {
        rule.runOnUiThread { Demo.fill(vm, extraChannels = 15_000, extraFilms = 120_000) }
        fun until(what: String, ok: () -> Boolean) {
            val end = System.currentTimeMillis() + 20_000
            while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); settle() }
        }
        until("films") { vm.vod.value.size == 120_018 }
        until("nouveautés") { vm.recentMovies.value.size == 18 } // les films ajoutés n'ont pas d'affiche
        assertEquals("La Dernière Marée", vm.recentMovies.value.first().name)
        open(Section.MOVIES); expect("La Dernière Marée"); shot("39-gros-catalogue")

        // Travail fait sur le fil d'affichage à chaque enregistrement de la position de lecture.
        val times = (1..10).map { k ->
            val before = System.nanoTime()
            rule.runOnUiThread {
                vm.progress.value = vm.progress.value.map { it.copy(positionMs = it.positionMs + k) }
                vm.toggleFavorite(vm.channels.value.first())
            }
            rule.waitForIdle()
            (System.nanoTime() - before) / 1_000_000
        }
        println("GROS CATALOGUE : fil d'affichage occupé ${times.sorted()} ms")
        assertTrue("écran bloqué : $times", times.sorted()[5] < 250)

        rule.runOnUiThread { vm.selectedVodCategory.value = "2" }
        until("catégorie") { vm.vod.value.size == 40_006 }
        rule.runOnUiThread { vm.selectedLiveCategory.value = "3" }
        until("chaînes") { vm.channels.value.size == 1_508 }
        rule.runOnUiThread { vm.search("archives n° 119999") }
        until("recherche") { vm.searchResults.value.movies.singleOrNull()?.id == 129_999 }
    }

    @Test fun lecteurDirect() {
        demo(); rule.runOnUiThread { vm.watchChannel(vm.homeChannels.value.first()) }; settle(); shot("27-lecteur-bandeau")
        ok(); expect("Canal Azur"); shot("28-lecteur-liste")
        left(); expect("Toutes les chaînes"); shot("29-lecteur-categories")
        up(); ok(); down(); ok()
        press(KeyEvent.KEYCODE_MENU); expect("favoris"); shot("30-lecteur-options")
        back(); assertTrue(vm.screen.value is Screen.PlayLive)
        back(); assertEquals(Screen.Home, vm.screen.value)
    }

    @Test fun lecteurFilm() {
        demo()
        rule.runOnUiThread { vm.screen.value = Screen.PlayVod(Playable("movie:3", "Le Cartographe", null, null, "", true)) }
        settle(); shot("31-film")
        down(); settle(); shot("32-film-commandes")
        right(3); ok(); shot("33-film-audio"); back()
        back(); assertTrue(vm.screen.value is Screen.PlayVod)
        back(); assertEquals(Screen.Home, vm.screen.value)
    }

    @Test fun connexionEtCode() {
        demo()
        rule.runOnUiThread { vm.screen.value = Screen.Login() }; settle(); shot("34-connexion")
        rule.runOnUiThread { vm.screen.value = Screen.Home }
        rule.runOnUiThread { vm.global.value = vm.global.value.copy(pinHash = SettingsStore.hashPin("1234")) }
        open(Section.LIVE); left()
        var opened = false
        rule.runOnUiThread { vm.withPin("live", vm.allLiveCategories.value.first { it.name.startsWith("XXX") }) { opened = true } }
        settle()
        listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3).forEach { press(it) }
        shot("35-code"); press(KeyEvent.KEYCODE_4)
        assertTrue(opened)
    }
}
