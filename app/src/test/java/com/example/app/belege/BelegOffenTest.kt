package com.example.app.belege

import com.example.app.belege.OffenerSchritt.*
import com.example.data.*
import com.example.util.DatevMappingService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BelegOffenTest {
    private val beleg = Receipt(id = 7, aussteller = "Baumarkt Muster", datum = "2026-11-18", uhrzeit = "", bruttobetrag = -61.57,
        hauptkategorie = "", unterkategorie = "", kontoNr = "", beschreibung = "Gutschrift 1", internalId = "b7", propertyId = "haus",
        pruefstatus = "UNGEPRUEFT", exportStatus = "KI_VORSCHLAG")
    private val fertig = beleg.copy(hauptkategorie = "Sonstige Ausgaben", unterkategorie = "Sperrmüllentsorgung", kontoNr = "4970",
        pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT")
    private fun zeilen(b: Receipt) = DatevMappingService.buildDatevBookingRows(b, DatevProfile())
    private fun stand(b: Receipt, ausschluss: List<BankLinkedReceiptDatevExclusion> = emptyList()) = BelegOffen.datevStand(b, zeilen(b), ausschluss)
    private fun schritte(b: Receipt, verbunden: Boolean = false, bank: Boolean = true) = BelegOffen.schritte(b, verbunden, bank, stand(b))

    @Test fun nenntNurWasFehlt() {
        assertEquals(listOf(KATEGORIE, BANKBUCHUNG, BESTAETIGEN, DATEV), schritte(beleg))
        assertEquals(listOf(BANKBUCHUNG, DATEV), schritte(fertig))
        assertEquals(listOf(DATEV), schritte(fertig, verbunden = true))
        assertEquals("Ohne Umsätze ist nichts zuzuordnen", listOf(DATEV), schritte(fertig, bank = false))
        assertTrue(schritte(BelegDatevFreigabe.freigeben(fertig, zeilen(fertig)).getOrThrow(), verbunden = true).isEmpty())
    }

    @Test fun barUndFahrtenbuchBrauchenKeineBankbuchung() {
        listOf("Bar", "bar ", "Barzahlung", "Bargeld").forEach { assertFalse(it, BelegOffen.brauchtBankbuchung(fertig.copy(zahlungsart = it))) }
        listOf("", "Unbekannt", "Girocard/EC", "Überweisung").forEach { assertTrue(it, BelegOffen.brauchtBankbuchung(fertig.copy(zahlungsart = it))) }
        assertFalse(BelegOffen.brauchtBankbuchung(fertig.copy(unterkategorie = "Fahrtkosten", beschreibung = "Fahrtenbuch: A -> B")))
        assertTrue(BelegOffen.brauchtBankbuchung(fertig.copy(unterkategorie = "Fahrtkosten", beschreibung = "Tankbeleg")))
    }

    @Test fun freigabeNurMitKategorie() {
        assertEquals(BelegDatevFreigabe.KATEGORIE_FEHLT, BelegDatevFreigabe.freigeben(beleg, zeilen(beleg)).exceptionOrNull()?.message)
        assertEquals("FREIGEGEBEN", BelegDatevFreigabe.freigeben(fertig, zeilen(fertig)).getOrThrow().freigabestatus)
        assertEquals("Dieselbe Freigabe wie bisher", DatevMappingService.confirmDatevPreview(fertig, zeilen(fertig)), BelegDatevFreigabe.freigeben(fertig, zeilen(fertig)).getOrThrow())
        val ohneBetrag = fertig.copy(bruttobetrag = 0.0)
        assertEquals(BelegDatevFreigabe.NICHT_MOEGLICH, BelegDatevFreigabe.freigeben(ohneBetrag, zeilen(ohneBetrag)).exceptionOrNull()?.message)
    }

    @Test fun positionenDuerfenIhreEigeneKategorieHaben() {
        fun mit(vararg kategorien: String) = beleg.copy(positionenJson = ReceiptItemConverter.toJson(
            kategorien.map { ReceiptItem("Teil", 1.0, 10.0, 10.0, hauptkategorie = it) }))
        assertFalse(BelegOffen.kategorieFehlt(mit("Sonstige Ausgaben", "Anschaffungskosten")))
        assertTrue(BelegOffen.kategorieFehlt(mit("Sonstige Ausgaben", "")))
    }

    @Test fun privatesUndUmbuchungenGehoerenNichtInDenExport() {
        val privat = BankLinkedReceiptDatevExclusion("tx", "BANK_PRIVATE_IGNORED", "privat")
        assertEquals(DatevStand.ENTFAELLT, stand(fertig, listOf(privat)))
        assertEquals("Eine erteilte Freigabe bleibt sichtbar", DatevStand.FREIGEGEBEN, stand(fertig.copy(freigabestatus = "FREIGEGEBEN"), listOf(privat)))
        assertEquals(DatevStand.ERNEUT, stand(fertig.copy(pruefstatus = "ZU_PRUEFEN")))
    }
}
