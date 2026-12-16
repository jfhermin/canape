package com.canape.tv.data

import java.text.Normalizer

/** Petites règles « intelligentes », sans dépendance Android (testées sur JVM). */
object Smart {
    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    private val sportWords = Regex(
        "\\b(foot(ball)?|ligue ?1|ligue des champions|champions league|premier league|liga|serie a|bundesliga|" +
            "coupe (de france|du monde|d'europe)|euro 20\\d\\d|rugby|top ?14|six nations|tennis|roland[- ]garros|" +
            "wimbledon|formule ?1|f1|grand prix|motogp|nba|nfl|basket|handball|volley|ufc|mma|boxe|cyclisme|" +
            "tour de france|biathlon|ski alpin|golf|jeux olympiques|match|derby)\\b",
    )
    private val versus = Regex("\\S\\s+(vs\\.?|v|contre|-)\\s+\\S")

    /** Émission sportive : mots-clés du titre, ou « Équipe A - Équipe B » sur une chaîne de sport. */
    fun isSport(title: String, channelName: String = "", description: String = ""): Boolean {
        val t = normalize(title)
        if (sportWords.containsMatchIn(t)) return true
        val sportyChannel = Regex("sport|foot|bein|eurosport|rmc sport|canal\\+ ?sport|dazn|equipe").containsMatchIn(normalize(channelName))
        if (sportyChannel && versus.containsMatchIn(t)) return true
        return sportyChannel && sportWords.containsMatchIn(normalize(description.take(160)))
    }

    private val adultWords = Regex("(xxx|adult|adulte|\\+ ?18|18 ?\\+|porn|hot ?club|erotic|erotique|sexy)")

    fun isAdultCategory(name: String): Boolean = adultWords.containsMatchIn(normalize(name))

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
