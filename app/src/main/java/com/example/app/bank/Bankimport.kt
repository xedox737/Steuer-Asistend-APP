package com.example.app.bank

import androidx.room.withTransaction
import com.example.data.*

data class Importzahl(val neu: Int, val dubletten: Int, val anderesFormat: Int)

/** Gelesene Kontoauszüge; bei einem ZIP mit dem Bericht je Datei. */
data class Importinhalt(val auszuege: List<BankImportBatch>, val zip: BankZipParsedImport? = null)

/**
 * Kontoauszüge (CSV, CAMT.052/053 V8 oder ZIP) lesen und speichern. Lesen ändert nichts; Speichern legt jede Buchung höchstens einmal an.
 * Nicht lesbare Dateien melden den Grund als [IllegalArgumentException] mit einem Text für den Nutzer.
 */
class Bankimport(private val database: AppDatabase) {
    suspend fun lesen(datei: String, inhalt: ByteArray, zeit: String): Importinhalt {
        BankImportFile.unsupportedReason(inhalt)?.let { throw IllegalArgumentException(it) }
        if (BankZipImportParser.looksLikeZip(inhalt)) {
            val zip = BankZipImportParser.parse(zipBytes = inhalt, zipFileName = datei, importedAt = zeit)
            if (zip.batches.isEmpty()) {
                val gruende = zip.entryReports.filter { it.status != "IGNORED" }.map { it.message }.distinct().take(3).joinToString(" ")
                throw IllegalArgumentException("Das ZIP enthält keine lesbaren Umsätze. $gruende\nWähle beim Herunterladen das Format CAMT V8 (XML) oder CSV.")
            }
            return Importinhalt(zip.batches, zip)
        }
        val text = inhalt.toString(Charsets.UTF_8)
        val name = datei.substringBeforeLast('.')
        if (text.trimStart().startsWith("<")) {
            val format = BankCamtV8FormatDetector.detect(text)
            require(format != BankCamtFormat.UNSUPPORTED) { "XML-Format wird nicht unterstützt. Erwartet wird CAMT.052.001.08 oder CAMT.053.001.08." }
            return Importinhalt(listOf(BankImportParser.parseCamtV8(xml = text, fallbackAccountName = name, importedAt = zeit, importFileName = datei,
                importRunId = BankTransactionIdentity.importRunId(format.source, datei, zeit))))
        }
        // Früher mit falschem Zeichensatz gelesene Buchungen behalten ihre IDs, sonst entstünden Dubletten.
        val frueherFalsch = database.bankDao().getAllTransactions().any { '\uFFFD' in it.counterparty || '\uFFFD' in it.purpose }
        return Importinhalt(listOf(BankImportParser.parseCsv(text = if (frueherFalsch) text else BankImportFile.decode(inhalt), fallbackAccountName = name,
            importedAt = zeit, importFileName = datei, importRunId = BankTransactionIdentity.importRunId("CSV", datei, zeit))))
    }

    /** Die Datei nennt kein Konto oder die IBAN gehört zu mehreren angelegten Konten. */
    suspend fun kontoUnklar(auszuege: List<BankImportBatch>): Boolean {
        val konten = database.bankDao().getAllAccounts().map { BankTransactionIdentity.normalizeAccountIdentifier(it.iban) }
        return auszuege.any { auszug ->
            auszug.account.accountId.isBlank() || konten.count { it == BankTransactionIdentity.normalizeAccountIdentifier(auszug.account.iban) } > 1
        }
    }

    /** Ohne [konto] gilt das Konto aus der Datei. */
    suspend fun speichern(auszuege: List<BankImportBatch>, konto: BankAccount? = null): Importzahl =
        OfflineBackupCoordinator.shared.beginWrite().use { database.withTransaction {
            var neu = 0
            var dubletten = 0
            var anderesFormat = 0
            val dao = database.bankDao()
            for (auszug in auszuege) {
                val zugeordnet = BankImportAccountResolver.resolve(auszug, dao.getAllAccounts(), konto)
                dao.upsertAccount(zugeordnet.account)
                val bekannt = BankCrossFormatDuplicates.find(zugeordnet.transactions, dao.getAllTransactions())
                val frisch = zugeordnet.transactions.filter { it.transactionId !in bekannt }
                val angelegt = dao.insertTransactions(frisch).count { it != -1L }
                neu += angelegt
                dubletten += frisch.size - angelegt
                anderesFormat += zugeordnet.transactions.size - frisch.size
            }
            Importzahl(neu, dubletten, anderesFormat)
        } }
}
