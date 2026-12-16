package com.canape.tv.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Lecture en flux du guide XMLTV (xmltv.php), qui peut peser des centaines de Mo.
 * On ne garde que les chaînes demandées et la fenêtre de temps utile,
 * avec des descriptions raccourcies, pour tenir dans la mémoire d'une Fire TV.
 */
object XmltvParser {
    private val formats = listOf("yyyyMMddHHmmss Z", "yyyyMMddHHmmss")

    internal fun parseTime(raw: String?): Long? {
        val s = raw?.trim()?.takeIf { it.length >= 14 } ?: return null
        for (f in formats) {
            val p = SimpleDateFormat(f, Locale.US)
            runCatching { return p.parse(s)!!.time / 1000 }
        }
        return null
    }

    fun parse(
        input: InputStream,
        wantedChannels: Set<String>,
        fromSec: Long,
        toSec: Long,
        maxDescription: Int = 280,
    ): Map<String, List<EpgEntry>> {
        val out = HashMap<String, MutableList<EpgEntry>>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)
        // Les clés sont comparées sans tenir compte de la casse : les serveurs ne sont pas cohérents.
        val wanted = wantedChannels.associateBy { it.lowercase() }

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
                            val ch = parser.getAttributeValue(null, "channel")?.let { wanted[it.lowercase()] }
                            val s = parseTime(parser.getAttributeValue(null, "start"))
                            val e = parseTime(parser.getAttributeValue(null, "stop"))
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
                        out.getOrPut(channel!!) { ArrayList() }
                            .add(EpgEntry(title.orEmpty().ifEmpty { "Sans titre" }, desc.orEmpty(), start, stop))
                        inProgramme = false
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
            // Fichier coupé ou mal formé : on garde ce qui a été lu.
        }
        return out.mapValues { (_, list) -> list.sortedBy { it.start }.distinctBy { it.start } }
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
