package com.example.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.app.mieteingang.*
import com.example.data.*
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Die Aktionen müssen dieselben Mieten sehen wie die Mietübersicht. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MietbestandTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val haus = PropertyMetadata(id = 71, propertyId = "haus-71", name = "Musterhaus", adresse = "Straße 1")
    private val alt = haus.copy(id = 72, propertyId = "haus-72", status = IMMOBILIE_ARCHIVIERT)
    private val unit = WohneinheitStatus("OG", "OG", "Vermietet", "A. Muster", 700.0, 60.0, "2026-01-01", "we-1")
    private val bestand = Mietbestand(context, db, { listOf(haus, alt) }) { listOf(unit) }
    private val maerz = YearMonth.of(2026, 3)

    @Before fun leeren() = listOf("rent_plan_prefs", "tenant_history_prefs").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    @After fun ende() { leeren(); db.close() }

    @Test fun zielOhneMietverlaufNutztDieEinheitUndMitVerlaufDieGespeichertenMieter() = runBlocking {
        val ohne = bestand.ziel("haus-71", "we-1", maerz)!!
        assertEquals(listOf(Mietverhaeltnis("tenant-${-"we-1".hashCode().toLong()}", "A. Muster")), ohne.mietverhaeltnisse); assertEquals(700.0, ohne.soll, 0.001)
        PropertyUnitScopedData.setRentValues(context, "haus-71", unit, 100.0, 0.0)
        TenantHistoryStore.ensureCurrentPeriod(context, unit, 100.0, 0.0, "haus-71")
        val period = TenantHistoryStore.load(context, "haus-71", "we-1", "OG").single()
        val mit = bestand.ziel("haus-71", "we-1", maerz)!!
        assertEquals(listOf(Mietverhaeltnis("tenant-${period.id}", "A. Muster")), mit.mietverhaeltnisse); assertEquals(800.0, mit.soll, 0.001)
        assertEquals(0.0, bestand.ziel("haus-71", "we-1", YearMonth.of(2025, 12))!!.soll, 0.001)
        assertNull(bestand.ziel("haus-71", "we-2", maerz)); assertNull(bestand.ziel("fehlt", "we-1", maerz)); assertFalse(bestand.objektVorhanden("fehlt"))
    }

    @Test fun statusZaehltBankzuordnungUndLaesstArchivierteObjekteWeg() = runBlocking<Unit> {
        db.bankDao().upsertTransaction(BankTransaction(transactionId = "b1", accountId = "k", bookingDate = "2026-03-02", amount = 300.0, counterparty = "A. Muster", purpose = "Miete"))
        val aktionen = Mieteingaenge(db, bestand)
        val mieter = bestand.ziel("haus-71", "we-1", maerz)!!.mietverhaeltnisse.single().referenz
        val ergebnis = aktionen.manuellZuordnen.ausfuehren(MieteManuellZuordnen.Eingabe("b1", "haus-71", "we-1", "2026-03", mieter, 300.0))
        assertEquals("MIETE", (ergebnis as MieteingangErgebnis.Zugeordnet).zuordnung.paymentType)
        val status = aktionen.statusAbfragen.ausfuehren(MietstatusAbfragen.Eingabe(maerz)).single()
        assertEquals(listOf("haus-71", "we-1", "Musterhaus", 700.0, 300.0, 400.0, Mietzahlungsstand.TEILWEISE, listOf("A. Muster")),
            listOf(status.propertyId, status.unitId, status.objekt, status.soll, status.ist, status.offen, status.stand, status.mieter))
        assertEquals(listOf("haus-72"), aktionen.statusAbfragen.ausfuehren(MietstatusAbfragen.Eingabe(maerz, "haus-72")).map { it.propertyId })
    }
}
