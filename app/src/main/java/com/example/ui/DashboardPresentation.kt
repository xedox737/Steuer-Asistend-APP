package com.example.ui

import com.example.app.uebersicht.Monatsuebersicht
import com.example.app.uebersicht.Zahlung
import com.example.app.uebersicht.Zahlungsart
import com.example.data.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** Eine aktive Immobilie mit den Mietständen ihrer Einheiten im gewählten und im laufenden Monat. */
internal data class DashboardUnit(val propertyName: String, val row: UnitMonthRow) {
    val name: String get() = listOf(propertyName, row.label).filter { it.isNotBlank() }.joinToString(" · ")
}

/** Zuletzt gezeigter Stand der Übersicht, nur im Arbeitsspeicher. */
internal class DashboardSnapshot {
    var figures: DashboardFigures? = null
    var units: Map<YearMonth, List<DashboardUnit>> = emptyMap()
}

internal data class DashboardFigures(
    val overview: Monatsuebersicht,
    val propertyCount: Int,
    val review: DashboardReviewCounts,
    val openBankEntries: Int,
    /** Es gibt laufende Darlehen mit Monatsrate. */
    val hasLoanRates: Boolean
)

/** Aufbereitung der Startseite. Ohne Compose, ohne Schreibzugriffe. */
internal object DashboardPresentation {
    /**
     * Dieselben Zahlungen wie „Einnahmen & Ausgaben“ (Zahlungsfluss), ergänzt um bestätigte Darlehenszahlungen.
     * Nichts zählt doppelt: Was bereits als Beleg oder Aufteilung derselben Bankbuchung ausgewiesen ist, fehlt in der
     * Kreditrate. Zinsbelege ohne Bankbuchung entfallen, sobald für das Objekt in dem Jahr Raten zugeordnet sind,
     * weil die Raten die Zinsen schon enthalten.
     */
    fun payments(
        receipts: List<Receipt>, rentAssignments: List<BankRentAssignment>, links: List<BankReceiptLink>,
        transactions: List<BankTransaction>, loanAssignments: List<BankLoanAssignment>
    ): List<Zahlung> {
        val entries = LedgerPaymentPresentation.entries(receipts, rentAssignments, links, transactions,
            LedgerView.PAYMENTS, loanAssignments)
        val shown = entries.filter { it.transaction != null }.groupBy { it.transaction!!.transactionId }
            .mapValues { (_, rows) -> rows.sumOf { it.amount } }
        val byId = transactions.associateBy { it.transactionId }
        val covered = mutableSetOf<Pair<String, Int>>()
        val rates = loanAssignments.distinctBy { it.assignmentId }.mapNotNull { loan ->
            val transaction = byId[loan.transactionId] ?: return@mapNotNull null
            val date = CalendarInput.parseIsoDate(transaction.bookingDate) ?: return@mapNotNull null
            val refund = transaction.isIncome
            // Auszahlungen eines Darlehens sind kein Zufluss aus der Vermietung.
            if (loan.status != BankLoanAssignmentStatus.CONFIRMED || !loan.allocatedAmount.isFinite() ||
                refund && loan.paymentType != BankLoanPaymentType.KORREKTUR_ERSTATTUNG) return@mapNotNull null
            if (!refund) covered += loan.propertyId to date.year
            val amount = minOf(abs(loan.allocatedAmount), transaction.absoluteAmount - (shown[loan.transactionId] ?: 0.0))
            if (amount < .005) null
            else Zahlung(date, if (refund) -amount else amount, Zahlungsart.KREDITRATE, "",
                transaction.counterparty, transaction.purpose, loan.propertyId, buchungId = transaction.transactionId)
        }
        return rates + entries.mapNotNull { entry ->
            val date = CalendarInput.parseIsoDate(entry.date) ?: return@mapNotNull null
            if (entry.transaction == null && entry.receipt?.let(::isInterestReceipt) == true &&
                entry.propertyId to date.year in covered) return@mapNotNull null
            Zahlung(date, entry.amount, if (entry.income) Zahlungsart.EINNAHME else Zahlungsart.AUSGABE, entry.category,
                entry.partner, entry.description, entry.propertyId, entry.unitId, entry.receipt?.id, entry.transaction?.transactionId)
        }
    }

    /** Ganze Euro; Beträge unter 50 Cent werden nicht als „−0 €“ gezeigt. */
    fun euro(value: Double, sign: Boolean = false): String {
        val rounded = value.roundToLong()
        val prefix = if (rounded < 0) "−" else if (sign && rounded > 0) "+" else ""
        return prefix + String.format(Locale.GERMANY, "%,d €", abs(rounded))
    }

    fun shortMonth(month: YearMonth): String = month.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.GERMAN).take(3)
    fun longMonth(month: YearMonth): String = month.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.GERMAN)

    fun changeLabel(change: Double?, month: YearMonth): String {
        if (change == null) return "erster Monat"
        if (change.roundToLong() == 0L) return "wie im Vormonat"
        return euro(abs(change)) + (if (change < 0) " weniger als " else " mehr als ") + shortMonth(month.minusMonths(1))
    }

    /** Glatte Obergrenze der Skala mit einer Hilfslinie in der Mitte. */
    fun axisTop(largest: Double): Double {
        if (!largest.isFinite() || largest <= 0.0) return 1_000.0
        val power = 10.0.pow(kotlin.math.floor(kotlin.math.log10(largest)))
        return listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0).first { it * power >= largest * .999_999 } * power
    }

    fun axisLabel(value: Double): String {
        val (scaled, unit) = when {
            abs(value) >= 1_000_000 -> value / 1_000_000 to " Mio."
            abs(value) >= 1_000 -> value / 1_000 to "k"
            else -> value to ""
        }
        return java.text.DecimalFormat("#.#", java.text.DecimalFormatSymbols(Locale.GERMANY)).format(scaled) + unit
    }

    /** Anteil des gedeckten Solls. Überzahlungen einer Einheit gleichen Rückstände einer anderen nicht aus. */
    fun rentShare(rent: UnitMonthSummary): Float? =
        if (rent.expected < .01) null else ((rent.expected - rent.missing) / rent.expected).coerceIn(0.0, 1.0).toFloat()

    /** Abgerundet, damit erst bei vollständiger Zahlung „100 %“ steht. */
    fun percent(share: Float): String = "${(share * 100 + .0001f).toInt()} %"

    fun vacantLabel(units: List<DashboardUnit>): String = units.filterNot { it.row.let }.let { vacant ->
        when (vacant.size) {
            0 -> ""
            1 -> vacant.single().name
            2 -> vacant.joinToString(", ") { it.name }
            else -> "${vacant.first().name} und ${vacant.size - 1} weitere"
        }
    }

    fun openRents(units: List<DashboardUnit>): List<DashboardUnit> =
        units.filter { it.row.state == UnitPaymentState.OPEN }.sortedByDescending { it.row.missing }
}
