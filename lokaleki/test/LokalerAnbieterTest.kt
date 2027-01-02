package com.example.lokaleki.anschluss

import android.graphics.Bitmap
import com.example.api.AiAnalysisException
import com.example.app.belege.BelegTextStueck
import com.example.lokaleki.RechenFehler
import com.example.ui.ReceiptCategories
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Die Antworten stammen vom echten Modell (Gemma 4 E2B) zu erfundenen Belegen oder sind davon abgewandelt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LokalerAnbieterTest {
    private val auftraege = mutableListOf<Pair<String, String>>()
    private fun anbieter(vararg antworten: String) = antworten.iterator().let { naechste -> LokalerAnbieter({ anweisung, text -> auftraege += anweisung to text; naechste.next() },
        { error("Keine Bilder") }, { LocalDate.of(2026, 12, 29) }) }
    private fun beleg(text: String, antwort: String, regeln: String? = null) = runBlocking { anbieter(antwort).readReceipt(text, emptyList(), regeln) }
    private fun fehler(block: suspend () -> Unit) = runBlocking { try { block(); throw AssertionError("Fehler erwartet") } catch (e: AiAnalysisException) { e } }

    private val baumarkt = """
        Musterbau Baumarkt GmbH
        Industriestr. 12
        12345 Musterstadt
        Wandfarbe weiss 10L 2 x 34,95 69,90 A
        Malerrolle Set 12,99 A
        Abdeckfolie 4x5m 3,49 A
        SUMME EUR 86,38
        Gegeben EC-Karte 86,38
        MwSt A 19,00% Netto 72,59 MwSt 13,79 Brutto 86,38
        12.11.2026 14:32 Kasse 3 Bon 4711
    """.trimIndent()
    private val baumarktAntwort = """```json
        {"aussteller":"Musterbau Baumarkt GmbH","datum":"2026-11-12","bruttobetrag":86.38,"hauptkategorie":"Renovierungs- / Reparaturkosten & Investitionen","unterkategorie":"Streichen, Tapezieren","beschreibung":"Kauf von Wandfarbe, Malerrolle und Abdeckfolie.","positionen":[{"bezeichnung":"Wandfarbe weiss 10L","menge":2,"einzelpreis":34.95,"gesamtpreis":69.90},{"bezeichnung":"Malerrolle Set","menge":1,"einzelpreis":12.99,"gesamtpreis":12.99},{"bezeichnung":"Abdeckfolie 4x5m","menge":1,"einzelpreis":3.49,"gesamtpreis":3.49}]}
        ```"""

    @Test fun realAnswerBecomesACompleteProposal() {
        val ergebnis = beleg(baumarkt, baumarktAntwort)
        assertEquals("Musterbau Baumarkt GmbH", ergebnis.aussteller); assertEquals("2026-11-12", ergebnis.datum); assertEquals("14:32", ergebnis.uhrzeit)
        assertEquals(86.38, ergebnis.bruttobetrag, 0.0); assertEquals("Streichen, Tapezieren", ergebnis.unterkategorie); assertEquals("4830", ergebnis.kontoNr)
        assertEquals("Girocard/EC", ergebnis.zahlungsart); assertEquals(3, ergebnis.positionen.size); assertEquals(2.0, ergebnis.positionen[0].menge, 0.0)
        assertEquals("", ergebnis.mieter); assertEquals("", ergebnis.wohneinheit); assertFalse(ergebnis.isEigenleistungSanierung)
    }

    @Test fun inventedValuesAreReplacedByWhatTheTextSays() {
        val ergebnis = beleg(baumarkt, """{"aussteller":"Hornbach AG","datum":"2025-01-01","bruttobetrag":99.99,"unterkategorie":"Ausgedacht","hauptkategorie":"Sonstige Ausgaben",
            "beschreibung":"Farbe","positionen":[{"bezeichnung":"Pinsel","menge":1,"einzelpreis":5.55,"gesamtpreis":5.55},{"bezeichnung":"Farbe","menge":3,"einzelpreis":1.0,"gesamtpreis":69.90}]}""")
        assertNotEquals("Hornbach AG", ergebnis.aussteller); assertEquals("2026-11-12", ergebnis.datum); assertEquals(86.38, ergebnis.bruttobetrag, 0.0)
        assertEquals("", ergebnis.hauptkategorie); assertEquals("", ergebnis.unterkategorie); assertEquals("", ergebnis.kontoNr)
        assertEquals("Nur echte Preise, unpassende Menge wird 1", listOf(Triple("Farbe", 1.0, 69.9)), ergebnis.positionen.map { Triple(it.bezeichnung, it.menge, it.einzelpreis) })
    }

    @Test fun mainCategoryFollowsFromTheSubcategory() {
        val ergebnis = beleg(baumarkt, """{"bruttobetrag":86.38,"hauptkategorie":"Heizung & Therme","unterkategorie":"Wartung der Heizungsanlage / Thermen"}""")
        assertEquals("Betriebs- / Nebenkosten", ergebnis.hauptkategorie); assertEquals("Wartung der Heizungsanlage / Thermen", ergebnis.unterkategorie)
        // „Vermesser“ gibt es zweimal: Hier entscheidet die gemeldete Hauptkategorie.
        assertEquals("Sonstige Ausgaben", beleg(baumarkt, """{"hauptkategorie":"Sonstige Ausgaben","unterkategorie":"Vermesser"}""").hauptkategorie)
    }

    @Test fun refundStaysNegative() {
        val ergebnis = beleg("Musterbau Baumarkt GmbH\nRückgabe\nSUMME EUR -34,95\nAuszahlung bar 34,95\n12.11.2026", """{"bruttobetrag":34.95}""")
        assertEquals(-34.95, ergebnis.bruttobetrag, 0.0)
    }

    @Test fun answerThatWasCutOffKeepsTheHead() {
        val ergebnis = beleg(baumarkt, baumarktAntwort.substringBefore("Malerrolle Set\""))
        assertEquals(86.38, ergebnis.bruttobetrag, 0.0); assertEquals("Streichen, Tapezieren", ergebnis.unterkategorie); assertTrue(ergebnis.positionen.isEmpty())
        assertEquals("LOCAL_ANSWER", fehler { anbieter("Das weiß ich nicht.").readReceipt(baumarkt, emptyList(), null) }.errorCode)
    }

    @Test fun veryLongReceiptKeepsHeadAndTotal() {
        beleg("Musterbau Baumarkt GmbH\n" + (1..400).joinToString("\n") { "Schraube Nr $it 1,99" } + "\nSUMME EUR 796,00", """{"bruttobetrag":796.00}""").let { assertEquals(796.0, it.bruttobetrag, 0.0) }
        auftraege.single().second.let { assertTrue(it.length <= LokalerAnbieter.BELEG); assertTrue(it.startsWith("Musterbau")); assertTrue(it.endsWith("796,00")) }
    }

    @Test fun onlyRulesForThisVendorAreHandedOver() {
        beleg(baumarkt, baumarktAntwort, "- Händler \"Musterbau Baumarkt\": Hauptkategorie \"X\"\n- Händler \"Andere Firma GmbH\": Hauptkategorie \"Y\"")
        assertTrue(auftraege.single().first.contains("Musterbau Baumarkt\"")); assertFalse(auftraege.single().first.contains("Andere Firma"))
    }

    @Test fun pagesAreReadOnTheDeviceAndExtraTaskIsNotMistakenForReceiptText() = runBlocking {
        val seite = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val anbieter = LokalerAnbieter({ a, t -> auftraege += a to t; baumarktAntwort }, { bilder -> assertEquals(1, bilder.size); listOf(baumarkt.lines().mapIndexed { i, z -> BelegTextStueck(z, 0, i * 20, 300, i * 20 + 10) }) })
        assertEquals(86.38, anbieter.readReceipt("Bestimme insbesondere die Zahlungsart.", listOf(seite), null).bruttobetrag, 0.0)
        assertFalse(auftraege.single().second.contains("Bestimme"))
        assertEquals("NO_TEXT", fehler { LokalerAnbieter({ _, _ -> "" }, { emptyList() }).readReceipt("Auftrag", listOf(seite), null) }.errorCode)
    }

    private val vertrag = """
        Mietvertrag über Wohnraum
        zwischen Erika Beispiel, Beispielweg 2, 12345 Musterstadt (Vermieterin)
        und Max Mustermann, geb. 01.02.1990 (Mieter)
        §1 Im Haus Musterstraße 1, 12345 Musterstadt, wird die Wohnung im Obergeschoss links, Wohnfläche 68,5 m², vermietet.
        §2 Das Mietverhältnis beginnt am 1. Oktober 2026.
        §3 Die Grundmiete beträgt monatlich 620,00 EUR.
        §4 Kaution 1.860,00 EUR.
        Musterstadt, den 15.09.2026
    """.trimIndent()
    private val kontext = "Property obj-1: Haus Muster, Musterstraße 1\nUnit u-1: EG, Erdgeschoss\nUnit u-2: OG links, Obergeschoss links\n"

    @Test fun documentKeepsOnlyFieldsFoundInTheText() = runBlocking {
        val ergebnis = anbieter("""{"documentType":"MIETVERTRAG","suggestedPropertyId":"obj-9","suggestedUnitId":"u-2","documentDate":"2026-09-15","fields":[
            {"key":"wohnflaeche","value":"68,5 m²"},{"key":"kaltmiete","value":"620,00 EUR"},{"key":"kaution","value":"1.860,00 EUR"},{"key":"vertragsbeginn","value":"2026-10-01"},
            {"key":"mieter","value":"Max Mustermann"},{"key":"vertragsende","value":"2030-01-01"},{"key":"nutzungs_lasten","value":"Obergeschoss links"},{"key":"bank","value":"Musterbank"}]}""")
            .readDocument(vertrag, kontext)
        assertEquals("MIETVERTRAG", ergebnis.documentType); assertEquals("2026-09-15", ergebnis.documentDate)
        assertEquals("obj-1", ergebnis.suggestedPropertyId); assertEquals("u-2", ergebnis.suggestedUnitId)
        assertEquals(mapOf("wohnflaeche" to "68,5", "kaltmiete" to "620,00", "kaution" to "1.860,00", "vertragsbeginn" to "2026-10-01", "mieter" to "Max Mustermann"), ergebnis.fields.associate { it.key to it.value })
        assertTrue("Lokale Ergebnisse werden zum genauen Prüfen markiert", ergebnis.fields.all { it.confidence < 0.8 && it.label.isNotBlank() })
    }

    /** So antwortet das echte Modell gelegentlich. */
    @Test fun fieldNamesTakenFromTheContractAreTranslated() = runBlocking {
        val ergebnis = anbieter("""{"documentType":"MIETVERTRAG","fields":[{"key":"grundmiete","value":"620,00 EUR"},{"key":"betreibskosten_vorauszahlung","value":"180,00 EUR"},
            {"key":"vertragsbeginn","value":"1. Oktober 2026"},{"key":"vermieter","value":"Erika Beispiel"}]}""").readDocument(vertrag + "\nVorauszahlung auf Betriebskosten 180,00 EUR", kontext)
        assertEquals("Das Datum steht in der Form, die das Feld erwartet", mapOf("kaltmiete" to "620,00", "nebenkostenvorauszahlung" to "180,00", "vertragsbeginn" to "2026-10-01"), ergebnis.fields.associate { it.key to it.value })
    }

    @Test fun longDocumentIsReadInSections() = runBlocking {
        val lang = vertrag + "\n" + (1..200).joinToString("\n") { "§$it Weitere Bestimmung ohne Zahlenwert, die nur Platz braucht." } + "\nDie Kaltmiete für den Stellplatz beträgt 50,00 EUR. Bank: Musterbank"
        val teile = LokalerAnbieter.abschnitte(lang)
        assertTrue(teile.size >= 2); assertTrue(teile.all { it.length <= LokalerAnbieter.ABSCHNITT }); assertEquals(lang.lines().size, teile.sumOf { it.lines().size })
        val leer = """{"documentType":"SONSTIGES","suggestedUnitId":"u-7","fields":[]}"""
        val antworten = teile.indices.map { if (it == 0) """{"documentType":"MIETVERTRAG","fields":[{"key":"kaltmiete","value":"620,00"}]}""" else if (it == teile.lastIndex) """{"documentType":"KAUFVERTRAG","fields":[{"key":"kaltmiete","value":"50,00"},{"key":"bank","value":"Musterbank"}]}""" else leer }
        val ergebnis = anbieter(*antworten.toTypedArray()).readDocument(lang, kontext)
        assertEquals(teile.size, auftraege.size); assertEquals("MIETVERTRAG", ergebnis.documentType); assertEquals("", ergebnis.suggestedUnitId)
        assertEquals(mapOf("kaltmiete" to "620,00", "bank" to "Musterbank"), ergebnis.fields.associate { it.key to it.value })
    }

    @Test fun engineErrorsBecomeUnderstandableMessages() {
        mapOf(RechenFehler.Art.BEENDET to "LOCAL_KILLED", RechenFehler.Art.ZU_LANGE to "LOCAL_TIMEOUT", RechenFehler.Art.MODELL to "LOCAL_ENGINE").forEach { (art, code) ->
            val fehler = fehler { LokalerAnbieter({ _, _ -> throw RechenFehler(art) }, { emptyList() }).readReceipt("Text", emptyList(), null) }
            assertEquals(code, fehler.errorCode); assertTrue(fehler.userMessage.isNotBlank())
        }
    }

    /** Anweisung, Text und Antwort müssen zusammen in 4096 Token passen; deutscher Text braucht etwa ein Token je drei Zeichen. */
    @Test fun instructionsLeaveRoomForTextAndAnswer() {
        val belege = LokalerAnbieter.belegAnweisung(""); val dokumente = LokalerAnbieter.dokumentAnweisung(kontext)
        listOf(belege, dokumente).forEach { assertTrue("${it.length}", it.length < 4_000) }
        ReceiptCategories.subCategoriesMap.values.flatten().forEach { assertTrue(it, it in belege) }
        File("build/reports/lokale-ki").apply { mkdirs() }.let { File(it, "beleg.txt").writeText(belege); File(it, "dokument.txt").writeText(dokumente) }
    }
}
