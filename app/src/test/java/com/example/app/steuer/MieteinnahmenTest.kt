package com.example.app.steuer

import com.example.data.*
import org.junit.Assert.*
import org.junit.Test

class MieteinnahmenTest {
    private fun buchung(id: String, datum: String, betrag: Double) = BankTransaction(transactionId = id, accountId = "konto", bookingDate = datum,
        amount = betrag, purpose = "Miete", counterparty = "Mieter Test", reconciliationStatus = BankReconciliationStatus.MATCHED)
    private fun miete(id: String, buchung: String, monat: String, betrag: Double, art: String = BankSplitPaymentType.RENT, objekt: String = "haus-a",
        status: String = BankRentAssignmentStatus.CONFIRMED) = BankRentAssignment(assignmentId = id, transactionId = buchung, propertyId = objekt, unitId = "we-1",
        rentMonth = monat, tenantReference = "m", allocatedAmount = betrag, paymentType = art, status = status, createdAt = "", updatedAt = "")
    private fun beleg(id: Int, datum: String, betrag: Double, objekt: String = "haus-a") = Receipt(id = id, internalId = "b$id", aussteller = "Mieter Test", datum = datum,
        uhrzeit = "", bruttobetrag = betrag, hauptkategorie = "Miete, Nebenkosten & Kaution", unterkategorie = "Warmmiete", kontoNr = "", beschreibung = "",
        propertyId = objekt, unitId = "we-1", pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT")
    private fun link(buchung: String, beleg: Receipt, betrag: Double) = BankReceiptLink(linkId = "l-$buchung-${beleg.id}", transactionId = buchung,
        receiptId = beleg.id, receiptInternalId = beleg.internalId, allocatedAmount = betrag)
    private fun ermitteln(belege: List<Receipt>, bank: Bankmieten) = Mieteinnahmen.ermitteln("haus-a", belege, bank)

    @Test fun ohneBankdatenBleibtJederBelegWieBisher() {
        val beleg = beleg(1, "2026-03-01", 500.0)
        val einnahmen = ermitteln(listOf(beleg), Bankmieten.LEER)
        assertEquals(500.0, einnahmen.betrag(beleg), 0.0); assertTrue(einnahmen.zahlungen.isEmpty())
    }

    @Test fun nurBestaetigteMietenDieserImmobilieZaehlenOhneKaution() {
        val bank = Bankmieten(listOf(miete("a", "t1", "2026-03", 500.0), miete("k", "t2", "2026-03", 900.0, BankSplitPaymentType.DEPOSIT),
            miete("b", "t3", "2026-03", 700.0, objekt = "haus-b"), miete("r", "t4", "2026-03", 300.0, status = BankRentAssignmentStatus.REVIEW)),
            buchungen = listOf(buchung("t1", "2026-03-02", 500.0), buchung("t2", "2026-03-02", 900.0), buchung("t3", "2026-03-02", 700.0), buchung("t4", "2026-03-02", 300.0)))
        assertEquals(listOf("a"), ermitteln(emptyList(), bank).imSteuerjahr(2026).map { it.zuordnung.assignmentId })
    }

    @Test fun verknuepfterBelegZaehltNichtDoppeltAuchUnterFruehererKennung() {
        listOf("haus-a", StableDocumentIdentity.LEGACY_PROPERTY_ID).forEach { objekt ->
            val verknuepft = beleg(1, "2026-03-01", 500.0, objekt); val anderer = beleg(2, "2026-04-01", 480.0, objekt)
            val bank = Bankmieten(listOf(miete("a", "t1", "2026-03", 500.0)), listOf(link("t1", verknuepft, 500.0)), listOf(buchung("t1", "2026-03-02", 500.0)))
            val einnahmen = ermitteln(listOf(verknuepft, anderer), bank)
            assertEquals(0.0, einnahmen.betrag(verknuepft), 0.0); assertEquals(480.0, einnahmen.betrag(anderer), 0.0)
            assertEquals(500.0, einnahmen.zahlungen.sumOf { it.betrag }, 0.0)
            assertTrue(einnahmen.moeglicheDubletten(listOf(verknuepft, anderer)).isEmpty())
        }
    }

    @Test fun gleicherBelegOhneVerknuepfungWirdGemeldet() {
        val kopie = beleg(1, "2026-03-01", 500.0)
        val einnahmen = ermitteln(listOf(kopie), Bankmieten(listOf(miete("a", "t1", "2026-03", 500.0)), buchungen = listOf(buchung("t1", "2026-03-02", 500.0))))
        assertEquals(500.0, einnahmen.betrag(kopie), 0.0); assertEquals(listOf(kopie), einnahmen.moeglicheDubletten(listOf(kopie)))
    }

    @Test fun jahreswechselFolgtDemGeldeingangAusserBeiDerJanuarmiete() {
        assertEquals(2026, Mieteinnahmen.steuerjahr("2025-12-30", "2026-01", BankSplitPaymentType.RENT))
        assertEquals(2026, Mieteinnahmen.steuerjahr("2025-12-22", "2026-01", BankSplitPaymentType.UTILITIES_PREPAYMENT))
        assertEquals(2025, Mieteinnahmen.steuerjahr("2025-12-21", "2026-01", BankSplitPaymentType.RENT))
        assertEquals(2025, Mieteinnahmen.steuerjahr("2025-12-30", "2026-02", BankSplitPaymentType.RENT))
        assertEquals(2025, Mieteinnahmen.steuerjahr("2025-12-30", "2026-01", BankSplitPaymentType.UTILITIES_SETTLEMENT))
        // Die Dezembermiete war schon Anfang Dezember fällig: Es bleibt beim Jahr des Geldeingangs.
        assertEquals(2026, Mieteinnahmen.steuerjahr("2026-01-05", "2025-12", BankSplitPaymentType.RENT))
    }
}
