package com.example.data

import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.Charset

/** Nachgebaute Exporte deutscher Banken; alle Namen und Konten sind erfunden. */
class BankCsvFormatTest {
    private val own = "DE02120300000000202051"
    private val other = "DE89370400440532013000"

    @Test fun sparkasseShortYearsAndOwnAccountColumn() {
        val text = "\"Auftragskonto\";\"Buchungstag\";\"Valutadatum\";\"Buchungstext\";\"Verwendungszweck\";\"Glaeubiger ID\";\"Mandatsreferenz\";\"Kundenreferenz (End-to-End)\";\"Beguenstigter/Zahlungspflichtiger\";\"Kontonummer/IBAN\";\"BIC (SWIFT-Code)\";\"Betrag\";\"Waehrung\";\"Info\"\n" +
            "\"$own\";\"01.12.26\";\"02.12.26\";\"GUTSCHR. UEBERWEISUNG\";\"Miete Dezember\";\"\";\"\";\"REF1\";\"Jörg Müller\";\"$other\";\"X\";\"1.050,50\";\"EUR\";\"Umsatz gebucht\"\n" +
            "\"$own\";\"03.12.26\";\"\";\"LASTSCHRIFT\";\"Abschlag\";\"\";\"\";\"\";\"Stadtwerke\";\"DE75512108001245126199\";\"X\";\"-84,50\";\"EUR\";\"Umsatz vorgemerkt\"\n" +
            "\"$own\";\"04.12.26\";\"04.12.26\";\"LASTSCHRIFT\";\"Abschlag\";\"\";\"\";\"\";\"Stadtwerke\";\"DE75512108001245126199\";\"X\";\"-84,50\";\"EUR\";\"Umsatz gebucht\"\n"
        val bytes = text.toByteArray(Charset.forName("windows-1252"))
        val batch = BankImportParser.parseCsv(BankImportFile.decode(bytes))
        assertEquals(own, batch.account.iban)
        assertEquals(1, batch.skippedRows); assertEquals(0, batch.errorRows)
        val (rent, cost) = batch.transactions
        assertEquals("2026-12-01", rent.bookingDate); assertEquals("2026-12-02", rent.valueDate); assertEquals(1050.5, rent.amount, .001)
        assertEquals("Jörg Müller", rent.counterparty); assertEquals(other, rent.counterpartyIban)
        assertEquals("Miete Dezember", rent.purpose); assertEquals("REF1", rent.bankReference)
        assertEquals(-84.5, cost.amount, .001)
    }

    @Test fun dkbPreambleAndPartyDependsOnDirection() {
        val batch = BankImportParser.parseCsv("\uFEFF\"Girokonto\";\"$own\"\n\"Zeitraum:\";\"01.12.2026 - 24.12.2026\"\n\"Kontostand vom 24.12.2026:\";\"3.000,00 €\"\n\"\"\n" +
            "\"Buchungsdatum\";\"Wertstellung\";\"Status\";\"Zahlungspflichtige*r\";\"Zahlungsempfänger*in\";\"Verwendungszweck\";\"Umsatztyp\";\"IBAN\";\"Betrag (€)\";\"Gläubiger-ID\";\"Mandatsreferenz\";\"Kundenreferenz\"\n" +
            "\"01.12.26\";\"01.12.26\";\"Gebucht\";\"Mieter Test\";\"Eigentümer\";\"Miete\";\"Eingang\";\"$other\";\"950\";\"\";\"\";\"\"\n" +
            "\"02.12.26\";\"02.12.26\";\"Gebucht\";\"Eigentümer\";\"Hausverwaltung\";\"Hausgeld\";\"Ausgang\";\"$other\";\"-1.250,00\";\"\";\"\";\"\"\n")
        assertEquals(own, batch.account.iban)
        assertEquals(listOf("Mieter Test", "Hausverwaltung"), batch.transactions.map { it.counterparty })
        assertEquals(listOf(950.0, -1250.0), batch.transactions.map { it.amount })
    }

    @Test fun ingPreambleWithSpacedIban() {
        val batch = BankImportParser.parseCsv("Umsatzanzeige;Datei erstellt am: 24.12.2026 10:00\n\nIBAN;DE02 1203 0000 0000 2020 51\nKontoname;Girokonto\nBank;ING\n\nIn der CSV-Datei finden Sie alle bereits gebuchten Umsätze.\n\n" +
            "Buchung;Wertstellungsdatum;Auftraggeber/Empfänger;Buchungstext;Verwendungszweck;Saldo;Währung;Betrag;Währung\n" +
            "01.12.2026;01.12.2026;Mieter Test;Gutschrift;Miete;5.000,00;EUR;950,00;EUR\n")
        assertEquals(own, batch.account.iban)
        batch.transactions.single().let { assertEquals("Mieter Test", it.counterparty); assertEquals("Miete", it.purpose); assertEquals(950.0, it.amount, .001); assertEquals("2026-12-01", it.valueDate) }
    }

