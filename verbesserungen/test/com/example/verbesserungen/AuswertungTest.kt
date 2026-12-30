package com.example.verbesserungen

import com.example.data.Receipt
import com.example.api.ExtractedReceipt
import com.example.ui.ScanUiState
import org.junit.Assert.*
import org.junit.Test

class AuswertungTest {
    private class Ablauf {
        val liste = mutableListOf(Ereignis(0, Art.START)); var zeit = 0L
        fun seite(name: String, sekunden: Int) { liste += Ereignis(zeit, Art.SEITE, name); zeit += sekunden * 1000L }
        fun merke(art: Art, wo: String = "", zahl: Int = 0) { liste += Ereignis(zeit, art, wo, zahl) }
        fun pause(sekunden: Int) { merke(Art.PAUSE); zeit += sekunden * 1000L; merke(Art.START) }
    }
    private fun ablauf(block: Ablauf.() -> Unit) = Ablauf().apply(block).apply { merke(Art.PAUSE) }.liste
    private fun ids(block: Ablauf.() -> Unit) = Auswertung.vorschlaege(ablauf(block)).map { it.id }

    @Test fun ordinaryUseSuggestsNothing() = assertEquals(emptyList<String>(), ids {
        repeat(10) { seite("dashboard", 5); seite("more", 3); seite("bank", 60); merke(Art.BELEG_NEU, zahl = it) }
        merke(Art.KORREKTUR, "kategorie", 1); merke(Art.KORREKTUR, "kategorie", 1); merke(Art.KORREKTUR, "kategorie", 2); merke(Art.FEHLER, "Bankimport")
    })

    @Test fun correctionsCountReceiptsNotChanges() {
        val v = Auswertung.vorschlaege(ablauf {
            repeat(4) { merke(Art.BELEG_NEU, zahl = it) }
            repeat(3) { merke(Art.KORREKTUR, "kategorie", it); merke(Art.KORREKTUR, "kategorie", it) }; merke(Art.WIEDER, zahl = 1)
        }).single()
        assertEquals("Kategorie früher abfragen", v.titel); assertEquals("Bei 3 Belegen nachträglich geändert", v.kurz)
        assertEquals(listOf("3 Belege", "4 Belege neu erfasst", "1-mal erneut geöffnet"), v.beobachtungen.map { it.was })
    }

    @Test fun badlyReadFieldNeedsAShareOfAllReadReceipts() {
        fun lauf(gelesen: Int) = ids { repeat(gelesen) { merke(Art.GELESEN, zahl = it) }; repeat(3) { merke(Art.NACHGEBESSERT, "betrag", it) } }
        assertEquals(listOf("GELESEN:betrag"), lauf(10)); assertEquals(emptyList<String>(), lauf(11))
    }

    @Test fun abandonedCaptureIgnoresSavedOnesAndTheCameraPause() {
        val v = Auswertung.vorschlaege(ablauf {
            repeat(3) { seite("add_receipt", 10); pause(20); seite("add_receipt", 10); seite("receipts_list", 5) }
            repeat(2) { seite("add_receipt", 20); seite("receipts_list", 1); merke(Art.BELEG_NEU, zahl = it); zeit += 5000 }
        }).single { it.id == "ABBRUCH:add_receipt" }
        assertEquals("3 von 5 ohne gespeicherten Beleg", v.kurz); assertEquals("Nach 20 Sekunden", v.beobachtungen[1].was)
    }

    @Test fun longCaptureIsMeasuredWithoutInterruptions() {
        fun lauf(sekunden: Int) = ids { repeat(3) { seite("add_receipt", 60); pause(300); seite("add_receipt", sekunden - 60); merke(Art.BELEG_NEU, zahl = it); seite("receipts_list", 5) } }
        assertEquals(listOf("DAUER:add_receipt"), lauf(120)); assertEquals(emptyList<String>(), lauf(119))
    }

    @Test fun longWayNamesTheUsualSteps() {
        val v = Auswertung.vorschlaege(ablauf { repeat(4) { seite("dashboard", 2); seite("properties", 2); seite("property_object", 2); seite("loans", 30) } }).single()
        assertEquals("Weg zu „Darlehen“ ist lang", v.titel); assertEquals("Start → Immobilien → Immobilie → Darlehen", v.beobachtungen.first().dazu)
        assertEquals(emptyList<String>(), ids { repeat(4) { seite("dashboard", 2); seite("more", 2); seite("bank", 30) } })
    }

