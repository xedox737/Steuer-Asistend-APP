package com.example.app.belege

import com.example.data.BankLinkStatus
import com.example.data.BankReceiptLink
import com.example.data.BankReceiptMatcher
import com.example.data.BankTransaction
import com.example.data.Receipt
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class BelegSortierung(val label: String) { NEUESTE("Neueste zuerst"), AELTESTE("Älteste zuerst") }

/** Belege eines Monats; [monat] fehlt bei Belegen ohne lesbares Datum. */
internal data class Belegmonat(val monat: YearMonth?, val belege: List<Receipt>) {
    val titel: String get() = monat?.format(monatsname) ?: "Ohne Datum"
    val summe: Double get() = belege.sumOf { it.bruttobetrag }

    private companion object { val monatsname: DateTimeFormatter = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.GERMAN) }
}

internal object Belegliste {
    fun datum(beleg: Receipt): LocalDate? = runCatching { LocalDate.parse(beleg.datum) }.getOrNull()

    fun sortiert(belege: List<Receipt>, sortierung: BelegSortierung): List<Receipt> = monate(belege, sortierung).flatMap { it.belege }

    /** Belege nach Monaten in der gewählten Reihenfolge; solche ohne lesbares Datum stehen immer am Ende. */
    fun monate(belege: List<Receipt>, sortierung: BelegSortierung): List<Belegmonat> {
        val (datiert, ohneDatum) = belege.map { it to datum(it) }.partition { it.second != null }
        val aufsteigend = compareBy<Pair<Receipt, LocalDate?>>({ it.second }, { it.first.uhrzeit }, { it.first.id })
        return datiert.sortedWith(if (sortierung == BelegSortierung.AELTESTE) aufsteigend else aufsteigend.reversed())
            .groupBy({ YearMonth.from(it.second) }, { it.first }).map { (monat, liste) -> Belegmonat(monat, liste) } +
            listOfNotNull(ohneDatum.map { it.first }.takeIf { it.isNotEmpty() }?.let { Belegmonat(null, it) })
    }
}

/** Bankbuchungen aus Sicht eines Belegs. Verbunden und gelöst wird über die Aktionen in `app/bank`. */
internal object Belegbuchungen {
    /** Verknüpfungen zählen über die interne ID nur, wenn diese eindeutig ist. */
    fun verknuepft(beleg: Receipt, belege: List<Receipt>, links: List<BankReceiptLink>, buchungen: List<BankTransaction>): List<Pair<BankReceiptLink, BankTransaction>> {
        val eindeutig = beleg.internalId.isNotBlank() && belege.count { it.internalId == beleg.internalId } == 1
        return links.filter { it.receiptId == beleg.id || (eindeutig && it.receiptInternalId == beleg.internalId) }
            .mapNotNull { link -> buchungen.firstOrNull { it.transactionId == link.transactionId }?.let { link to it } }
    }

    /** Buchungen, die sich mit dem Beleg verbinden lassen, die beste zuerst. */
    fun passende(beleg: Receipt, links: List<BankReceiptLink>, buchungen: List<BankTransaction>): List<BankTransaction> {
        val verbunden = links.filter { it.status == BankLinkStatus.CONFIRMED && it.receiptId == beleg.id }.map { it.transactionId }.toSet()
        return buchungen.filter { it.transactionId !in verbunden }
            .mapNotNull { buchung -> BankReceiptMatcher.rankReceipts(buchung, listOf(beleg), links).firstOrNull()?.let { buchung to it.score } }
            .sortedWith(compareByDescending<Pair<BankTransaction, Int>> { it.second }.thenByDescending { it.first.bookingDate }).map { it.first }
    }

    fun suchen(buchungen: List<BankTransaction>, suche: String): List<BankTransaction> {
        val begriff = suche.trim()
        return if (begriff.isEmpty()) buchungen else buchungen.filter { buchung ->
            listOf(buchung.counterparty, buchung.purpose, buchung.bookingDate, String.format(Locale.GERMAN, "%.2f", kotlin.math.abs(buchung.amount)))
                .any { it.contains(begriff, ignoreCase = true) }
        }
    }
}
