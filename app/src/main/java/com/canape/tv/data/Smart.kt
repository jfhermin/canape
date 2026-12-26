package com.canape.tv.data

import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/** Petites règles « intelligentes », sans dépendance Android (testées sur JVM). */
object Smart {
    /** Minuscules sans accents. Appelée sur tout le catalogue à chaque recherche : le cas sans accent sort tout de suite. */
    fun normalize(s: String): String {
        val lower = s.lowercase()
        if (lower.all { it.code < 128 }) return lower
        val split = Normalizer.normalize(lower, Normalizer.Form.NFD)
        val out = StringBuilder(split.length)
        for (c in split) if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) out.append(c)
        return out.toString()
    }

    private val sportWords = Regex(
        "\\b(foot(ball)?|ligue ?1|ligue des champions|champions league|premier league|liga|serie a|bundesliga|" +
            "coupe (de france|du monde|d'europe)|euro 20\\d\\d|rugby|top ?14|six nations|tennis|roland[- ]garros|" +
            "wimbledon|formule ?1|f1|grand prix|motogp|nba|nfl|basket|handball|volley|ufc|mma|boxe|cyclisme|" +
            "tour de france|biathlon|ski alpin|golf|jeux olympiques|match|derby)\\b",
    )
    private val versus = Regex("\\S\\s+(vs\\.?|v|contre|-)\\s+\\S")

    private val sportChannel = Regex("sport|foot|bein|eurosport|rmc sport|canal\\+ ?sport|dazn|equipe")

    fun isSportChannel(name: String): Boolean = sportChannel.containsMatchIn(normalize(name))

    /** Émission sportive : mots-clés du titre, ou « Équipe A - Équipe B » sur une chaîne de sport. */
    fun isSport(title: String, channelName: String = "", description: String = ""): Boolean =
        isSport(title, isSportChannel(channelName), description)

    /** Variante pour parcourir tout un guide : la chaîne n'est examinée qu'une fois. */
    fun isSport(title: String, sportyChannel: Boolean, description: String): Boolean {
        val t = normalize(title)
        if (sportWords.containsMatchIn(t)) return true
        if (!sportyChannel) return false
        return versus.containsMatchIn(t) || sportWords.containsMatchIn(normalize(description.take(160)))
    }

    private val adultWords = Regex("(xxx|adult|adulte|\\+ ?18|18 ?\\+|porn|hot ?club|erotic|erotique|sexy)")

    private val adultNames = ConcurrentHashMap<String, Boolean>()

    /** Réponse gardée en mémoire : la question revient à chaque ligne affichée. */
    fun isAdultCategory(name: String): Boolean =
        adultNames[name] ?: adultWords.containsMatchIn(normalize(name)).also { adultNames[name] = it }

    /** Clé de statistique : chaîne + heure de la journée. */
    fun statKey(channelId: Int, hour: Int) = "$channelId@$hour"

    /**
     * Chaînes les plus regardées autour de cette heure (± 1 h), les plus fréquentes en premier.
     */
    fun forYou(stats: Map<String, Int>, hour: Int, limit: Int = 10): List<Int> {
        val scores = HashMap<Int, Double>()
        for ((key, count) in stats) {
            val id = key.substringBefore('@').toIntOrNull() ?: continue
            val h = key.substringAfter('@').toIntOrNull() ?: continue
            val dist = minOf((h - hour + 24) % 24, (hour - h + 24) % 24)
            val weight = when (dist) { 0 -> 1.0; 1 -> 0.5; 2 -> 0.2; else -> 0.03 }
            scores[id] = (scores[id] ?: 0.0) + count * weight
        }
        return scores.entries.filter { it.value >= 1.0 }.sortedByDescending { it.value }.take(limit).map { it.key }
    }
}
