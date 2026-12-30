package com.example.app.steuer

import com.example.data.BankReceiptLink
import com.example.data.BankRentAssignment
import com.example.data.BankSplitPaymentType
import com.example.data.BankTransaction
import com.example.data.Receipt
import com.example.ui.RentPaymentProjection
import com.example.ui.isRentalIncomeReceipt
import java.time.LocalDate
import java.time.YearMonth
import java.util.IdentityHashMap
import kotlin.math.abs

/** Bankdaten, aus denen bestätigte Mietzahlungen gelesen werden. */
internal data class Bankmieten(
    val zuordnungen: List<BankRentAssignment> = emptyList(),
    val belegverknuepfungen: List<BankReceiptLink> = emptyList(),
    val buchungen: List<BankTransaction> = emptyList()
) {
    companion object { val LEER = Bankmieten() }
}

/** Eine bestätigte Mietzahlung vom Konto; [steuerjahr] ist das Jahr, in dem sie als Einnahme zählt. */
internal data class Mietzahlung(val zuordnung: BankRentAssignment, val buchung: BankTransaction, val steuerjahr: Int) {
    val betrag: Double get() = zuordnung.allocatedAmount
}

/**
 * Mieteinnahmen einer Immobilie aus Belegen und Bankbuchungen. Dieselbe Zahlung zählt nur einmal:
 * Ist ein Beleg mit der Bankbuchung verknüpft, zählt vom Beleg nur der nicht gedeckte Rest.
 */
internal class Mieteinnahmen private constructor(val zahlungen: List<Mietzahlung>, private val rest: Map<Receipt, Double>) {
    fun betrag(beleg: Receipt): Double = rest[beleg] ?: beleg.bruttobetrag
    fun imSteuerjahr(jahr: Int): List<Mietzahlung> = zahlungen.filter { it.steuerjahr == jahr }

    /** Belege, die wie eine nicht verknüpfte Kopie einer Bankzahlung aussehen und deshalb doppelt zählen könnten. */
    fun moeglicheDubletten(belege: List<Receipt>): List<Receipt> = belege.filter { beleg ->
        beleg.bruttobetrag > 0.0 && abs(betrag(beleg) - beleg.bruttobetrag) < CENT && zahlungen.any { zahlung ->
            (beleg.unitId.isBlank() || beleg.unitId == zahlung.zuordnung.unitId) && abs(beleg.bruttobetrag - zahlung.betrag) < CENT &&
                beleg.datum.take(7) in setOf(zahlung.zuordnung.rentMonth, zahlung.buchung.bookingDate.take(7))
        }
    }

    companion object {
        private const val CENT = 0.01

        fun ermitteln(propertyId: String, belege: List<Receipt>, bank: Bankmieten): Mieteinnahmen {
            if (propertyId.isBlank() || bank.zuordnungen.none { it.propertyId == propertyId }) return Mieteinnahmen(emptyList(), emptyMap())
            // Die Belege gehören bereits zu dieser Immobilie, ältere teils noch unter der früheren Kennung.
            val vergleich = belege.filter(::isRentalIncomeReceipt).associateByTo(IdentityHashMap()) { it.copy(propertyId = propertyId) }
            val quellen = RentPaymentProjection.project(vergleich.keys.toList(), bank.zuordnungen, bank.belegverknuepfungen, bank.buchungen,
                assignmentScope = { it.propertyId == propertyId })
            val buchungen = bank.buchungen.associateBy { it.transactionId }
            val zahlungen = quellen.bankPayments.map { zuordnung ->
                val buchung = buchungen.getValue(zuordnung.transactionId)
                Mietzahlung(zuordnung, buchung, steuerjahr(buchung.bookingDate, zuordnung.rentMonth, zuordnung.paymentType))
            }
            val rest = IdentityHashMap<Receipt, Double>()
            quellen.receiptPayments.forEach { rest[vergleich.getValue(it.receipt)] = it.amount }
            vergleich.forEach { (kopie, beleg) ->
                // Vollständig gedeckte Belege liefert die gemeinsame Regel nicht zurück.
                if (com.example.ui.isConfirmedRentalIncomeReceipt(kopie)) rest.putIfAbsent(beleg, 0.0)
            }
            return Mieteinnahmen(zahlungen, rest)
        }

        /**
         * Es zählt das Jahr des Geldeingangs. Ausnahme nach § 11 Abs. 1 EStG: Die Januarmiete, die in den
         * letzten zehn Tagen des alten Jahres eingeht, gehört als regelmäßige Einnahme ins neue Jahr.
         */
        fun steuerjahr(buchungsdatum: String, mietmonat: String, zahlungsart: String): Int {
            val tag = runCatching { LocalDate.parse(buchungsdatum.take(10)) }.getOrNull() ?: return mietmonat.take(4).toInt()
            val januarmiete = zahlungsart != BankSplitPaymentType.UTILITIES_SETTLEMENT &&
                tag >= LocalDate.of(tag.year, 12, 22) && mietmonat == YearMonth.of(tag.year + 1, 1).toString()
            return if (januarmiete) tag.year + 1 else tag.year
        }
    }
}
