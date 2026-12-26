package com.canape.tv.data

import java.text.Normalizer

/** Langues choisies pour une playlist. Aucun code coché = pas de filtre. */
data class LangChoice(val codes: Set<String> = emptySet(), val showUntagged: Boolean = true, val splitEnglish: Boolean = false)

/** Une langue (ou un pays) trouvée dans la playlist, avec de quoi la reconnaître. */
data class LangOption(val code: String, val label: String, val count: Int, val examples: List<String>)

/** Le contenu d'une rubrique (TV, films ou séries) : tout, et ce que laisse passer le filtre par langue. */
class Shelf<T>(
    val allCats: List<Category>, val all: List<T>, val cats: List<Category>, val items: List<T>,
    private val categoryId: (T) -> String? = { null },
) {
    /** Contenus rangés par catégorie une fois pour toutes : ouvrir une catégorie ne relit plus tout le catalogue. */
    val byCategory: Map<String?, List<T>> by lazy { items.groupBy(categoryId) }

    companion object { fun <T> empty() = Shelf<T>(emptyList(), emptyList(), emptyList(), emptyList()) }
}

/**
 * Devine la langue d'un contenu d'après les marques des fournisseurs : « FR | Sport », « |PL| Filmy »,
 * « US: CNN », « [NL] », « VOD FR », drapeaux… Un code de deux lettres inconnu suivi d'une barre est gardé tel quel.
 */
object Languages {
    /** Contenu sans marque reconnaissable. */
    const val UNTAGGED = ""

    private class Lang(val code: String, val label: String, aliases: String = "", words: String = "") {
        val aliases = aliases.split(" ").filter { it.isNotEmpty() } + code
        val words = words.split(",").filter { it.isNotEmpty() }
    }

    /** Dans l'ordre d'affichage. Les pays à plusieurs langues restent à part. Pour renommer une langue : son deuxième champ. */
    private val table = listOf(
        Lang("FR", "Français", "FRA FRE VF VFF VFQ VOSTFR TRUEFRENCH", "france,francais,francaise,francaises,french"),
        Lang("EN", "Anglais", "ENG AU NZ IE", "anglais,anglaise,anglaises,english"),
        Lang("UK", "Royaume-Uni", "GB GBR", "united kingdom,royaume-uni,british"),
        Lang("US", "États-Unis", "USA", "united states,etats-unis"),
        Lang("PL", "Polonais", "POL", "pologne,polonais,polonaise,poland,polish,polska,polskie"),
        Lang("NL", "Néerlandais", "NED NLD", "pays-bas,neerlandais,netherlands,nederland,nederlands,dutch,holland"),
        Lang("BE", "Belgique", "BEL", "belgique,belgium,belgie"),
        Lang("MU", "MU"), // sens incertain (île Maurice ou musique) : le code est montré tel quel, avec des exemples
        Lang("CH", "Suisse", "SUI SWI", "suisse,switzerland,schweiz"),
        Lang("CA", "Canada", "CAN QC", "canada,quebec"),
        Lang("DE", "Allemand", "GER DEU AT", "allemagne,allemand,germany,german,deutschland,deutsch"),
        Lang("ES", "Espagnol", "ESP SPA LATAM LATINO MX", "espagne,espagnol,spain,spanish,espana,latino"),
        Lang("PT", "Portugais", "POR PRT", "portugal,portugais"),
        Lang("BR", "Brésil", "BRA", "bresil,brazil,brasil"),
        Lang("IT", "Italien", "ITA", "italie,italien,italy,italian,italia"),
        Lang("AR", "Arabe", "ARA ARAB MA DZ TN EG SA AE QA LB", "arabe,arabic,maroc,algerie,tunisie"),
        Lang("AF", "Afrique", "AFR SN CI CM", "afrique,africa"),
        Lang("TR", "Turc", "TUR", "turquie,turc,turkey,turkish"),
        Lang("RO", "Roumain", "ROU", "roumanie,romania"),
        Lang("RU", "Russe", "RUS", "russie,russe,russia,russian"),
        Lang("UA", "Ukrainien", "UKR", "ukraine"),
        Lang("GR", "Grec", "GRE", "grece,greece,greek"),
        Lang("AL", "Albanais", "ALB", "albanie,albania"),
        Lang("BG", "Bulgare", "BUL", "bulgarie,bulgaria"),
        Lang("HU", "Hongrois", "HUN", "hongrie,hungary"),
        Lang("CZ", "Tchèque", "CZE", "czech"),
        Lang("SK", "Slovaque", "SVK", "slovakia"),
        Lang("YU", "Ex-Yougoslavie", "EXYU HR RS BA SI MK", "ex-yu,croatia,serbia,bosnia"),
        Lang("SE", "Suédois", "SWE", "suede,sweden"),
        Lang("NO", "Norvégien", "NOR", "norvege,norway"),
        Lang("DK", "Danois", "DEN DNK", "danemark,denmark"),
        Lang("FI", "Finnois", "FIN", "finlande,finland"),
        Lang("IN", "Inde", "IND HINDI", "inde,india,indian"),
        Lang("PK", "Pakistan", "PAK", "pakistan"),
        Lang("IR", "Iran", "IRN", "iran,persian"),
        Lang("IL", "Hébreu", "ISR", "israel"),
        Lang("CN", "Chinois", "CHN", "chine,china,chinese"),
        Lang("JP", "Japonais", "JPN", "japon,japan"),
        Lang("KR", "Coréen", "KOR", "coree,korea,korean"),
    )
    private val byAlias = table.flatMap { l -> l.aliases.map { it to l.code } }.toMap()
    private val labels = table.associate { it.code to it.label }
    private val order = table.withIndex().associate { (i, l) -> l.code to i }
    private val words = table.filter { it.words.isNotEmpty() }
        .map { l -> l.code to Regex("\\b(" + l.words.joinToString("|") { Regex.escape(it) } + ")\\b") }
    private val english = setOf("EN", "UK", "US")

