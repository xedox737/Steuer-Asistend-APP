package com.example.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Erkennt an den ersten Bytes Dateien, die keine Umsatzdatei sind, und liest Text im richtigen Zeichensatz. */
object BankImportFile {
    /** Verständlicher Grund, warum die Datei nicht eingelesen werden kann; null, wenn ein Versuch sinnvoll ist. */
    fun unsupportedReason(bytes: ByteArray): String? {
        val start = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        return when {
            bytes.isEmpty() -> "Die Datei ist leer."
            start.trimStart().startsWith("%PDF") -> "Das ist eine PDF-Datei. Lade die Umsätze im Online-Banking bitte als CSV- oder CAMT-Datei herunter."
            start.startsWith("\u00D0\u00CF\u0011\u00E0") || (start.startsWith("PK") && "[Content_Types].xml" in start) ->
                "Das ist eine Excel-Datei. Speichere sie bitte als CSV oder lade die Umsätze im Online-Banking als CSV- oder CAMT-Datei herunter."
            start.startsWith("\u00FF\u00D8\u00FF") || start.startsWith("\u0089PNG") -> "Das ist ein Bild. Für den Import wird eine CSV- oder CAMT-Datei aus dem Online-Banking benötigt."
            Regex("^\\s*(\\{1:|:20:)").containsMatchIn(start) -> "Das Format MT940 wird nicht unterstützt. Lade die Umsätze bitte als CSV- oder CAMT-Datei herunter."
            else -> null
        }
    }

    /** UTF-8, sonst der von deutschen Banken noch genutzte Windows-Zeichensatz; mit Kennung auch UTF-16. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())))
            return bytes.toString(Charsets.UTF_16)
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            bytes.toString(Charset.forName("windows-1252"))
        }
    }
}

internal data class BankCsvRow(val line: Int, val cells: List<String>)

/** Aufbau einer CSV-Datei: wo die Tabelle beginnt und welche Spalte was bedeutet; -1 = nicht vorhanden. */
internal class BankCsvLayout(
    val rows: List<BankCsvRow>,
    val booking: Int, val value: Int, val purpose: Int, val amount: Int, val debit: Int, val credit: Int,
    val currency: Int, val iban: Int, val reference: Int, val ownIban: Int,
    /** Gegenpartei bei Eingang und Ausgang; nur manche Banken führen dafür zwei Spalten. */
    val payer: Int, val payee: Int,
    /** Eigene IBAN aus den Zeilen über der Tabelle. */
    val headIban: String = "",
    private val status: Int = -1,
    /** „Kontonummer/IBAN“ steht neben dem eigenen „Auftragskonto“ und meint daher das fremde Konto. */
    val foreignIbanInOwnColumn: Boolean = false,
    private val tolerant: Boolean = false
) {
    fun date(raw: String): String = BankImportParser.normalizeDate(raw).ifBlank { if (tolerant) shortYear(raw) else "" }

    fun amount(raw: String): Double? = BankImportParser.parseAmount(raw)
        ?: if (tolerant) BankImportParser.parseAmount(raw.trim().replace('\u2212', '-').removeSuffix("EUR")) else null

    /** Vorgemerkte Umsätze ändern sich noch und kämen beim nächsten Import doppelt; Fußzeilen sind keine Buchungen. */
    fun skips(row: BankCsvRow): Boolean = tolerant && (
        row.cells.getOrNull(status).orEmpty().contains("vorgemerkt", true) ||
            row.cells.getOrNull(booking).orEmpty().equals("offen", true) ||
            row.cells.size <= maxOf(booking, listOf(amount, debit, credit).filter { it >= 0 }.min()))

    private fun shortYear(raw: String): String = listOf("dd.MM.uu", "d.M.uu", "dd/MM/uu").firstNotNullOfOrNull { pattern ->
        runCatching { LocalDate.parse(raw.trim(), DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT)).toString() }.getOrNull()
    }.orEmpty()

