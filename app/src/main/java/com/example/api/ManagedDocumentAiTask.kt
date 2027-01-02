package com.example.api

import com.example.app.belege.BelegText
import com.example.app.belege.Textpruefung
import com.example.app.dokumente.DokumentDatum
import com.example.app.dokumente.DokumentFelder
import com.example.app.dokumente.DokumentLesen
import com.example.app.dokumente.Feldart
import com.example.data.ManagedDocumentType
import java.time.LocalDate

/** Was jede KI über Dokumente gesagt bekommt, und wie ihre Antwort am Text geprüft wird. */
internal object ManagedDocumentAiTask {
    /** Feldliste für den Auftrag. Erkennen die Regeln die Art, stehen nur die passenden Felder darin. */
    fun fields(ocrText: String): String = """
        |Erlaubte key, jeweils nur wenn der Wert im Dokument steht:
        |${DokumentFelder.fuerKi(DokumentLesen.lesen(ocrText, LocalDate.now()).art)}
        |Nenne alle diese Werte, die du findest. Schreibe sie so ab, wie sie dastehen; Zahlen ohne Währung und Einheit, Daten als JJJJ-MM-TT.
        |documentDate ist das Datum, an dem das Dokument geschrieben oder unterschrieben wurde.
        |Drei Leerzeichen im Text trennen Spalten, „[Seite 2]“ beginnt eine neue Seite.
    """.trimMargin()

    /** Unter 80 % verlangt die Prüfseite einen genaueren Blick. */
    private const val UNSICHER = 0.5
    private const val SICHER = 0.9

    /**
     * Gleicht die Antwort einer KI mit dem Text ab. Zahlen und Daten, die nicht im Text stehen, fallen weg, andere Werte
     * werden als unsicher markiert. Was die Regeln sicher gelesen haben, ergänzt die Antwort und geht bei Zahlen und Daten vor.
     * [chosen] ist die Art, die schon am Dokument steht.
     */
    fun check(result: ManagedDocumentAiResult, ocrText: String, today: LocalDate, chosen: ManagedDocumentType = ManagedDocumentType.SONSTIGES): ManagedDocumentAiResult {
        if (ocrText.isBlank()) return result
        val proposed = ManagedDocumentType.entries.firstOrNull { it.name == result.documentType && it != ManagedDocumentType.SONSTIGES }
        val known = DokumentLesen.lesen(ocrText, today).art
        // Was gewählt ist oder schon im Titel steht, schlägt die Vermutung der KI.
        val type = chosen.takeIf { it != ManagedDocumentType.SONSTIGES } ?: known ?: proposed ?: ManagedDocumentType.SONSTIGES
        val read = DokumentLesen.lesen(ocrText, today, type)
        val rules = read.angaben.associateBy { it.key }
        val inText = Textpruefung(ocrText)
        val fields = result.fields.filter { DokumentFelder.passt(it.key, type) }.distinctBy { it.key }.mapNotNull { reported ->
            val definition = DokumentFelder.feld(reported.key)
            val field = if (definition?.art == Feldart.DATUM) reported.copy(value = DokumentDatum.einheitlich(reported.value)) else reported
            val rule = rules[field.key]
            val found = when (definition?.art) {
                Feldart.DATUM -> inText.datum(field.value)
                Feldart.ZAHL, Feldart.JAHR -> inText.zahl(field.value)
                else -> inText.wert(field.value)
            }
            val exact = definition != null && definition.art != Feldart.TEXT
            when {
                exact && rule?.sicher == true && !sameValue(rule.wert, field.value) -> field.copy(label = definition!!.name, value = rule.wert, confidence = SICHER)
                exact && !found -> null
                !found -> field.copy(label = definition?.name ?: field.label, confidence = minOf(field.confidence, UNSICHER))
                else -> field.copy(label = definition?.name ?: field.label, confidence = if (rule != null && sameValue(rule.wert, field.value)) maxOf(field.confidence, SICHER) else field.confidence)
            }
        }
        val missing = read.angaben.filter { rule -> fields.none { it.key == rule.key } }
            .map { ManagedDocumentAiField(it.key, it.name, it.wert, if (it.sicher) SICHER else UNSICHER) }
        val order = DokumentFelder.alle.mapIndexed { index, field -> field.key to index }.toMap()
        return result.copy(documentType = type.name, fields = (fields + missing).sortedBy { order[it.key] ?: Int.MAX_VALUE },
            documentDate = read.datum?.toString() ?: DokumentDatum.einheitlich(result.documentDate).takeIf(inText::datum).orEmpty())
    }

    /** Eine Wohneinheit, auf die das Dokument hinweist. Kleine Modelle nennen sonst einfach die erste. */
    class Unit(val id: String, val names: List<String>, val tenant: String)

    /** Der Name des Mieters entscheidet; sonst gilt der Vorschlag der KI nur, wenn die Einheit im Text vorkommt. */
    fun unit(suggested: String, ocrText: String, units: List<Unit>): String {
        val inText = Textpruefung(ocrText); val text = BelegText.norm(ocrText)
        units.filter { unit -> BelegText.norm(unit.tenant).let { ' ' in it && BelegText.enthaelt(text, it) } }.singleOrNull()?.let { return it.id }
        return suggested.takeIf { id -> units.any { unit -> unit.id == id && unit.names.any { it.isNotBlank() && inText.name(it) } } }.orEmpty()
    }

    private fun sameValue(a: String, b: String): Boolean = BelegText.norm(a) == BelegText.norm(b) ||
        Textpruefung.zahlwert(a)?.let { number -> Textpruefung.zahlwert(b)?.compareTo(number) == 0 } == true
}