    /** Mots de qualité ou de rubrique qui peuvent accompagner un code sans être une langue. */
    private val neutral = ("HD SD FHD UHD QHD LQ HQ RAW HEVC H264 H265 4K 8K 3D 24 7 VIP VOD TV PPV LIVE FILM FILMS MOVIE MOVIES " +
        "SERIE SERIES SRS EX XX DJ PC OK").split(" ").toSet()

    /** Codes assez sûrs pour être reconnus sans séparateur, en majuscules : « FR SPORT », « FILMS FR ». */
    private val bare = setOf("FR", "VF", "VOSTFR", "EN", "UK", "US", "USA", "PL", "NL")
    /** « EN DIRECT » et « US OPEN » ne sont pas des langues. */
    private val notAfter = mapOf(
        "EN" to setOf("DIRECT", "CE", "COURS", "VF", "VO", "ATTENDANT", "FAMILLE", "SALLE", "SALLES", "FRANCAIS", "FRANÇAIS"),
        "US" to setOf("OPEN"),
    )

    private const val JOINERS = "/+&,-'’._"
    private const val BARS = "|¦│┃▎▌❘丨｜[]()"

    fun label(code: String): String = labels[code]?.let { if (it == code) it else "$it ($code)" } ?: code

    /** Langues d'une catégorie ; vide si rien ne l'indique. */
    fun ofCategory(name: String): Set<String> {
        val s = flags(Normalizer.normalize(name, Normalizer.Form.NFKC))
        val segments = segments(s)
        val tagged = segments.size > 1 || s.any { it in BARS }
        for (seg in segments) codes(seg, anyCase = tagged).let { if (it.isNotEmpty()) return it }
        // Code inconnu de deux lettres en tête, suivi d'une barre : le fournisseur a sa propre marque.
        if (tagged) unknownHead(s)?.let { return setOf(it) }
        val plain = Smart.normalize(s)
        words.filter { it.second.containsMatchIn(plain) }.map { it.first }.toSet().let { if (it.isNotEmpty()) return it }
        val t = tokens(s)
        val first = t.firstOrNull()?.takeIf { it in bare && t.getOrNull(1) !in notAfter[it].orEmpty() }
        val found = first ?: t.lastOrNull()?.takeIf { t.size > 1 && it in bare }
        return setOfNotNull(found?.let(byAlias::get))
    }

    /** Langues d'une chaîne, d'un film ou d'une série : seulement une marque nette, en tête ou entre crochets à la fin. */
    fun ofName(name: String): Set<String> {
        val s = flags(name)
        val end = headEnd(s)
        if (end != null) {
            codes(s.substring(end.first, end.last), anyCase = false).let { if (it.isNotEmpty()) return it }
            unknownHead(s)?.let { return setOf(it) }
        }
        val last = s.trimEnd().lastOrNull()
        if (last == ')' || last == ']') {
            val open = s.lastIndexOf(if (last == ')') '(' else '[')
            if (open > 0) return codes(s.substring(open + 1).trimEnd().dropLast(1), anyCase = false)
        }
        return emptySet()
    }

    /** Début et fin de ce qui précède le premier séparateur ; rien si le nom commence par autre chose de long. */
    private fun headEnd(s: String): IntRange? {
        val start = s.indexOfFirst { it.isLetterOrDigit() }
        if (start < 0) return null
        for (i in start until minOf(s.length, start + 14)) {
            val dash = s[i] == '-' && i > 0 && i + 1 < s.length && s[i - 1] == ' ' && s[i + 1] == ' '
            if (dash || isSeparator(s[i])) return start..i
        }
        return null
    }

    private fun unknownHead(s: String): String? {
        val h = headEnd(s) ?: return null
        val code = s.substring(h.first, h.last).trim()
        if (s[h.last] !in BARS || code.length != 2 || code in neutral) return null
        return code.takeIf { c -> c.all { it in 'A'..'Z' } }
    }

