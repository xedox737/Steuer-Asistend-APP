package com.example.app.darlehen

import com.example.data.Loan
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RestschuldVorschauTest {
    private val kfw = Loan(id = 1, bezeichnung = "KfW", darlehensbetrag = 90_000.0, restschuld = 80_000.0, sollzinsProzent = 2.1, monatlicheRate = 345.0)

    @Test fun monthlyInterestIsChargedBeforeTheRateRepays() {
        assertEquals(80_000 + 140.0 - 345.0, RestschuldVorschau.restschuldNach(kfw, 1), .001)
        // Annuitätenformel als unabhängige Gegenprobe.
        val q = Math.pow(1 + .021 / 12, 120.0)
        assertEquals(80_000 * q - 345 * (q - 1) / (.021 / 12), RestschuldVorschau.restschuldNach(kfw, 120), .01)
        assertEquals(80_000.0, RestschuldVorschau.restschuldNach(kfw, 0), 0.0)
    }
    @Test fun balanceNeverFallsBelowZeroAndInterestFreeLoansWork() {
        val free = kfw.copy(sollzinsProzent = 0.0, restschuld = 1000.0, monatlicheRate = 300.0)
        assertEquals(100.0, RestschuldVorschau.restschuldNach(free, 3), .001)
        assertEquals(0.0, RestschuldVorschau.restschuldNach(free, 12), 0.0)
    }
    @Test fun missingRateUsesInitialRepaymentAndOtherwiseStaysUnpredicted() {
        val derived = kfw.copy(monatlicheRate = 0.0, tilgungProzent = 1.5)
        assertEquals(270.0, RestschuldVorschau.rate(derived), .001); assertTrue(RestschuldVorschau.berechenbar(derived))
        listOf(kfw.copy(monatlicheRate = 0.0), kfw.copy(monatlicheRate = 100.0)).forEach {
            assertFalse(RestschuldVorschau.berechenbar(it)); assertEquals(80_000.0, RestschuldVorschau.restschuldNach(it, 120), 0.0)
        }
        assertFalse(RestschuldVorschau.berechenbar(kfw.copy(restschuld = Double.POSITIVE_INFINITY)))
    }
    @Test fun repaidShareAndNextFixedInterestEnd() {
        assertEquals(10_000 / 90_000.0, RestschuldVorschau.getilgt(kfw)!!, .0001)
        assertNull(RestschuldVorschau.getilgt(kfw.copy(darlehensbetrag = 0.0)))
        val loans = listOf(kfw.copy(id = 1, zinsbindungBis = "2030-02-28"), kfw.copy(id = 2, zinsbindungBis = "2028-06-30"),
            kfw.copy(id = 3, zinsbindungBis = "2020-01-01"), kfw.copy(id = 4, zinsbindungBis = "2027-01-01", aktiv = false), kfw.copy(id = 5))
        assertEquals(2 to LocalDate.of(2028, 6, 30), RestschuldVorschau.naechstesZinsende(loans, LocalDate.of(2026, 11, 1))?.let { it.first.id to it.second })
    }
}
