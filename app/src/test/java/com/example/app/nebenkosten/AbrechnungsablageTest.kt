package com.example.app.nebenkosten

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PersistentPreferenceInventory
import com.example.data.RestoreMode
import java.time.Instant
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AbrechnungsablageTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = PersistentPreferenceInventory.open(context, "utility_statement_prefs")
    private fun abrechnung(betrag: Double = 1_000.0) = Nebenkostenabrechnung.berechnen(Abrechnungsdaten(2025, "Haus", "Straße 1", "WE01", "we-1", "A. Muster", null, null,
        50.0, 100.0, 400.0, true, listOf(Kostenbeleg(7, "Grundsteuer", betrag))))
    private fun laden(haus: String = "haus") = Abrechnungsablage.laden(context, haus)

    @After fun aufraeumen() { prefs.edit().clear().commit() }

    @Test fun gleicheFassungWirdNurEinmalGespeichert() {
        val erste = Abrechnungsablage.speichern(context, "haus", 5, abrechnung(), Instant.parse("2026-02-01T10:00:00Z"))!!
        assertEquals(erste, Abrechnungsablage.speichern(context, "haus", 5, abrechnung()))
        assertEquals(listOf(erste), laden().abrechnungen); assertEquals(10_000L, erste.saldoCent); assertEquals(listOf(7), erste.positionen.single().belegIds)
        Abrechnungsablage.speichern(context, "haus", 5, abrechnung(1_200.0)); assertEquals(2, laden().abrechnungen.size)
        assertTrue(laden("anderes").abrechnungen.isEmpty())
        assertTrue(Abrechnungsablage.loeschen(context, erste.id)); assertEquals(1, laden().abrechnungen.size)
    }

    @Test fun unlesbareEintraegeBleibenErhalten() {
        prefs.edit().putString("statement_kaputt", "{").commit()
        Abrechnungsablage.speichern(context, "haus", 5, abrechnung())
        assertEquals(1, laden().unlesbar); assertEquals(1, laden().abrechnungen.size); assertEquals("{", prefs.getString("statement_kaputt", null))
        prefs.edit().putString("consumption_haus_2025_Heizkosten", "{").commit()
        assertNotNull(Abrechnungsablage.verbrauchSpeichern(context, "haus", 2025, "Heizkosten", "we-1", 5, Verbrauchsangabe(100.0, 10.0, 70)))
        assertEquals("{", prefs.getString("consumption_haus_2025_Heizkosten", null))
    }

    @Test fun verbrauchGiltJeMietverhaeltnisUndHaus() {
        fun speichern(unit: String, id: Long, mieter: Double?, gesamt: Double = 100.0) = Abrechnungsablage.verbrauchSpeichern(context, "haus", 2025, "Heizkosten", unit, id,
            mieter?.let { Verbrauchsangabe(gesamt, it, 60, " kWh ") })
        fun lesen(unit: String, id: Long, jahr: Int = 2025) = Abrechnungsablage.verbrauch(context, "haus", jahr, unit, id)["Heizkosten"]
        assertNull(speichern("we-1", 5, 30.0)); assertNull(speichern("we-2", 6, 60.0))
        assertEquals(Verbrauchsangabe(100.0, 30.0, 60, "kWh"), lesen("we-1", 5)); assertEquals(60.0, lesen("we-2", 6)!!.mieter!!, 0.0)
        assertEquals("Der Wert des Hauses ist für neue Mieter vorbelegt", Verbrauchsangabe(100.0, null, 60, "kWh"), lesen("we-3", 7)); assertNull(lesen("we-1", 5, 2024))
        assertNotNull("Mehr als der Rest des Hauses", speichern("we-3", 7, 20.0)); assertNull(lesen("we-3", 7)!!.mieter)
        assertNull(speichern("we-1", 5, null)); assertNull(lesen("we-1", 5)!!.mieter); assertEquals(60.0, lesen("we-2", 6)!!.mieter!!, 0.0)
        assertNull(speichern("we-2", 6, null)); assertTrue(prefs.all.isEmpty())
    }

    @Test fun sicherungBringtAllesOhneDublettenZurueck() {
        Abrechnungsablage.speichern(context, "haus", 5, abrechnung())
        assertNull(Abrechnungsablage.verbrauchSpeichern(context, "haus", 2025, "Heizkosten", "we-1", 5, Verbrauchsangabe(100.0, 30.0, 60)))
        val vorher = prefs.all.toMap()
        val payload = JSONObject().also { PersistentPreferenceInventory.writePayload(context, it) }
        prefs.edit().clear().commit()
        repeat(2) { PersistentPreferenceInventory.restorePayload(context, payload, RestoreMode.MERGE) }
        assertEquals(vorher, prefs.all); assertEquals(1, laden().abrechnungen.size)
        // Eine ältere Sicherung kennt den Speicher nicht und lässt vorhandene Abrechnungen stehen.
        payload.remove("utilityStatementPrefs"); PersistentPreferenceInventory.restorePayload(context, payload, RestoreMode.REPLACE_FULL)
        assertEquals(vorher, prefs.all)
    }
}
