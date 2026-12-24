package com.example.ui

import com.example.app.uebersicht.Monatsuebersicht
import com.example.app.uebersicht.Zahlungsart
import com.example.data.*
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class DashboardPresentationTest {
    private val month = YearMonth.of(2026, 11)
    private fun tx(id: String, amount: Double, date: String = "2026-11-02") = BankTransaction(id, "konto", date, amount = amount,
        propertyId = "a", reconciliationStatus = BankReconciliationStatus.MATCHED)
    private fun loan(tx: String, amount: Double, type: String = BankLoanPaymentType.REGULAERE_RATE,
        status: String = BankLoanAssignmentStatus.CONFIRMED) =
        BankLoanAssignment("loan-$tx", tx, 1, "a", amount, type, "2026-11", status, createdAt = "", updatedAt = "")
    private fun interest(property: String = "a", date: String = "2026-11-20") = Receipt(id = 5, internalId = "r5", aussteller = "Bank",
        datum = date, uhrzeit = "", bruttobetrag = 300.0, hauptkategorie = "Finanzierung, Kredite & Versicherungen",
        unterkategorie = "Kreditzinsen", kontoNr = "", beschreibung = "Zinsen", propertyId = property)
    private fun values(receipts: List<Receipt> = emptyList(), transactions: List<BankTransaction> = emptyList(),
        links: List<BankReceiptLink> = emptyList(), loans: List<BankLoanAssignment> = emptyList()) =
        Monatsuebersicht(DashboardPresentation.payments(receipts, emptyList(), links, transactions, loans)).monat(month)

    @Test fun confirmedLoanPaymentsCountByBookingDate() {
        val result = values(transactions = listOf(tx("1", -1000.0), tx("2", -900.0)),
            loans = listOf(loan("1", 1000.0), loan("2", 900.0, status = BankLoanAssignmentStatus.REVIEW), loan("fehlt", 50.0)))
        assertEquals(1000.0, result.kreditraten, .001); assertEquals(0.0, result.ausgaben, .001)
    }
    @Test fun payoutsAreNoIncomeAndRefundsReduceTheRate() {
        val result = values(transactions = listOf(tx("1", 50_000.0), tx("2", 40.0), tx("3", -1000.0)), loans = listOf(
            loan("1", 50_000.0, BankLoanPaymentType.SONSTIGE_DARLEHENSZAHLUNG),
            loan("2", 40.0, BankLoanPaymentType.KORREKTUR_ERSTATTUNG), loan("3", 1000.0)))
        assertEquals(960.0, result.kreditraten, .001); assertEquals(0.0, result.einnahmen, .001)
    }
    @Test fun linkedInterestIsTakenOutOfTheRate() {
        val link = BankReceiptLink("l", "1", 5, "r5", 300.0)
        val result = values(listOf(interest()), listOf(tx("1", -1000.0)), listOf(link), listOf(loan("1", 1000.0)))
        assertEquals(300.0, result.ausgaben, .001); assertEquals(700.0, result.kreditraten, .001)
    }
    @Test fun unlinkedInterestCountsOnlyWithoutRatesOfTheSamePropertyAndYear() {
        val rate = listOf(tx("1", -1000.0, "2026-01-02")); val assigned = listOf(loan("1", 1000.0))
        assertEquals(300.0, values(listOf(interest())).ausgaben, .001)
        assertEquals(0.0, values(listOf(interest()), rate, loans = assigned).ausgaben, .001)
        assertEquals(300.0, values(listOf(interest("b")), rate, loans = assigned).ausgaben, .001)
        assertEquals(300.0, values(listOf(interest()), listOf(tx("1", -1000.0, "2025-12-30")), loans = assigned).ausgaben, .001)
    }
    @Test fun totalsMatchTheLedger() {
        val receipts = listOf(interest().copy(unterkategorie = "Handwerker", beschreibung = "Dach", hauptkategorie = "Sanierung"),
            interest().copy(id = 6, internalId = "r6", hauptkategorie = "Sonstige Einnahmen", bruttobetrag = 80.0))
        val ledger = LedgerPaymentPresentation.totals(LedgerPaymentPresentation.entries(receipts, emptyList(), emptyList(), emptyList()))
        val result = values(receipts)
        assertEquals(ledger.income, result.einnahmen, .001); assertEquals(ledger.expense, result.ausgaben, .001)
        assertTrue(DashboardPresentation.payments(receipts, emptyList(), emptyList(), emptyList(), emptyList())
            .none { it.art == Zahlungsart.KREDITRATE })
    }
    @Test fun labelsStayReadable() {
        assertEquals("+5.310 €", DashboardPresentation.euro(5310.0, true)); assertEquals("−330 €", DashboardPresentation.euro(-330.4))
        assertEquals("0 €", DashboardPresentation.euro(-.3, true))
        assertEquals("330 € weniger als Okt", DashboardPresentation.changeLabel(-330.0, month))
        assertEquals("10 € mehr als Okt", DashboardPresentation.changeLabel(10.0, month))
        assertEquals("wie im Vormonat", DashboardPresentation.changeLabel(.2, month))
        assertEquals("erster Monat", DashboardPresentation.changeLabel(null, month))
        assertEquals(listOf("Jan", "Mär", "Mai", "Sep"), listOf(1, 3, 5, 9).map { DashboardPresentation.shortMonth(YearMonth.of(2026, it)) })
    }
    @Test fun axisCoversEveryValue() {
        assertEquals(8000.0, DashboardPresentation.axisTop(7500.0), .001); assertEquals(1000.0, DashboardPresentation.axisTop(0.0), .001)
        listOf(.4, 9.0, 10.0, 999.0, 1000.0, 1001.0, 81_000.0, 1_200_000.0).forEach {
            val top = DashboardPresentation.axisTop(it); assertTrue("$it → $top", top >= it * .99 && top <= it * 2.01)
        }
        assertEquals(listOf("8k", "1,5k", "0", "500", "1,2 Mio."),
            listOf(8000.0, 1500.0, 0.0, 500.0, 1_200_000.0).map(DashboardPresentation::axisLabel))
    }
    @Test fun ringsRoundDownAndIgnoreOverpaymentsOfOtherUnits() {
        assertNull(DashboardPresentation.rentShare(UnitMonthSummary(0, 0, 0.0, 0.0, 0.0)))
        assertEquals("99 %", DashboardPresentation.percent(DashboardPresentation.rentShare(UnitMonthSummary(2, 1, 1000.0, 1200.0, 1.0))!!))
        assertEquals("100 %", DashboardPresentation.percent(1f)); assertEquals("50 %", DashboardPresentation.percent(.5f))
    }
}
