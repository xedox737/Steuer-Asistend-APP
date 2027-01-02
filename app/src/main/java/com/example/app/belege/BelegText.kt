package com.example.app.belege

import java.util.Locale

/**
 * Ein Textstück der Texterkennung mit seiner Lage auf der Seite. [neigung] ist die Steigung der Schrift
 * (Höhe je Breite), [schrifthoehe] die Höhe quer dazu; bei schiefen Fotos ist der Rahmen selbst höher.
 */
data class BelegTextStueck(val text: String, val links: Int, val oben: Int, val rechts: Int, val unten: Int,
    val neigung: Float = 0f, val schrifthoehe: Int = unten - oben)

/**
 * Texterkennungen liefern Blöcke, keine Zeilen: „Gesamtbetrag“ und „245,00“ stehen dort oft weit auseinander.
 * Hier wird aus der Lage wieder die Zeile, die man auf dem Papier sieht.
 */
internal object BelegText {
    /** [spalten] trennt Stücke mit großem Abstand durch drei Leerzeichen, damit Tabellen und Briefköpfe erkennbar bleiben. */
    fun zeilen(stuecke: List<BelegTextStueck>, spalten: Boolean = false): List<String> {
        val zeilen = mutableListOf<MutableList<BelegTextStueck>>()
        val neigung = neigung(stuecke)
        fun mitte(a: BelegTextStueck) = (a.oben + a.unten) / 2.0 - neigung * (a.links + a.rechts) / 2.0
        fun abstand(a: BelegTextStueck, b: BelegTextStueck) = kotlin.math.abs(mitte(a) - mitte(b))
        stuecke.filter { it.text.isNotBlank() }.sortedBy(::mitte).forEach { stueck ->
            val passend = zeilen.takeLast(6).filter { zeile ->
                zeile.none { stueck.links < it.rechts && it.links < stueck.rechts } &&
                    abstand(naechstes(zeile, stueck), stueck) <= 0.5 * minOf(hoehe(naechstes(zeile, stueck)), hoehe(stueck))
            }.minByOrNull { abstand(naechstes(it, stueck), stueck) }
            if (passend != null) passend += stueck else zeilen += mutableListOf(stueck)
        }
        return zeilen.map { zeile ->
            val sortiert = zeile.sortedBy { it.links }
            sortiert.indices.joinToString("") { i ->
                val davor = sortiert.getOrNull(i - 1) ?: return@joinToString sortiert[i].text.trim()
                (if (spalten && sortiert[i].links - davor.rechts > 1.5 * hoehe(davor)) "   " else " ") + sortiert[i].text.trim()
            }
        }
    }

    /** Bei leicht schiefen Fotos zählt der Nachbar in der Zeile, nicht deren Anfang. */
    private fun naechstes(zeile: List<BelegTextStueck>, stueck: BelegTextStueck) =
        zeile.minBy { minOf(kotlin.math.abs(it.rechts - stueck.links), kotlin.math.abs(stueck.rechts - it.links)) }
    private fun hoehe(a: BelegTextStueck) = a.schrifthoehe.coerceAtLeast(1)

    /** Mittlere Neigung der Seite, lange Textstücke zählen mehr. Auf Kassenbons genügt schon 1 Grad, um eine Zeile zu verrutschen. */
    private fun neigung(stuecke: List<BelegTextStueck>): Double {
        val sortiert = stuecke.filter { it.text.isNotBlank() }.sortedBy { it.neigung }
        val haelfte = sortiert.sumOf { (it.rechts - it.links).coerceAtLeast(0).toLong() } / 2.0
        var breite = 0L
        return sortiert.firstOrNull { breite += (it.rechts - it.links).coerceAtLeast(0); breite >= haelfte }?.neigung?.toDouble() ?: 0.0
    }

    /** Kleinbuchstaben ohne Umlaute und Sonderzeichen, Wörter durch ein Leerzeichen getrennt. */
    fun norm(text: String): String = text.lowercase(Locale.GERMANY)
        .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        .replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Sucht ganze Wörter; beide Texte müssen durch [norm] gegangen sein. */
    fun enthaelt(norm: String, gesucht: String): Boolean = gesucht.isNotEmpty() && " $norm ".contains(" $gesucht ")

    private val rechtsformen = setOf("gmbh", "ag", "kg", "co", "ohg", "ug", "gbr", "ek", "e", "k", "se", "mbh", "haftungsbeschraenkt", "inh", "fa", "firma")
    /** Name ohne Rechtsform, damit „Muster GmbH“ und „Muster GmbH & Co. KG“ derselbe Aussteller sind. */
    fun nameOhneRechtsform(name: String): String = norm(name).split(' ').filter { it !in rechtsformen }.joinToString(" ")

    /** Anschriften vergleichbar machen: „Musterstraße 12 a“ und „Muster Str. 12a“ werden gleich. */
    fun anschrift(text: String): String = norm(text)
        .replace(Regex(" ?(strasse|str)\\b"), "str").replace(Regex("\\b(\\d{1,4}) ([a-h])\\b"), "$1$2")
}