    @Test fun comdirectPendingRowsAndFooterAreNoErrors() {
        val batch = BankImportParser.parseCsv(";\n\"Umsätze Girokonto\";\"Zeitraum: 30 Tage\";\n\n\"Buchungstag\";\"Wertstellung (Valuta)\";\"Vorgang\";\"Buchungstext\";\"Umsatz in EUR\";\n" +
            "\"offen\";\"--\";\"Kartenverfügung\";\"Baumarkt\";\"-10,00\";\n\"01.12.2026\";\"02.12.2026\";\"Lastschrift\";\"Versicherung\";\"-120,00\";\n\"Alter Kontostand\";\"5.000,00 EUR\";\n")
        assertEquals(-120.0, batch.transactions.single().amount, .001); assertEquals("Versicherung", batch.transactions.single().purpose)
        assertEquals(0, batch.errorRows); assertEquals(2, batch.skippedRows)
        assertEquals("Ohne eigene IBAN muss das Konto gewählt werden", "", batch.account.accountId)
    }

    @Test fun englishCommaFileAndLineBreakInsidePurpose() {
        val batch = BankImportParser.parseCsv("\"Booking Date\",\"Value Date\",\"Partner Name\",\"Partner Iban\",Type,\"Payment Reference\",\"Account Name\",\"Amount (EUR)\"\n" +
            "2026-12-01,2026-12-01,\"Mieter, Test\",$other,Credit,\"Miete\nDezember\",Main,950.00\n2026-12-02,2026-12-02,Shop,,Debit,\"5\"\" Rohr\",Main,-12.30\n")
        assertEquals(listOf("Mieter, Test", "Shop"), batch.transactions.map { it.counterparty })
        assertEquals("Miete Dezember", batch.transactions.first().purpose); assertEquals(-12.3, batch.transactions.last().amount, .001)
    }

    @Test fun strayQuoteNeverSwallowsTheNextBooking() {
        val batch = BankImportParser.parseCsv("Vorspann\nBuchungstag;Betrag;Verwendungszweck\n01.12.26;-5,00;Rohr 5\" lang\n02.12.26;-6,00;Rohr 6\" lang\n03.12.26;-7,00;Rest\n")
        assertEquals(listOf(-5.0, -6.0, -7.0), batch.transactions.map { it.amount })
    }

    @Test fun filesReadBeforeKeepTheirTransactionIds() {
        // Volksbank-Spalten wurden schon bisher ohne Namen gelesen; ein erneuter Import darf nichts doppelt anlegen.
        val batch = BankImportParser.parseCsv("Bezeichnung Auftragskonto;IBAN Auftragskonto;Buchungstag;Valutadatum;Name Zahlungsbeteiligter;Verwendungszweck;Betrag;Waehrung\nKonto;$own;01.12.2026;01.12.2026;Mieter Test;Miete;950,00;EUR\n")
        val tx = batch.transactions.single()
        assertEquals("", batch.account.accountId)
        assertEquals(BankTransactionIdentity.transactionId("", "2026-12-01", "2026-12-01", 950.0, "EUR", "", "", "Miete", ""), tx.transactionId)
    }

    @Test fun invalidShortDatesStayErrors() {
        val error = assertThrows(IllegalArgumentException::class.java) { BankImportParser.parseCsv("Vorspann\nBuchungstag;Betrag\n30.02.26;1,00\n") }
        assertTrue(error.message!!.contains("Zeile 3")); assertTrue(error.message!!.contains("30.02.26"))
    }

    @Test fun otherFileTypesGetAnUnderstandableReason() {
        assertTrue(BankImportFile.unsupportedReason("%PDF-1.7".toByteArray())!!.contains("PDF"))
        assertTrue(BankImportFile.unsupportedReason("PK\u0003\u0004 [Content_Types].xml".toByteArray())!!.contains("Excel"))
        assertTrue(BankImportFile.unsupportedReason(":20:STARTUMS\r\n:25:123".toByteArray())!!.contains("MT940"))
        assertTrue(BankImportFile.unsupportedReason(byteArrayOf(-1, -40, -1, -32))!!.contains("Bild"))
        assertNotNull(BankImportFile.unsupportedReason(ByteArray(0)))
        assertNull(BankImportFile.unsupportedReason("Buchungstag;Betrag".toByteArray()))
        assertNull(BankImportFile.unsupportedReason("PK\u0003\u0004 camt.xml".toByteArray()))
    }
}
