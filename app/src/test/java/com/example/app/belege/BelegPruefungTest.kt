package com.example.app.belege

import com.example.data.Receipt
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BelegPruefungTest {
    private val beleg = Receipt(id = 7, aussteller = "Musterbetrieb", datum = "2026-11-18", uhrzeit = "", bruttobetrag = 245.0,
        hauptkategorie = "Sonstige Ausgaben", unterkategorie = "Sonstiges", kontoNr = "4900", beschreibung = "", internalId = "b7",
        propertyId = "haus", unitId = "we1", pruefstatus = "UNGEPRUEFT", exportStatus = "KI_VORSCHLAG")
    private var gespeichert: Receipt? = null
    private fun bestaetige(vorhanden: Receipt?) = runBlocking {
        gespeichert = null
        BelegBestaetigen({ vorhanden }, { gespeichert = it })(7)
    }

    @Test fun bestaetigenAendertNurDenPruefstand() {
        assertTrue(BelegPruefung.istZuPruefen(beleg))
        assertEquals(BelegBestaetigen.Ergebnis.BESTAETIGT, bestaetige(beleg))
        assertEquals(beleg.copy(pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT"), gespeichert)
        assertFalse(BelegPruefung.istZuPruefen(gespeichert!!))
        assertEquals("Die DATEV-Freigabe bleibt offen", "OFFEN", gespeichert!!.freigabestatus)
    }

    @Test fun exportierterBelegBehaeltSeinenExportstand() {
        bestaetige(beleg.copy(pruefstatus = "ZU_PRUEFEN", exportStatus = "EXPORTIERT", exportlaufId = "lauf"))
        assertEquals("EXPORTIERT", gespeichert!!.exportStatus)
        assertEquals("lauf", gespeichert!!.exportlaufId)
    }

    @Test fun ohneBetragOderDatumWirdNichtsGespeichert() {
        listOf(beleg.copy(bruttobetrag = 0.0), beleg.copy(bruttobetrag = Double.NaN), beleg.copy(datum = "18.11."), beleg.copy(datum = ""))
            .forEach { assertEquals(BelegBestaetigen.Ergebnis.ANGABEN_FEHLEN, bestaetige(it)); assertNull(gespeichert) }
        assertEquals(BelegBestaetigen.Ergebnis.NICHT_GEFUNDEN, bestaetige(null))
        assertEquals(BelegBestaetigen.Ergebnis.SCHON_BESTAETIGT,
            bestaetige(beleg.copy(pruefstatus = "KORRIGIERT", exportStatus = "EXPORTBEREIT")))
        assertNull(gespeichert)
    }

    @Test fun hinweiseNennenJedeAngabeEinzeln() {
        val heute = LocalDate.of(2026, 11, 20)
        assertTrue(BelegPruefung.hinweise(beleg, true, heute).isEmpty())
        assertEquals(listOf(BelegHinweis(BelegAngabe.DATUM, "Datum bitte prüfen", false)),
            BelegPruefung.hinweise(beleg.copy(datum = "2026-11-21"), true, heute))
        assertEquals(BelegAngabe.entries.toSet(), BelegPruefung.hinweise(beleg.copy(aussteller = "", bruttobetrag = 0.0, datum = "",
            hauptkategorie = ""), false, heute).map { it.angabe }.toSet())
    }
}