    @Test fun goingBackAndForthIsFoundButNotThroughTheMenu() {
        fun lauf(seite: String) = ids { repeat(4) { seite(seite, 8); seite("bank", 8); seite(seite, 8); seite("bank", 8); seite("dashboard", 20) } }
        assertEquals(listOf("PENDELN:bank+documents"), lauf("documents")); assertEquals(emptyList<String>(), lauf("more"))
    }

    @Test fun failuresAndEmptySearchesNameThePage() {
        val v = Auswertung.vorschlaege(ablauf {
            seite("bank", 5); repeat(2) { merke(Art.FEHLER, "Bankimport") }; merke(Art.ABSTURZ, "IllegalStateException in BankFeature:12")
            repeat(3) { merke(Art.OHNE_TREFFER, "Kein Umsatz gefunden") }; repeat(2) { merke(Art.MELDUNG, "PdfExporter: Failed") }
        })
        assertEquals(listOf("App ist abgestürzt", "Bankimport ist fehlgeschlagen", "Suche findet oft nichts"), v.map { it.titel }); assertTrue(v.all { it.seite == "bank" })
    }

    @Test fun newSessionStartsAfterALongPauseOrACrash() {
        assertEquals(1, Auswertung.sitzungen(ablauf { seite("bank", 5); pause(500); seite("bank", 5) }).size)
        assertEquals(2, Auswertung.sitzungen(ablauf { seite("bank", 5); pause(700); seite("bank", 5) }).size)
        assertEquals(2, Auswertung.sitzungen(ablauf { seite("bank", 5); merke(Art.START); seite("bank", 5) }).size)
    }

    private fun beleg(id: Int, kategorie: String = "Reparatur", betrag: Double = 119.0) = Receipt(id = id, aussteller = "Muster GmbH", datum = "2026-10-01", uhrzeit = "", bruttobetrag = betrag,
        hauptkategorie = kategorie, unterkategorie = "", kontoNr = "", beschreibung = "geheim")

    @Test fun receiptsAreComparedWithoutKeepingTheirContent() {
        val log = mutableListOf<Triple<Art, String, Int>>(); var uhr = 0L
        val b = Belegbeobachter({ a, w, z -> log += Triple(a, w, z) }, { uhr })
        b.belege(listOf(beleg(1), beleg(2)), true); assertTrue(log.isEmpty())
        b.seite("add_receipt"); b.gelesen(ScanUiState.Success(ExtractedReceipt("Muster GmbH", "2026-10-01", bruttobetrag = 19.0, hauptkategorie = "Reparatur")))
        b.seite("receipts_list"); uhr = 2_000; b.belege(listOf(beleg(1), beleg(2), beleg(3)), true)
        assertEquals(listOf(Triple(Art.BELEG_NEU, "", 3), Triple(Art.GELESEN, "", 3), Triple(Art.NACHGEBESSERT, "betrag", 3)), log)
        log.clear(); b.belege(listOf(beleg(1), beleg(2), beleg(3, "Material")), true); assertEquals(listOf(Triple(Art.KORREKTUR, "kategorie", 3)), log)
        // Regel für viele Belege, Synchronisierung und später eingespielte Belege sind keine Korrekturen.
        log.clear(); b.belege(listOf(beleg(1, "A"), beleg(2, "A"), beleg(3, "A")), true); b.belege(listOf(beleg(1, "B"), beleg(2, "A"), beleg(3, "A")), false)
        uhr = 60_000; b.belege(listOf(beleg(1, "B"), beleg(2, "A"), beleg(3, "A"), beleg(4)), true); assertTrue(log.isEmpty())
        b.beleggeoeffnet(1); b.beleggeoeffnet(null); b.beleggeoeffnet(1); assertEquals(listOf(Triple(Art.WIEDER, "", 1)), log)
    }

    @Test fun crashPlaceLeavesOutTheMessage() {
        val stelle = VerbesserungenModul.absturzstelle(RuntimeException("Mieter Beispiel", IllegalStateException("1.234,00 €")))
        assertTrue(stelle, stelle.startsWith("IllegalStateException in AuswertungTest:"))
    }
}
