package com.example.app.bank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.app.Gefahrenstufe
import com.example.data.*
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BankbuchungenTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
    private val aktionen = Bankbuchungen(db, object : Belegbestand {
        override suspend fun beleg(id: Int) = db.receiptDao().getReceiptById(id)
        override suspend fun speichern(beleg: Receipt) { db.receiptDao().insertReceipt(beleg) }
        override fun unitId(beleg: Receipt) = beleg.unitId
    }) { Instant.parse("2026-03-05T08:00:00Z") }

    @Before fun start() = runBlocking {
        db.bankDao().insertTransactions(listOf(
            BankTransaction("raus", "giro", "2026-03-03", amount = -500.0, counterparty = "Dach GmbH", purpose = "Rechnung 7"),
            BankTransaction("rein", "tagesgeld", "2026-03-03", amount = 500.0, counterparty = "Eigenes Konto", purpose = "Übertrag"),
            BankTransaction("rate", "giro", "2026-03-30", amount = -900.0, counterparty = "Musterbank", purpose = "Darlehen Haus")))
        db.receiptDao().insertReceipt(Receipt(id = 7, aussteller = "Dach GmbH", datum = "2026-03-01", uhrzeit = "", bruttobetrag = 500.0,
            hauptkategorie = "Instandhaltung", unterkategorie = "Reparatur", kontoNr = "4800", beschreibung = "Rechnung 7", internalId = "beleg-7",
            propertyId = "haus", unitId = "we-1", zahlungsart = "Unbekannt"))
        db.loanDao().upsertLoan(Loan(id = 3, bezeichnung = "Hauskredit", bank = "Musterbank", restschuld = 100_000.0, sollzinsProzent = 3.0, monatlicheRate = 900.0, propertyId = "haus"))
        Unit
    }
    @After fun ende() = db.close()

    private fun tx(id: String) = runBlocking { db.bankDao().getTransaction(id)!! }
    private fun beleg() = runBlocking { db.receiptDao().getReceiptById(7)!! }
    private fun links() = runBlocking { db.bankDao().getAllLinks() }
    private fun abgelehnt(fehler: BankFehler, ergebnis: BankErgebnis) = assertEquals(fehler, (ergebnis as BankErgebnis.Abgelehnt).fehler)

    @Test fun loesenIstKritischAllesAndereAendertNur() {
        with(aktionen) {
            assertEquals(setOf(Gefahrenstufe.KRITISCH), setOf(umbuchungLoesen.stufe, belegLoesen.stufe, darlehenLoesen.stufe))
            assertEquals(setOf(Gefahrenstufe.AENDERN), setOf(einordnen.stufe, zuordnen.stufe, pruefstandSetzen.stufe, zurPruefungMarkieren.stufe, wiederOeffnen.stufe, mehrereAendern.stufe,
                zuruecksetzen.stufe, umbuchungVerbinden.stufe, belegZuordnen.stufe, belegbetragAendern.stufe, darlehenZuordnen.stufe))
        }
    }

    @Test fun belegZuordnenGiltNurEinmalUndLaesstSichLoesen() = runBlocking {
        aktionen.belegZuordnen.ausfuehren(BelegZuordnen.Eingabe("raus", 7))
        aktionen.belegZuordnen.ausfuehren(BelegZuordnen.Eingabe("raus", 7))
        val link = links().single()
        assertEquals(BankLinkPolicy.linkId("raus", 7, "beleg-7"), link.linkId); assertEquals(500.0, link.allocatedAmount, 0.001)
        with(tx("raus")) { assertEquals(listOf(BankReconciliationStatus.MATCHED, "haus", "we-1"), listOf(reconciliationStatus, propertyId, unitId)) }
        assertEquals("BANKABGLEICH", beleg().zahlungsartQuelle)
        assertTrue("Eine Bestätigung schaltet keine Regel ein", db.bankLearningRuleDao().getAllRules().none { it.enabled && it.state == BankRuleState.ACTIVE })
        aktionen.belegbetragAendern.ausfuehren(BelegbetragAendern.Eingabe(link.linkId, 200.0))
        assertEquals(200.0, links().single().allocatedAmount, 0.001); assertEquals(BankReconciliationStatus.PARTIAL, tx("raus").reconciliationStatus)
        with(aktionen.belegbetragAendern.ausfuehren(BelegbetragAendern.Eingabe(link.linkId, 501.0)) as BankErgebnis.Abgelehnt) {
            assertEquals(BankFehler.PASST_NICHT, fehler); assertTrue("Der Grund wird genannt", hinweis.isNotBlank())
        }
        assertEquals(200.0, links().single().allocatedAmount, 0.001)
        aktionen.belegLoesen.ausfuehren(link.linkId)
        assertTrue(links().isEmpty()); assertEquals(BankReconciliationStatus.OPEN, tx("raus").reconciliationStatus)
        assertEquals("Der Beleg selbst bleibt", listOf("beleg-7", "Unbekannt"), listOf(beleg().internalId, beleg().zahlungsart))
        abgelehnt(BankFehler.ZUORDNUNG_FEHLT, aktionen.belegLoesen.ausfuehren(link.linkId))
        abgelehnt(BankFehler.BELEG_FEHLT, aktionen.belegZuordnen.ausfuehren(BelegZuordnen.Eingabe("raus", 99)))
        abgelehnt(BankFehler.BUCHUNG_FEHLT, aktionen.belegZuordnen.ausfuehren(BelegZuordnen.Eingabe("weg", 7)))
    }

    @Test fun umbuchungVerbindetBeideSeitenUndHinterlaesstKeinenHalbenVerweis() = runBlocking {
        abgelehnt(BankFehler.PASST_NICHT, aktionen.umbuchungVerbinden.ausfuehren(UmbuchungVerbinden.Eingabe("raus", "rate")))
        val verbinden = UmbuchungVerbinden.Eingabe("raus", "rein")
        aktionen.umbuchungVerbinden.ausfuehren(verbinden)
        assertEquals("rein" to "raus", tx("raus").linkedTransferTransactionId to tx("rein").linkedTransferTransactionId)
        aktionen.umbuchungLoesen.ausfuehren("rein")
        listOf("raus", "rein").forEach { assertEquals(BankTransactionClassification.TRANSFER to "", tx(it).classification to tx(it).linkedTransferTransactionId) }
        aktionen.umbuchungVerbinden.ausfuehren(verbinden)
        val ergebnis = aktionen.einordnen.ausfuehren(BuchungEinordnen.Eingabe("raus", BankTransactionClassification.NORMAL)) as BankErgebnis.Geaendert
        assertEquals("Der alte Stand beider Buchungen steht zum Zurücknehmen bereit", setOf("raus", "rein"), ergebnis.vorher.map { it.transactionId }.toSet())
        assertEquals(BankTransactionClassification.NORMAL, tx("raus").classification)
        assertEquals("Kein Verweis auf eine Buchung, die keine Umbuchung mehr ist", "", tx("rein").linkedTransferTransactionId)
    }

    @Test fun darlehenDecktDieZahlungAuchNachDemLoesenEinesBelegs() = runBlocking {
        val zuordnung = (aktionen.darlehenZuordnen.ausfuehren(DarlehenZuordnen.Eingabe("rate", 3)) as BankErgebnis.DarlehenZugeordnet).also { assertNull(it.vorher) }.zuordnung
        assertEquals(listOf(3, "haus", 900.0, BankLoanPaymentType.REGULAERE_RATE), listOf(zuordnung.loanId, zuordnung.propertyId, zuordnung.allocatedAmount, zuordnung.paymentType))
        assertEquals("Zins und Tilgung ergeben zusammen die Rate", 900.0, zuordnung.proposedInterest!! + zuordnung.proposedPrincipal!!, 0.011)
        assertEquals("Das Darlehen selbst wird nicht verändert", 100_000.0, db.loanDao().getLoanById(3)!!.restschuld, 0.0)
        val erwartet = if (zuordnung.status == BankLoanAssignmentStatus.CONFIRMED) BankReconciliationStatus.MATCHED else BankReconciliationStatus.REVIEW
        db.bankDao().upsertLink(BankReceiptLink("alt", "rate", 7, "beleg-7", 100.0))
        aktionen.belegLoesen.ausfuehren("alt"); assertEquals(erwartet, tx("rate").reconciliationStatus)
        val sonder = aktionen.darlehenZuordnen.ausfuehren(DarlehenZuordnen.Eingabe("rate", 3, BankLoanPaymentType.SONDERTILGUNG)) as BankErgebnis.DarlehenZugeordnet
        assertEquals(zuordnung.assignmentId, sonder.vorher?.assignmentId); assertEquals(1, db.bankLoanAssignmentDao().getAll().size)
        aktionen.darlehenLoesen.ausfuehren("rate")
        assertTrue(db.bankLoanAssignmentDao().getAll().isEmpty()); assertEquals(BankReconciliationStatus.OPEN, tx("rate").reconciliationStatus)
        abgelehnt(BankFehler.ZUORDNUNG_FEHLT, aktionen.darlehenLoesen.ausfuehren("rate"))
        abgelehnt(BankFehler.DARLEHEN_FEHLT, aktionen.darlehenZuordnen.ausfuehren(DarlehenZuordnen.Eingabe("rate", 99)))
    }

    @Test fun mehrereAendernSchuetztZugeordneteUndLaesstSichZuruecknehmen() = runBlocking {
        aktionen.belegZuordnen.ausfuehren(BelegZuordnen.Eingabe("raus", 7))
        val vorher = db.bankDao().getAllTransactions().toSet()
        val ergebnis = aktionen.mehrereAendern.ausfuehren(MehrereAendern.Eingabe(setOf("raus", "rate"), BankBatchAction.PRIVATE)) as BankErgebnis.Geaendert
        assertEquals(listOf("rate") to 1, ergebnis.vorher.map { it.transactionId } to ergebnis.uebersprungen)
        assertEquals(BankTransactionClassification.NORMAL, tx("raus").classification); assertEquals(BankTransactionClassification.PRIVATE_IGNORED, tx("rate").classification)
        aktionen.zuruecksetzen.ausfuehren(ergebnis.vorher)
        assertEquals(vorher, db.bankDao().getAllTransactions().toSet())
    }

    @Test fun pruefmarkierungLaesstSichSetzenUndEntfernen() = runBlocking {
        assertEquals(BankErgebnis.Status(BankReconciliationStatus.REVIEW), aktionen.zurPruefungMarkieren.ausfuehren("rate"))
        assertEquals(BankErgebnis.Status(BankReconciliationStatus.OPEN), aktionen.wiederOeffnen.ausfuehren("rate"))
        aktionen.pruefstandSetzen.ausfuehren(PruefstandSetzen.Eingabe("rate", true)); assertEquals(BankReviewState.DONE, tx("rate").reviewState)
        aktionen.pruefstandSetzen.ausfuehren(PruefstandSetzen.Eingabe("rate", false)); assertEquals(BankReviewState.OPEN, tx("rate").reviewState)
        abgelehnt(BankFehler.BUCHUNG_FEHLT, aktionen.zurPruefungMarkieren.ausfuehren("weg"))
    }
}