    private fun isSeparator(c: Char) = !c.isLetterOrDigit() && !c.isWhitespace() && c !in JOINERS
    private fun segments(s: String) = splitWhen(s, ::isSeparator).filter { it.isNotBlank() }
    private fun tokens(s: String) = splitWhen(s) { !it.isLetterOrDigit() }.filter { it.isNotEmpty() }

    private inline fun splitWhen(s: String, cut: (Char) -> Boolean): List<String> {
        val out = ArrayList<String>()
        var from = 0
        for (i in s.indices) if (cut(s[i])) { out += s.substring(from, i); from = i + 1 }
        out += s.substring(from)
        return out
    }

    /** Codes d'un morceau qui ne contient que des codes et des mots neutres (« FR », « 4K-FR », « FR/EN HD »). */
    private fun codes(part: String, anyCase: Boolean): Set<String> {
        val found = LinkedHashSet<String>()
        for (t in tokens(part)) {
            val u = if (anyCase) t.uppercase() else t
            val code = byAlias[u]
            if (code != null) found += code else if (u !in neutral) return emptySet()
        }
        return found
    }

    /** Remplace un drapeau (deux lettres régionales Unicode) par son code entre barres. */
    private fun flags(s: String): String {
        if (s.indexOf('\uD83C') < 0) return s
        val out = StringBuilder()
        var i = 0
        fun letter(at: Int): Char? =
            if (at + 1 < s.length && s[at] == '\uD83C' && s[at + 1] in '\uDDE6'..'\uDDFF') 'A' + (s[at + 1] - '\uDDE6') else null
        while (i < s.length) {
            val a = letter(i); val b = if (a != null) letter(i + 2) else null
            if (a != null && b != null) { out.append('|').append(a).append(b).append('|'); i += 4 } else { out.append(s[i]); i++ }
        }
        return out.toString()
    }

    private fun grouped(codes: Set<String>, split: Boolean): Set<String> =
        if (split || codes.none { it in english }) codes else codes.map { if (it in english) "EN" else it }.toSet()

    /** Passe de « Anglais » à « EN, UK, US » et inversement sans perdre le choix. */
    fun withSplit(c: LangChoice, split: Boolean): LangChoice = c.copy(
        splitEnglish = split,
        codes = if (split) { if ("EN" in c.codes) c.codes + english else c.codes } else grouped(c.codes, false),
    )

    /** Applique le choix : la langue de la catégorie l'emporte, sinon celle du nom. */
    fun <T> filter(cats: List<Category>, all: List<T>, choice: LangChoice, categoryId: (T) -> String?, name: (T) -> String): Shelf<T> {
        if (choice.codes.isEmpty()) return Shelf(cats, all, cats, all, categoryId)
        val byCat = cats.associate { it.id to grouped(ofCategory(it.name), choice.splitEnglish) }
        fun ok(l: Set<String>) = if (l.isEmpty()) choice.showUntagged else l.any { it in choice.codes }
        val items = all.filter { item ->
            val c = byCat[categoryId(item)].orEmpty()
            ok(c.ifEmpty { grouped(ofName(name(item)), choice.splitEnglish) })
        }
        val filled = all.mapTo(HashSet()) { categoryId(it) }
        val open = items.mapTo(HashSet()) { categoryId(it) }
        // Une catégorie sans marque reste visible tant qu'il y reste quelque chose à voir.
        return Shelf(cats, all, cats.filter { c ->
            val l = byCat[c.id].orEmpty()
            if (l.isEmpty() && c.id in filled) c.id in open else ok(l)
        }, items, categoryId)
    }

    /** Langues présentes dans ces rubriques, avec leur nombre de contenus et quelques catégories en exemple. */
    fun options(shelves: List<Shelf<*>>, split: Boolean, categoryId: (Any?) -> String?, name: (Any?) -> String): List<LangOption> {
        val counts = HashMap<String, Int>()
        val examples = HashMap<String, LinkedHashSet<String>>()
        fun note(code: String, text: String) { examples.getOrPut(code) { LinkedHashSet() }.let { if (it.size < 3) it += text.trim() } }
        for (shelf in shelves) {
            val byCat = shelf.allCats.associate { it.id to grouped(ofCategory(it.name), split) }
            for (c in shelf.allCats) byCat[c.id].orEmpty().ifEmpty { setOf(UNTAGGED) }.forEach { note(it, c.name) }
            for (item in shelf.all) {
                val c = byCat[categoryId(item)].orEmpty()
                val l = c.ifEmpty { grouped(ofName(name(item)), split) }
                if (l.isEmpty()) counts.merge(UNTAGGED, 1, Int::plus)
                for (code in l) { counts.merge(code, 1, Int::plus); if (c.isEmpty()) note(code, name(item)) }
            }
        }
        return counts.map { (code, n) -> LangOption(code, label(code), n, examples[code].orEmpty().toList()) }
            .sortedWith(compareBy({ it.code == UNTAGGED }, { order[it.code] ?: Int.MAX_VALUE }, { it.code }))
    }
}
