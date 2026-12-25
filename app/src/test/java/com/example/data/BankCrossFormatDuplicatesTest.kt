package com.example.data

import org.junit.Assert.*
import org.junit.Test

class BankCrossFormatDuplicatesTest {
    private fun tx(id: String, source: String, amount: Double = 950.0, iban: String = "DE1", date: String = "2026-12-01", account: String = "a") =
        BankTransaction(id, account, date, amount = amount, counterpartyIban = iban, source = source)

    @Test fun sameBookingFromOtherFormatIsRecognizedInBothDirections() {
        assertEquals(setOf("neu"), BankCrossFormatDuplicates.find(listOf(tx("neu", "CSV", iban = "de 1")), listOf(tx("alt", "CAMT052"))))
        assertEquals(setOf("neu"), BankCrossFormatDuplicates.find(listOf(tx("neu", "CAMT053", iban = "")), listOf(tx("alt", "CSV"))))
    }

    @Test fun differentBookingsAreNeverDropped() {
        val old = listOf(tx("alt", "CAMT052"))
        listOf(tx("n", "CSV", amount = 950.01), tx("n", "CSV", amount = -950.0), tx("n", "CSV", iban = "DE2"),
            tx("n", "CSV", date = "2026-12-02"), tx("n", "CSV", account = "b"), tx("n", "CAMT052")).forEach {
            assertTrue(it.toString(), BankCrossFormatDuplicates.find(listOf(it), old).isEmpty())
        }
    }

    @Test fun twoEqualPaymentsPairOneToOneAndPreferTheSameIban() {
        val old = listOf(tx("alt", "CAMT052"))
        assertEquals(1, BankCrossFormatDuplicates.find(listOf(tx("n1", "CSV"), tx("n2", "CSV")), old).size)
        assertEquals(setOf("n2"), BankCrossFormatDuplicates.find(listOf(tx("n1", "CSV", iban = ""), tx("n2", "CSV")), old))
        // Bereits gespeicherte Buchungen verbrauchen keinen Partner; sie sind gewöhnliche Dubletten.
        assertTrue(BankCrossFormatDuplicates.find(listOf(tx("alt", "CAMT052")), old + tx("csv", "CSV")).isEmpty())
    }
}
