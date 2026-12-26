package com.canape.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguagesTest {
    private fun cat(expected: String, vararg names: String) =
        names.forEach { assertEquals(it, expected, Languages.ofCategory(it).sorted().joinToString(",")) }
    private fun name(expected: String, vararg names: String) =
        names.forEach { assertEquals(it, expected, Languages.ofName(it).sorted().joinToString(",")) }

    @Test fun `categories - formats courants`() {
        cat("FR", "FR | Sport", "FR| CINÉMA", "|FR| Films", "[FR] Info", "┃FR┃ GÉNÉRALISTES", "FR: Sport", "FR - Sport", "FR-SPORT",
            "4K-FR | Films", "FR HD | TNT", "FR ᴴᴰ | TNT", "## FR ## Sport", "fr | sport", "SPORT | FR", "Films (FR)", "VOD - FR",
            "FR SPORT", "FILMS FR", "Séries françaises", "Coupe de France", "FILMS VOSTFR", "🇫🇷 Sport")
        cat("PL", "PL | Filmy", "|PL| Sport", "Polska TV"); cat("NL", "NL | Films", "Nederland"); cat("BE", "BE | Sport", "Belgique")
        cat("MU", "MU | Général", "|MU| TV"); cat("US", "US| NEWS"); cat("UK", "UK: SPORT")
        cat("EN,FR", "FR/EN | Films", "FR-EN | Films")
    }

    @Test fun `categories - code inconnu garde tel quel`() { cat("ZK", "ZK | Divers", "|ZK| TV") }

    @Test fun `categories - sans langue`() =
        cat("", "Sport", "Nouveautés", "VIP | Cinéma", "HD | Sport", "4K | Films", "24/7 | Comédie", "MULTI | Films", "TF1 | Replay",
            "EN DIRECT", "EN CE MOMENT", "US OPEN TENNIS", "BE IN SPORTS", "NO LIMIT", "XXX Adultes", "Apple TV+", "", "|||")

    @Test fun `noms - seulement une marque nette`() {
        name("FR", "FR: TF1", "FR | TF1 HD", "|FR| M6", "FR - Arte", "FR HD: Canal", "🇫🇷 TF1", "Amélie (FR)", "Amélie [VOSTFR]")
        name("US", "US: CNN"); name("MU", "MU| MBC 1")
        name("", "TF1", "Ça : chapitre 2", "It: Chapter Two", "Us", "France 2", "CANAL+ | Sport", "beIN SPORTS 1", "Dune (2021)", "OZ: le film", "")
    }

    private val cats = listOf(Category("1", "FR | Sport"), Category("2", "PL | Filmy"), Category("3", "US | News"),
        Category("4", "Divers"), Category("5", "Mélange"), Category("6", "UK | Kids"))
    private val items = listOf("1" to "beIN", "2" to "Kino", "3" to "CNN", "4" to "Mire", "5" to "FR: Arte", "5" to "PL: TVP", "6" to "CBeebies", "1" to "US: ESPN")
    private fun run(c: LangChoice) = Languages.filter(cats, items, c, { it.first }, { it.second })

    @Test fun `filtre - rien de coche montre tout`() { run(LangChoice()).let { assertEquals(cats, it.cats); assertEquals(items, it.items) } }

    @Test fun `filtre - categorie avant nom, non classes au choix`() {
        run(LangChoice(setOf("FR"), showUntagged = false)).let {
            assertEquals(listOf("1", "5"), it.cats.map { c -> c.id })
            assertEquals(listOf("beIN", "FR: Arte", "US: ESPN"), it.items.map { i -> i.second })
        }
        assertEquals(listOf("1", "4", "5"), run(LangChoice(setOf("FR"))).cats.map { it.id })
    }

    @Test fun `anglais groupe ou separe`() {
        val en = LangChoice(setOf("EN"), showUntagged = false)
        assertEquals(listOf("3", "6"), run(en).cats.map { it.id })
        val split = Languages.withSplit(en, true)
        assertEquals(listOf("3", "6"), run(split).cats.map { it.id })
        assertEquals(listOf("6"), run(split.copy(codes = setOf("UK"))).cats.map { it.id })
        assertEquals(setOf("EN"), Languages.withSplit(split.copy(codes = setOf("UK")), false).codes)
    }

    @Test fun `langues trouvees dans la playlist`() {
        val o = Languages.options(listOf(run(LangChoice())), false, { (it as Pair<*, *>).first as String }, { (it as Pair<*, *>).second as String })
        assertEquals(listOf("FR" to 3, "EN" to 2, "PL" to 2, "" to 1), o.map { it.code to it.count })
        assertEquals("Français (FR)", o[0].label)
        assertEquals(listOf("FR | Sport", "FR: Arte"), o[0].examples)
    }
}
