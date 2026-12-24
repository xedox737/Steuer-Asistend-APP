package com.example.ui

import com.example.data.Loan
import com.example.data.Receipt

internal fun estimatedAnnualInterest(loan: Loan): Double =
    loan.restschuld.coerceAtLeast(0.0) * (loan.sollzinsProzent.coerceAtLeast(0.0) / 100.0) *
        (loan.vermietungsanteilProzent.coerceIn(0.0, 100.0) / 100.0)

internal fun isInterestReceipt(receipt: Receipt): Boolean =
    receipt.hauptkategorie == "Finanzierung, Kredite & Versicherungen" &&
        (receipt.unterkategorie.equals("Kreditzinsen", ignoreCase = true) ||
            receipt.beschreibung.contains("zins", ignoreCase = true) ||
            receipt.beschreibung.contains("sollzins", ignoreCase = true))

private fun receiptYear(receipt: Receipt): Int? = receipt.datum.take(4).toIntOrNull()

private fun actualDeductibleInterest(receipts: List<Receipt>, loansById: Map<Int, Loan>, assignments: Map<Int, Int>): Double =
    receipts.sumOf { receipt ->
        val loan = assignments[receipt.id]?.let(loansById::get)
        if (loan == null) 0.0 else receipt.bruttobetrag * (loan.vermietungsanteilProzent.coerceIn(0.0, 100.0) / 100.0)
    }

/** Schuldzinsen eines Steuerjahres: Planwert, zugeordnete Zinsbelege und offene Zuordnungen. */
internal class LoanInterest(loans: List<Loan>, receipts: List<Receipt>, private val assignments: Map<Int, Int>, val year: Int) {
    private val byId = loans.associateBy { it.id }
    val receipts: List<Receipt> = receipts.filter { isInterestReceipt(it) && receiptYear(it) == year }
    val unmatched: Int = this.receipts.count { assignments[it.id] == null }
    val plan: Double = loans.filter { it.aktiv }.sumOf(::estimatedAnnualInterest)
    val actual: Double = actualDeductibleInterest(this.receipts, byId, assignments)
    fun actual(loan: Loan): Double = actualDeductibleInterest(receipts.filter { assignments[it.id] == loan.id }, byId, assignments)
    fun loanOf(receipt: Receipt): Loan? = assignments[receipt.id]?.let(byId::get)
}
