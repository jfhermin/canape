package com.canape.tv.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.util.TimeZone

/**
 * Lecture en flux du guide XMLTV (xmltv.php), qui peut peser des centaines de Mo.
 * On ne garde que les chaînes demandées et la fenêtre de temps utile,
 * avec des descriptions raccourcies, pour tenir dans la mémoire d'une Fire TV.
 */
object XmltvParser {
    /**
     * « 20261216200000 +0100 » en secondes epoch. Lu à la main : un guide contient des centaines de milliers
     * de dates, et SimpleDateFormat prenait à lui seul une grande partie du chargement.
     */
    internal fun parseTime(raw: String?): Long? {
        val s = raw?.trim() ?: return null
        if (s.length < 14) return null
        fun number(from: Int, to: Int): Int {
            var n = 0
            for (i in from until to) { val d = s[i] - '0'; if (d !in 0..9) return -1; n = n * 10 + d }
            return n
        }
        val year = number(0, 4); val month = number(4, 6); val day = number(6, 8)
        val hour = number(8, 10); val minute = number(10, 12); val second = number(12, 14)
        if (year < 0 || month !in 1..12 || day !in 1..31 || hour < 0 || minute < 0 || second < 0) return null
        val local = daysFromEpoch(year, month, day) * 86_400L + hour * 3600 + minute * 60 + second
        val zone = s.substring(14).trim()
        if (zone.isEmpty()) return local - TimeZone.getDefault().let { it.getOffset(local * 1000 - it.rawOffset) } / 1000
        if (zone[0] != '+' && zone[0] != '-') return local // « Z », « UTC », « GMT »
        val digits = zone.filter { it.isDigit() }
        if (digits.length < 4) return local
        val offset = (digits.substring(0, 2).toInt() * 60 + digits.substring(2, 4).toInt()) * 60
        return if (zone[0] == '+') local - offset else local + offset
    }

    /** Jours depuis le 1er janvier 1970 (calendrier grégorien). */
    private fun daysFromEpoch(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = y / 400
        val yearOfEra = y - era * 400
        val dayOfYear = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        return era * 146_097 + yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear - 719_468
    }

    fun parse(
        input: InputStream,
        wantedChannels: Set<String>,
        fromSec: Long,
        toSec: Long,
        maxDescription: Int = 280,
    ): Map<String, List<EpgEntry>> {
        val out = HashMap<String, MutableList<EpgEntry>>()
        // Les clés sont comparées sans tenir compte de la casse : les serveurs ne sont pas cohérents.
        val wanted = wantedChannels.associateBy { it.lowercase() }
        scan(input, { wanted[it.lowercase()] }, fromSec, toSec, maxDescription) { ch, e -> out.getOrPut(ch) { ArrayList() }.add(e) }
        return out.mapValues { (_, list) -> tidy(list) }
    }

    /** Trie et retire les doublons, sans rien recopier quand la liste est déjà en ordre (le cas courant). */
    internal fun tidy(list: List<EpgEntry>): List<EpgEntry> {
        for (i in 1 until list.size) if (list[i].start <= list[i - 1].start) return list.sortedBy { it.start }.distinctBy { it.start }
        return list
    }

    /**
     * Parcourt le fichier et donne chaque émission utile à [onEntry], sans rien garder en mémoire.
     * [channelKey] renvoie la clé d'une chaîne voulue, ou null pour l'ignorer.
     * Renvoie faux si le fichier est coupé ou mal formé : ce qui précède a été lu.
     */
    internal fun scan(
        input: InputStream, channelKey: (String) -> String?, fromSec: Long, toSec: Long, maxDescription: Int,
        onEntry: (String, EpgEntry) -> Unit,
    ): Boolean {
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)

        var channel: String? = null
        var start = 0L
        var stop = 0L
        var title: String? = null
        var desc: String? = null
        var inProgramme = false
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "programme" -> {
                            val ch = parser.getAttributeValue(null, "channel")?.let(channelKey)
                            val s = if (ch == null) null else parseTime(parser.getAttributeValue(null, "start"))
                            val e = if (ch == null) null else parseTime(parser.getAttributeValue(null, "stop"))
                            if (ch != null && s != null && e != null && e > fromSec && s < toSec) {
                                inProgramme = true; channel = ch; start = s; stop = e; title = null; desc = null
                            } else {
                                skip(parser)
                            }
                        }
                        "title" -> if (inProgramme && title == null) title = parser.nextText().trim()
                        "desc" -> if (inProgramme && desc == null) desc = parser.nextText().trim().take(maxDescription)
                        "channel" -> skip(parser) // définitions des chaînes : inutiles ici
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "programme" && inProgramme) {
                        onEntry(channel!!, EpgEntry(title.orEmpty().ifEmpty { "Sans titre" }, desc.orEmpty(), start, stop))
                        inProgramme = false
                    }
                }
                event = parser.next()
            }
        } catch (_: XmlPullParserException) {
            return false // fichier coupé ou mal formé : on garde ce qui a été lu
        } catch (_: java.io.EOFException) {
            return false
        }
        return true
    }

    private fun skip(parser: XmlPullParser) {
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }
}
