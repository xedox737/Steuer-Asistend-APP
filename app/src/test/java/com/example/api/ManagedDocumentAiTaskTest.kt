package com.example.api

import com.example.app.belege.BelegTextStueck
import com.example.app.belege.Textpruefung
import com.example.data.DocumentPageText
import com.example.data.ManagedDocument
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Was nach der Antwort einer KI übrig bleibt. Alle Dokumente sind erfunden. */
class ManagedDocumentAiTaskTest {
    private val heute = LocalDate.of(2027, 1, 2)
    private val rechnung = """
        [Seite 1]
        Musterbau Haustechnik GmbH · Werkweg 8 · 12345 Musterstadt   Rechnung
        Erika Beispiel   Rechnungsnummer: RE-2026-0815
        Beispielgasse 3   Rechnungsdatum: 24.08.2026
        Wartung der Gastherme
        Netto 575,00 €   MwSt. 19 % 109,25 €
        Gesamtbetrag   684,25 €
    """.trimIndent()
    private fun feld(key: String, wert: String, sicher: Double = .95) = ManagedDocumentAiField(key, key, wert, sicher)
    private fun pruefe(text: String, art: String, vararg felder: ManagedDocumentAiField) =
        ManagedDocumentAiTask.check(ManagedDocumentAiResult(art, .9, fields = felder.toList(), documentDate = "2026-08-24"), text, heute)

    @Test fun anschriftAufDerRechnungWirdNichtZurObjektadresse() {
        val ergebnis = pruefe(rechnung, "RECHNUNG", feld("objektadresse", "Werkweg 8, 12345 Musterstadt"), feld("leistung", "Wartung der Gastherme"))
        assertEquals(mapOf("aussteller" to "Musterbau Haustechnik GmbH", "rechnungsnummer" to "RE-2026-0815", "rechnungsbetrag" to "684,25", "leistung" to "Wartung der Gastherme"),
            ergebnis.fields.associate { it.key to it.value })
        assertEquals("2026-08-24", ergebnis.documentDate)
    }

    @Test fun titelSchlaegtVermutungUndErfundenesFaelltWeg() {
        val ergebnis = pruefe(rechnung, "SONSTIGES", feld("rechnungsbetrag", "575.00"), feld("faelligkeit", "2026-09-30"), feld("aussteller", "Andere Firma KG"))
        assertEquals("RECHNUNG", ergebnis.documentType)
        val werte = ergebnis.fields.associateBy { it.key }
        assertEquals("Der sicher gelesene Endbetrag gilt, nicht der Nettobetrag", "684,25", werte.getValue("rechnungsbetrag").value)
        assertFalse("Dieses Datum steht nicht im Text", "faelligkeit" in werte)
        assertTrue("Steht nicht so im Text: bleibt, aber als unsicher", werte.getValue("aussteller").let { it.value == "Andere Firma KG" && it.confidence <= .5 })
    }

    @Test fun andereSchreibweiseDerselbenZahlGilt() {
        val text = "Musterbank eG\nDarlehensvertrag\nDarlehensnehmer\nDarlehensbetrag 250.000,00 EUR\nBereitstellung 1.250,50 EUR"
        assertEquals("250000.00", pruefe(text, "DARLEHENSVERTRAG", feld("darlehensbetrag", "250000.00")).fields.single { it.key == "darlehensbetrag" }.value)
        val pruefung = Textpruefung(text + "\n120 000 EUR und 68,5 m²")
        listOf("1250.5", "1.250,50 EUR", "120000", "68.5").forEach { assertTrue(it, pruefung.zahl(it)) }
        listOf("1250", "68", "250", "").forEach { assertFalse(it, pruefung.zahl(it)) }
    }

    @Test fun datumWirdUmgeschriebenUndGewaehlteArtBleibt() {
        val text = "$rechnung\nLieferung am 18.08.2026"
        assertEquals("2026-08-18", pruefe(text, "RECHNUNG", feld("leistungsdatum", "18.08.2026")).fields.single { it.key == "leistungsdatum" }.value)
        val gewaehlt = ManagedDocumentAiTask.check(ManagedDocumentAiResult("RECHNUNG"), text, heute, com.example.data.ManagedDocumentType.SANIERUNGSUNTERLAGE)
        assertEquals("SANIERUNGSUNTERLAGE", gewaehlt.documentType)
    }

    @Test fun geratenerWohnungsvorschlagFaelltWeg() {
        val einheiten = listOf(ManagedDocumentAiTask.Unit("u-1", listOf("EG", "Erdgeschoss"), "Max Mustermann"), ManagedDocumentAiTask.Unit("u-2", listOf("OG", "Obergeschoss links"), ""))
        assertEquals("", ManagedDocumentAiTask.unit("u-1", rechnung, einheiten))
        assertEquals("u-2", ManagedDocumentAiTask.unit("u-2", "Wohnung im Obergeschoss links", einheiten))
        assertEquals("Der Name des Mieters zählt mehr", "u-1", ManagedDocumentAiTask.unit("u-2", "Mieter: Max Mustermann", einheiten))
        assertEquals("", ManagedDocumentAiTask.unit("fremd", "EG", einheiten))
    }

    @Test fun unbekanntesFeldBleibtAlsVorschlag() =
        assertEquals("zwei Katzen", pruefe("Mietvertrag\nVermieter\nerlaubt sind zwei Katzen", "MIETVERTRAG", feld("haustiere", "zwei Katzen")).fields.single { it.key == "haustiere" }.value)

    @Test fun seitenBehaltenZeilenUndSpalten() {
        fun stueck(text: String, links: Int, oben: Int) = BelegTextStueck(text, links, oben, links + text.length * 10, oben + 20)
        val text = DocumentPageText.join(listOf(listOf(stueck("Gesamtbetrag", 0, 100), stueck("Rechnung", 0, 0), stueck("684,25 €", 600, 102)), emptyList(), listOf(stueck("Ende", 0, 0))))
        assertEquals("[Seite 1]\nRechnung\nGesamtbetrag   684,25 €\n[Seite 3]\nEnde", text)
        val dokument = ManagedDocument("d", "p", mimeType = "application/pdf", ocrText = text)
        assertFalse(DocumentPageText.isOutdated(dokument)); assertFalse(DocumentPageText.isOutdated(dokument.copy(ocrText = "")))
        assertTrue(DocumentPageText.isOutdated(dokument.copy(ocrText = "[Seite 1] Rechnung Gesamtbetrag")))
        assertFalse("Textdateien haben schon Zeilen", DocumentPageText.isOutdated(dokument.copy(mimeType = "text/plain", ocrText = "Rechnung")))
    }
}
