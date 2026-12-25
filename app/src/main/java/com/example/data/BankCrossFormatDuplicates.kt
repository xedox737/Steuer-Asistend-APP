package com.example.data

/**
 * Dieselbe Buchung trägt als CSV und als CAMT andere Texte und damit eine andere ID. Damit sie nicht doppelt
 * im Bestand steht, wird jede Buchung eines Formats höchstens einer vorhandenen des anderen Formats zugeordnet:
 * gleiches Konto, gleicher Buchungstag, gleicher Betrag und keine widersprüchliche Gegenkonto-IBAN.
 */
object BankCrossFormatDuplicates {
    private fun isCsv(tx: BankTransaction) = tx.source.equals("CSV", true)
    private fun key(tx: BankTransaction) = Triple(tx.accountId, tx.bookingDate, Math.round(tx.amount * 100))
    private fun iban(tx: BankTransaction) = BankTransactionIdentity.normalizeAccountIdentifier(tx.counterpartyIban)

    /** IDs aus [incoming], die im Bestand schon aus dem anderen Dateiformat stehen. */
    fun find(incoming: List<BankTransaction>, existing: List<BankTransaction>): Set<String> {
        val known = existing.mapTo(HashSet()) { it.transactionId }
        val byKey = existing.groupBy(::key)
        val used = HashSet<String>()
        val result = LinkedHashSet<String>()
        // Zuerst die eindeutigen Paare mit gleicher IBAN, erst danach Buchungen, bei denen sie auf einer Seite fehlt.
        listOf(true, false).forEach { exact ->
            incoming.filter { it.transactionId !in known && it.transactionId !in result }.forEach { tx ->
                byKey[key(tx)].orEmpty().firstOrNull { other ->
                    isCsv(other) != isCsv(tx) && other.transactionId !in used &&
                        if (exact) iban(other) == iban(tx) else iban(other).isBlank() || iban(tx).isBlank()
                }?.let { used += it.transactionId; result += tx.transactionId }
            }
        }
        return result
    }
}