    companion object {
        private val booking = listOf("buchungstag", "buchungsdatum", "datum", "booking date")
        private val value = listOf("wertstellung", "valutadatum", "value date")
        private val party = listOf("auftraggeber empfaenger", "zahlungspflichtiger zahlungsempfaenger", "empfaenger", "auftraggeber", "name", "counterparty")
        private val purpose = listOf("verwendungszweck", "buchungstext", "text", "purpose", "umsatztext")
        private val amount = listOf("betrag", "umsatz", "amount")
        private val debit = listOf("soll", "belastung", "debit")
        private val credit = listOf("haben", "gutschrift", "credit")
        private val currency = listOf("waehrung", "currency")
        private val iban = listOf("iban", "gegenkonto iban", "empfaenger iban")
        private val reference = listOf("referenz", "kundenreferenz", "end to end referenz", "endtoendid", "bankreferenz")
        private val ownIban = listOf("konto iban", "kontonummer iban", "eigene iban")

        private fun List<String>.column(aliases: List<String>) = aliases.firstNotNullOfOrNull { alias -> indexOf(alias).takeIf { it >= 0 } } ?: -1
        private fun header(cells: List<String>) = cells.map(BankImportParser::normalizeHeader)

        /** Bisherige Erkennung: Kopf in der ersten Zeile, vierstelliges Jahr. */
        fun plain(text: String): BankCsvLayout {
            val lines = text.replace("\r\n", "\n").replace('\r', '\n').lines().withIndex().filter { it.value.isNotBlank() }
            require(lines.size >= 2) { "CSV enthält keine Buchungen." }
            val delimiter = delimiter(lines.first().value)
            val rows = lines.map { BankCsvRow(it.index + 1, BankImportParser.splitCsvLine(it.value, delimiter)) }
            val names = header(rows.first().cells)
            val party = names.column(party)
            return BankCsvLayout(rows.drop(1), names.column(booking), names.column(value), names.column(purpose), names.column(amount),
                names.column(debit), names.column(credit), names.column(currency), names.column(iban), names.column(reference),
                names.column(ownIban), party, party)
        }

        /** Exporte deutscher Banken mit Vorspann, zweistelligem Jahr und eigenen Spaltennamen; null ohne erkennbare Tabelle. */
        fun bank(text: String): BankCsvLayout? {
            listOf(';', '\t', ',').forEach { delimiter ->
                val all = records(text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n'), delimiter)
                val start = all.take(40).indexOfFirst { row ->
                    val names = header(row.cells)
                    names.column(bankBooking) >= 0 && (names.column(bankAmount) >= 0 || names.column(debit) >= 0 || names.column(credit) >= 0)
                }
                if (start >= 0) return bank(all, start)
            }
            return null
        }

        private val bankBooking = booking + "buchung"
        private val bankAmount = amount + listOf("betrag eur", "betrag in eur", "umsatz eur", "umsatz in eur", "amount eur")
        private val bankParty = party + listOf("beguenstigter zahlungspflichtiger", "beguenstigter auftraggeber", "name zahlungsbeteiligter",
            "auftraggeber beguenstigter", "empfaenger auftraggeber", "sender empfaenger", "partner name", "payee")

        private fun bank(all: List<BankCsvRow>, start: Int): BankCsvLayout {
            val names = header(all[start].cells)
            // Sparkasse: „Auftragskonto“ ist das eigene Konto, „Kontonummer/IBAN“ das der Gegenpartei.
            val own = names.column(listOf("auftragskonto", "iban auftragskonto", "iban kontoinhaber"))
            val party = names.column(bankParty)
            val payer = names.column(listOf("zahlungspflichtige r", "zahlungspflichtiger"))
            val payee = names.column(listOf("zahlungsempfaenger in", "zahlungsempfaenger"))
            val both = payer >= 0 && payee >= 0
            val head = all.take(start).flatMap { it.cells }.flatMap { cell ->
                Regex("DE\\d{20}").findAll(cell.filterNot(Char::isWhitespace).uppercase()).map { it.value }.toList()
            }.distinct()
            return BankCsvLayout(all.drop(start + 1), names.column(bankBooking),
                names.column(value + listOf("wertstellungsdatum", "wertstellung valuta", "valuta", "wert")),
                names.column(purpose + listOf("payment reference", "vorgang")), names.column(bankAmount), names.column(debit), names.column(credit),
                names.column(currency), names.column(iban + listOf("iban zahlungsbeteiligter", "iban beguenstigter auftraggeber", "partner iban") + if (own >= 0) listOf("kontonummer iban", "kontonummer") else emptyList()),
                names.column(reference + listOf("kundenreferenz end to end", "end to end id")),
                if (own >= 0) own else names.column(ownIban),
                if (both) payer else party, if (both) payee else party,
                head.singleOrNull().orEmpty(), names.column(listOf("status", "info")),
                own >= 0 && "kontonummer iban" in names, tolerant = true)
        }

        private fun delimiter(line: String): Char = listOf(';', '\t', ',').maxByOrNull { candidate -> line.count { it == candidate } } ?: ';'

        /** Zeilen mit ihrer Nummer in der Datei; ein Verwendungszweck in Anführungszeichen darf umbrechen. */
        private fun records(text: String, delimiter: Char): List<BankCsvRow> {
            val lines = text.lines()
            val result = mutableListOf<BankCsvRow>()
            val open = { from: Int, to: Int -> (from..to).sumOf { line -> lines[line].count { it == '"' } } % 2 != 0 }
            val newBooking = Regex("^\\s*\"?\\d{1,4}[./-]\\d{1,2}[./-]\\d{2,4}\"?\\s*" + Regex.escape(delimiter.toString()))
            var index = 0
            while (index < lines.size) {
                var end = index
                // Ein einzelnes Anführungszeichen im Text darf keine folgende Buchung verschlucken.
                while (open(index, end) && end - index < 20 && end + 1 < lines.size && !newBooking.containsMatchIn(lines[end + 1])) end++
                if (open(index, end)) end = index
                val record = lines.subList(index, end + 1).joinToString(" ")
                if (record.isNotBlank()) result += BankCsvRow(index + 1, BankImportParser.splitCsvLine(record, delimiter))
                index = end + 1
            }
            return result
        }
    }
}
