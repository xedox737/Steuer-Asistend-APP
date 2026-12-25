package com.example.app.mietverhaeltnis

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.RentAmountChange
import com.example.ui.TenantHistoryStore
import com.example.ui.TenantPeriod
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MieterkontaktTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val verlauf = listOf(
        TenantPeriod(1, "WE01", "Früher", "2017-05-01", "2021-02-28", 450.0, 90.0, 0.0, telefon = "111"),
        TenantPeriod(2, "WE01", "Heute", "2021-04-01", "", 500.0, 100.0, 5.0, listOf(RentAmountChange("2023-01-01", 520.0, 100.0, 5.0))))

    private fun laden() = TenantHistoryStore.load(context, "haus", "we-1", "WE01")
    private fun speichern(id: Long, telefon: String, email: String) = Mieterkontakt.speichern(context, "haus", "we-1", "WE01", id, telefon, email)

    @Test fun kontaktGehoertNurZumGewaehltenMietverhaeltnis() {
        assertTrue(TenantHistoryStore.save(context, "haus", "we-1", "WE01", verlauf))
        assertNull(speichern(2, " +49 (731) 12-3 ", " mieter@example.org "))
        assertEquals(listOf(verlauf[0], verlauf[1].copy(telefon = "+49 (731) 12-3", email = "mieter@example.org")), laden())
        assertNull(speichern(2, "", "")); assertEquals(verlauf, laden())
    }

    @Test fun ungueltigeEingabenUndFremdeIdsAendernNichts() {
        assertTrue(TenantHistoryStore.save(context, "haus", "we-1", "WE01", verlauf))
        listOf(speichern(2, "abc", ""), speichern(2, "", "kein-at"), speichern(2, "", "a@b"), speichern(9, "123", "")).forEach { assertNotNull(it) }
        assertEquals(verlauf, laden())
    }
}
