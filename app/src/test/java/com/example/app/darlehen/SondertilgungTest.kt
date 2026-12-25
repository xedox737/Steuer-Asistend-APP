package com.example.app.darlehen

import com.example.data.Loan
import org.junit.Assert.*
import org.junit.Test

class SondertilgungTest {
    private val loan = Loan(id = 1, restschuld = 50_000.0, sondertilgungProJahr = 10_000.0, sondertilgungGeleistet = 4_500.0, sondertilgungJahr = 2026)

    @Test fun rahmenGiltJeKalenderjahr() {
        assertEquals(5_500.0, Sondertilgung.nochMoeglich(loan, 2026)!!, 0.0)
        assertEquals(10_000.0, Sondertilgung.nochMoeglich(loan, 2027)!!, 0.0)
        assertEquals(0.0, Sondertilgung.nochMoeglich(loan.copy(sondertilgungGeleistet = 12_000.0), 2026)!!, 0.0)
        assertNull(Sondertilgung.nochMoeglich(loan.copy(sondertilgungProJahr = 0.0), 2026))
    }

    @Test fun offenSindNurLaufendeDarlehenBisZurRestschuld() {
        val klein = loan.copy(id = 2, restschuld = 1_000.0)
        assertEquals(listOf(1 to 5_500.0, 2 to 1_000.0), Sondertilgung.offen(listOf(loan, klein, loan.copy(id = 3, aktiv = false), loan.copy(id = 4, restschuld = 0.0)), 2026)
            .map { it.first.id to it.second })
    }
}
