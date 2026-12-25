package com.example.app.mieteingang

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.app.Gefahrenstufe
import com.example.data.*
import java.time.Instant
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MieteingaengeTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
    private val monat = YearMonth.of(2026, 3)
    private var soll = 800.0
    private val aktionen = Mieteingaenge(db, object : Mietdaten {
        override suspend fun objektVorhanden(propertyId: String) = propertyId == "haus"
        override suspend fun ziel(propertyId: String, unitId: String, monat: YearMonth) =
            Mietziel("OG", soll, listOf(Mietverhaeltnis("tenant-5", "A. Muster"))).takeIf { unitId == "we-1" }
        override suspend fun status(monat: YearMonth, propertyId: String?): List<Mietstatus> {
            val ist = db.bankRentAssignmentDao().confirmedRentAmount("haus", "we-1", monat.toString())
            return listOf(Mietstatus("haus", "we-1", "Haus", "OG", monat, soll, ist, listOf("A. Muster")))
        }
        override fun zahlungsart(buchung: BankTransaction) = "MIETE"
    }) { Instant.parse("2026-03-05T08:00:00Z") }
    private val ziel = Mietzuordnung("haus", "we-1", "2026-03", "tenant-5", "MIETE", "OG", "A. Muster")

    @After fun ende() = db.close()

    private fun buchung(id: String = "b1", betrag: Double = 800.0, status: String = BankReconciliationStatus.OPEN) = runBlocking {
        db.bankDao().upsertTransaction(BankTransaction(transactionId = id, accountId = "konto", bookingDate = "2026-03-03", amount = betrag,
            counterparty = "A. Muster", purpose = "Miete März", reconciliationStatus = status))
    }
    private fun bestaetigen(id: String = "b1", nurOffen: Boolean = false, betrag: Double? = null) = runBlocking {
        aktionen.vorschlagBestaetigen.ausfuehren(MietvorschlagBestaetigen.Eingabe(id, ziel, soll, nurOffen, betrag)) }
    private fun manuell(id: String = "b1", haus: String = "haus", unit: String = "we-1", monat: String = "2026-03", mieter: String = "tenant-5", betrag: Double = 800.0) =
        runBlocking { aktionen.manuellZuordnen.ausfuehren(MieteManuellZuordnen.Eingabe(id, haus, unit, monat, mieter, betrag)) }
    private fun zugeordnet(ergebnis: MieteingangErgebnis) = ergebnis as MieteingangErgebnis.Zugeordnet
    private fun abgelehnt(fehler: MieteingangFehler, ergebnis: MieteingangErgebnis) = assertEquals(MieteingangErgebnis.Abgelehnt(fehler), ergebnis)
    private fun alle() = runBlocking { db.bankRentAssignmentDao().getAll() }
    private fun tx(id: String = "b1") = runBlocking { db.bankDao().getTransaction(id)!! }

    @Test fun jedeAktionNenntIhreGefahrenstufe() {
        assertEquals(listOf(Gefahrenstufe.LESEN, Gefahrenstufe.AENDERN, Gefahrenstufe.AENDERN, Gefahrenstufe.KRITISCH),
            listOf(aktionen.statusAbfragen.stufe, aktionen.vorschlagBestaetigen.stufe, aktionen.manuellZuordnen.stufe, aktionen.zuordnungLoesen.stufe))
    }

    @Test fun vorschlagWirdMitStabilenIdsGespeichertUndNurEinmal() {
        buchung()
        val erste = zugeordnet(bestaetigen()); assertNull(erste.vorher)
        with(erste.zuordnung) {
            assertEquals(BankRentAssignmentIdentity.id("b1", "haus", "we-1", "2026-03", "MIETE"), assignmentId)
            assertEquals(listOf("tenant-5", 800.0, "CONFIRMED", "USER_CONFIRMED", "2026-03-05T08:00:00Z"), listOf(tenantReference, allocatedAmount, status, source, createdAt))
        }
        assertEquals(Triple("haus", "we-1", BankReconciliationStatus.MATCHED), Triple(tx().propertyId, tx().unitId, tx().reconciliationStatus))
        val zweite = zugeordnet(bestaetigen(betrag = 500.0))
        assertEquals("Die ersetzte Fassung steht für Protokoll und Rückgängig bereit", erste.zuordnung, zweite.vorher)
        assertEquals(listOf(500.0), alle().map { it.allocatedAmount }); assertEquals(BankReconciliationStatus.PARTIAL, tx().reconciliationStatus)
        assertTrue("Eine Bestätigung schaltet keine Regel ein", runBlocking { db.bankLearningRuleDao().getAllRules() }.none { it.enabled && it.state == BankRuleState.ACTIVE })
    }

    @Test fun teilbetragFuelltNurDieOffeneMiete() {
        buchung("b1", 300.0); buchung("b2", 900.0)
        bestaetigen("b1"); assertEquals(500.0, zugeordnet(bestaetigen("b2", nurOffen = true)).zuordnung.allocatedAmount, 0.001)
        buchung("b3", 100.0); abgelehnt(MieteingangFehler.BETRAG_UNGUELTIG, bestaetigen("b3", nurOffen = true))
        assertEquals(2, alle().size)
    }

    @Test fun ungueltigeEingabenAendernNichts() {
        buchung(); val vorher = tx()
        abgelehnt(MieteingangFehler.BUCHUNG_FEHLT, bestaetigen("fehlt")); abgelehnt(MieteingangFehler.BUCHUNG_FEHLT, manuell("fehlt"))
        listOf(0.0, -5.0, 800.02, Double.NaN).forEach {
            abgelehnt(MieteingangFehler.BETRAG_UNGUELTIG, bestaetigen(betrag = it)); abgelehnt(MieteingangFehler.BETRAG_UNGUELTIG, manuell(betrag = it)) }
        abgelehnt(MieteingangFehler.OBJEKT_FEHLT, manuell(haus = "anderes")); abgelehnt(MieteingangFehler.MONAT_UNGUELTIG, manuell(monat = "März"))
        abgelehnt(MieteingangFehler.EINHEIT_FEHLT, manuell(unit = "we-9")); abgelehnt(MieteingangFehler.MIETVERHAELTNIS_FEHLT, manuell(mieter = "tenant-9"))
        soll = 0.0; abgelehnt(MieteingangFehler.KEIN_SOLL, manuell())
        abgelehnt(MieteingangFehler.ZUORDNUNG_FEHLT, runBlocking { aktionen.zuordnungLoesen.ausfuehren("fehlt") })
        assertTrue(alle().isEmpty()); assertEquals(vorher, tx())
    }

    @Test fun manuelleZuordnungMerktSichIhreHerkunft() {
        buchung(); val zuordnung = zugeordnet(manuell(betrag = 750.0)).zuordnung
        assertEquals(listOf("MANUAL", 750.0, "MIETE"), listOf(zuordnung.source, zuordnung.allocatedAmount, zuordnung.paymentType)); assertEquals(listOf(zuordnung), alle())
    }

    @Test fun loesenLiefertDenAltenStandUndRechnetDenBuchungsstatusNeu() {
        buchung(status = BankReconciliationStatus.MATCHED); buchung("b2", status = BankReconciliationStatus.NO_RECEIPT_REQUIRED)
        val erste = zugeordnet(bestaetigen(betrag = 300.0)).zuordnung
        val andere = zugeordnet(runBlocking { aktionen.vorschlagBestaetigen.ausfuehren(MietvorschlagBestaetigen.Eingabe("b1", ziel.copy(rentMonth = "2026-04"), soll, betrag = 500.0)) }).zuordnung
        fun loesen(id: String) = runBlocking { aktionen.zuordnungLoesen.ausfuehren(id) }
        assertEquals(MieteingangErgebnis.Geloest(erste), loesen(erste.assignmentId)); assertEquals(BankReconciliationStatus.PARTIAL, tx().reconciliationStatus)
        loesen(andere.assignmentId); assertEquals(BankReconciliationStatus.OPEN, tx().reconciliationStatus)
        loesen(zugeordnet(bestaetigen("b2")).zuordnung.assignmentId); assertEquals(BankReconciliationStatus.NO_RECEIPT_REQUIRED, tx("b2").reconciliationStatus)
        assertTrue(alle().isEmpty())
    }

    @Test fun mietstatusUnterscheidetOffenTeilweiseUndBezahlt() {
        fun stand() = runBlocking { aktionen.statusAbfragen.ausfuehren(MietstatusAbfragen.Eingabe(monat)) }.single()
        buchung("b1", 300.0); buchung("b2", 500.0)
        assertEquals(Mietzahlungsstand.OFFEN, stand().stand); bestaetigen("b1"); assertEquals(Mietzahlungsstand.TEILWEISE, stand().stand); assertEquals(500.0, stand().offen, 0.001)
        bestaetigen("b2"); assertEquals(Mietzahlungsstand.BEZAHLT, stand().stand); soll = 0.0; assertEquals(Mietzahlungsstand.KEIN_SOLL, stand().stand)
    }

    @Test fun waehrendEinerWiederherstellungWirdNichtsGeschrieben() {
        buchung()
        OfflineBackupCoordinator.shared.beginMaintenance().use { assertThrows(OfflineBackupValidationException::class.java) { bestaetigen() } }
        assertTrue(alle().isEmpty())
    }
}
