package com.example.app.dokumente

import com.example.data.DOCUMENT_DATE_SET
import com.example.data.DocumentSource
import com.example.data.ManagedDocument
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONObject

/** Was an einem Dokument noch fehlt, in der Reihenfolge, in der es erledigt wird. */
enum class DokumentSchritt { DATUM, BESTAETIGEN }

internal object DokumentOffen {
    /** Beim Hinzufügen trägt die App den Tag des Hinzufügens ein. Solange niemand geprüft hat, ist das kein Datum des Dokuments. */
    fun datumFehlt(dokument: ManagedDocument, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (Dokumentliste.istGeprueft(dokument) || Dokumentliste.istBelegoriginal(dokument)) return dokument.documentDate.isBlank()
        if (dokument.documentDate.isBlank()) return true
        if (dokument.source !in setOf(DocumentSource.DATEIIMPORT.name, DocumentSource.SCANNER.name)) return false
        if (DOCUMENT_DATE_SET in dokument.extractedFieldsJson &&
            runCatching { JSONObject(dokument.extractedFieldsJson).optString(DOCUMENT_DATE_SET) }.getOrNull() == dokument.documentDate) return false
        val angelegt = runCatching { Instant.parse(dokument.createdAt).atZone(zone).toLocalDate().toString() }.getOrNull()
        return dokument.documentDate == angelegt
    }

    /** Auch ein Dokument ohne Datum lässt sich bestätigen, etwa ein Grundriss; danach ist nichts mehr offen. */
    fun schritte(dokument: ManagedDocument): List<DokumentSchritt> = if (!Dokumentliste.istZuPruefen(dokument)) emptyList() else buildList {
        if (datumFehlt(dokument)) add(DokumentSchritt.DATUM)
        add(DokumentSchritt.BESTAETIGEN)
    }
}

/** Findet im erkannten Text Daten, die das Datum des Dokuments sein können. Der Nutzer wählt; die App trägt nichts selbst ein. */
internal object DokumentDatum {
    private val monate = listOf("januar", "februar", "märz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")
    private val ziffern = Regex("""(?<![\d.])(\d{1,2})\s?\.\s?(\d{1,2})\s?\.\s?(\d{4})(?!\d)""")
    private val ausgeschrieben = Regex("""(?<![\d.])(\d{1,2})\s?\.\s?(${monate.joinToString("|")})\s+(\d{4})(?!\d)""", RegexOption.IGNORE_CASE)
    private val geburt = Regex("""geb\.|geboren|geburt""", RegexOption.IGNORE_CASE)
    private val ausstellung = Regex("""datum|ausgestellt|unterzeichn|erstellt|\bstand\b|,\s*(?:den)?\s*$|\bvom\s*$""", RegexOption.IGNORE_CASE)
    /** Beginn, Ende und Fristen stehen in fast jedem Vertrag, sind aber nicht sein Datum. */
    private val anderes = Regex("""\bab\b|\bbis\b|beginn|ende|fällig|gültig|frist|zahlbar|kündig""", RegexOption.IGNORE_CASE)

    /** Alle gültigen Daten mit ihrer Stelle im Text. */
    fun funde(text: String): List<Pair<IntRange, LocalDate>> = (ziffern.findAll(text) + ausgeschrieben.findAll(text)).sortedBy { it.range.first }.mapNotNull { fund ->
        val (tag, monat, jahr) = fund.destructured
        val zahl = monat.toIntOrNull() ?: (monate.indexOf(monat.lowercase()) + 1)
        runCatching { LocalDate.of(jahr.toInt(), zahl, tag.toInt()) }.getOrNull()?.takeIf { it.year >= 1900 }?.let { fund.range to it }
    }.toList()

    /** „18.08.2026“ und „1. Oktober 2026“ als JJJJ-MM-TT; was kein einzelnes Datum ist, bleibt, wie es ist. */
    fun einheitlich(wert: String): String = funde(wert).singleOrNull()?.second?.toString() ?: wert

    fun vorschlaege(text: String, heute: LocalDate): List<LocalDate> {
        val funde = funde(text).mapNotNull { (stelle, datum) ->
            val davor = text.substring((stelle.first - 30).coerceAtLeast(0), stelle.first).substringAfterLast('\n')
            if (datum > heute || geburt.containsMatchIn(davor)) return@mapNotNull null
            datum to when { ausstellung.containsMatchIn(davor) -> 0; anderes.containsMatchIn(davor) -> 2; else -> 1 }
        }
        return funde.sortedBy { it.second }.map { it.first }.distinct().take(3)
    }
}
