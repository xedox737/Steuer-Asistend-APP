package com.example.assistent

import com.example.app.belege.Belegzuordnung
import androidx.room.withTransaction
import com.example.ui.*
import com.example.assistent.regeln.*
import com.example.app.bank.*
import com.example.app.belege.BelegErkennen
import com.example.app.belege.BelegText
import com.example.data.*
import kotlin.math.abs

/** Was der Bestand über eine Buchung verrät, mit denselben Regeln wie auf der Bankseite. Liest nur. */
internal class BuchungswissenQuelle(
    private val belege: List<Receipt>, private val buchungen: List<BankTransaction>, private val links: List<BankReceiptLink>, konten: List<BankAccount>,
    private val darlehen: List<Loan>, private val regeln: List<BankLearningRule>, private val zugeordnet: Set<String>, private val erkennen: BelegErkennen, bekannt: () -> BelegErkennen.Eingabe
) {
    private fun iban(text: String) = text.filterNot(Char::isWhitespace).uppercase()
    private val kontoNachId = konten.associateBy { it.accountId }
    private val verknuepft = links.mapTo(mutableSetOf()) { it.transactionId }
    /** Schon eingeordnete Buchungen zählen wie frühere Belege; mit Beleg zählt nur dieser. Belege ohne Immobilie sind noch nicht zugeordnet und zeigen nichts. */
    private val bekannt by lazy {
        val stand = bekannt()
        stand.copy(belege = stand.belege.filter { it.propertyId.isNotBlank() } + buchungen.filter { it.category.isNotBlank() && it.transactionId !in verknuepft && it.classification == BankTransactionClassification.NORMAL }.mapIndexed { i, b -> alsBeleg(b, -1 - i) })
    }
    private val nachBetrag by lazy { belege.groupBy { cent(it.bruttobetrag) } }
    private fun cent(betrag: Double) = Math.round(abs(betrag) * 100)

    private fun alsBeleg(b: BankTransaction, id: Int) = Receipt(id = id, aussteller = b.counterparty, datum = b.bookingDate, uhrzeit = "", bruttobetrag = b.absoluteAmount, hauptkategorie = b.category,
        unterkategorie = b.subcategory, kontoNr = "", beschreibung = b.purpose, propertyId = b.propertyId)

    fun wissen(b: BankTransaction): Buchungswissen {
        if (b.transactionId in verknuepft || b.transactionId in zugeordnet) return Buchungswissen(verbunden = true)
        val beleg = beleg(b); val gegen = gegenbuchung(b)
        return Buchungswissen(if (b.isIncome) Belegzuordnung() else zuordnung(b), beleg?.first, beleg?.second.orEmpty(), beleg?.third == true, gegen?.first, gegen?.second == true, rate(b))
    }

    /** Nur mit genau gleichem Betrag und wenn kein zweiter Beleg ebenso gut passt. */
    private fun beleg(b: BankTransaction): Triple<Receipt, String, Boolean>? {
        val gleiche = nachBetrag[cent(b.amount)] ?: return null
        val nachId = gleiche.associateBy { it.id }
        val treffer = BankReceiptMatcher.rankReceipts(b, gleiche, links).map { BankRuleScoring.enhance(it, b, nachId.getValue(it.receiptId), regeln) }.sortedByDescending { it.score }
        val beste = treffer.firstOrNull()?.takeIf { it.score >= 65 && treffer.getOrNull(1)?.score != it.score } ?: return null
        val beleg = nachId.getValue(beste.receiptId)
        return if (BelegVorschlagen.gesperrt(beleg) != null) null else Triple(beleg, beste.reasons.joinToString(", ", postfix = ".").replaceFirstChar(Char::uppercase),
            beste.score >= SICHER && "Zahlungspartner passt" in beste.reasons && buchungen.none { it.transactionId != b.transactionId && cent(it.amount) == cent(b.amount) && it.isIncome == b.isIncome &&
                it.transactionId !in verknuepft && it.transactionId !in zugeordnet && BelegText.nameOhneRechtsform(it.counterparty) == BelegText.nameOhneRechtsform(b.counterparty) })
    }

    /** Zweiter Wert: Die IBAN zeigt, dass das Geld zwischen eigenen Konten floss. */
    private fun gegenbuchung(b: BankTransaction): Pair<BankTransaction, Boolean>? {
        val eigene = iban(kontoNachId[b.accountId]?.iban.orEmpty())
        val treffer = BankTransferMatcher.suggestions(b, buchungen.filter { it.accountId != b.accountId && cent(it.amount) == cent(b.amount) && it.transactionId !in verknuepft && it.transactionId !in zugeordnet &&
            it.linkedTransferTransactionId.isBlank() && BankTransferPairPolicy.canConfirm(b, it) }).filter { it.score >= 88 }.mapNotNull { gefunden -> buchungen.firstOrNull { it.transactionId == gefunden.counterTransactionId } }
        fun sicher(g: BankTransaction) = iban(kontoNachId[g.accountId]?.iban.orEmpty()).let { it.isNotEmpty() && it == iban(b.counterpartyIban) } || eigene.isNotEmpty() && eigene == iban(g.counterpartyIban)
        return treffer.filter(::sicher).singleOrNull()?.let { it to true } ?: treffer.singleOrNull()?.let { it to false }
    }

    private fun rate(b: BankTransaction): String {
        if (b.isIncome) return ""
        // Der volle Vergleich schaut in alle Buchungen; das lohnt nur, wenn der Betrag nahe liegt.
        val nahe = darlehen.filter { abs(it.monatlicheRate - b.absoluteAmount) <= maxOf(5.0, it.monatlicheRate * .1) }
        val beste = if (nahe.isEmpty()) null else BankLoanMatcher.suggestions(b, nahe, kontoNachId[b.accountId], buchungen, regeln).firstOrNull()
        return beste?.let { b -> nahe.firstOrNull { it.id == b.loanId } }?.let { it.bezeichnung.ifBlank { it.bank }.ifBlank { "Darlehen" } }.orEmpty()
    }

    private fun zuordnung(b: BankTransaction): Belegzuordnung {
        // Bei nur einer Immobilie gehört trotzdem nicht jede Zahlung vom Konto dazu.
        val gefunden = erkennen.zuordnen(alsBeleg(b, Int.MIN_VALUE), bekannt).let { if (it.hauptkategorie.isEmpty() && bekannt.objekte.size == 1) it.copy(propertyId = "", unitId = "", grundOrt = "", ortSicher = false) else it }.let { z ->
            // Die Texte sprechen vom Beleg; hier stand es im Verwendungszweck.
            z.copy(grundOrt = z.grundOrt.replace("steht im Beleg", "steht im Verwendungszweck"), grundKategorie = z.grundKategorie.replace("aus dem Belegtext", "aus dem Verwendungszweck"))
        }
        val regel = BankRuleEngine.evaluate(b, regeln).takeUnless { it.hasConflict }?.suggestions?.firstOrNull()?.let { s -> regeln.firstOrNull { it.ruleId == s.ruleId } }?.takeIf { it.receiptCategoryTarget.isNotBlank() }
        return if (regel == null) gefunden else gefunden.copy(hauptkategorie = regel.receiptCategoryTarget, unterkategorie = regel.receiptSubcategoryTarget, grundKategorie = "Deine Bankregel „${regel.displayName}“.", kategorieSicher = true)
    }

    private companion object { /** Ab hier nennt auch die Bankseite einen Treffer „hoch“. */ const val SICHER = 85 }
}

/** Führt Vorschläge mit den Aktionen des Bankmoduls aus; [danach] läuft nach jeder gespeicherten Änderung. */
internal class BankVorschlagsablage(private val database: AppDatabase, private val bank: Bankbuchungen, private val belege: Belegbestand, private val danach: () -> Unit) : Buchungsablage {
    override suspend fun buchung(id: String) = database.bankDao().getTransaction(id)
    override suspend fun <T> zusammen(block: suspend () -> T): T = database.withTransaction { block() }.also { danach() }

    override suspend fun sperre(transactionId: String, belegId: Int?): String? =
        (database.bankDao().getLinksForTransaction(transactionId).map { it.receiptId } + listOfNotNull(belegId)).firstNotNullOfOrNull { id ->
            belege.beleg(id)?.let(BelegVorschlagen::gesperrt)?.let { "Der Beleg dazu ist schon für DATEV freigegeben oder exportiert. Das änderst nur du selbst." }
        }

    private fun BankErgebnis.pruefen() { if (this is BankErgebnis.Abgelehnt) throw AenderungAbgelehnt(hinweis.ifBlank { "Das passt nicht mehr zusammen. Bitte frag noch einmal." }) }

    override suspend fun aendern(vorschlag: Buchungsvorschlag, selbst: Boolean): Belegverbindung? {
        val v = vorschlag; val id = v.transactionId
        if (v.propertyId != v.alt.propertyId || v.unitId != v.alt.unitId || v.kategorie != v.alt.kategorie to v.alt.unterkategorie)
            bank.zuordnen.ausfuehren(BuchungZuordnen.Eingabe(id, v.propertyId, v.unitId, v.kategorie.first, v.kategorie.second)).pruefen()
        val verbindung = v.belegId?.let { belegId ->
            val vorher = belege.beleg(belegId) ?: throw AenderungAbgelehnt("Dieser Beleg ist nicht mehr vorhanden.")
            bank.belegZuordnen.ausfuehren(BelegZuordnen.Eingabe(id, belegId, bestaetigt = !selbst)).pruefen()
            Belegverbindung(BankLinkPolicy.linkId(id, vorher.id, vorher.internalId), belegId, Zahlungsartstand(vorher.zahlungsart, vorher.zahlungsartQuelle, vorher.zahlungsartConfidence))
        }
        when (v.art) {
            Buchungsart.UMBUCHUNG -> (v.gegenbuchungId?.let { bank.umbuchungVerbinden.ausfuehren(UmbuchungVerbinden.Eingabe(id, it)) }
                ?: bank.einordnen.ausfuehren(BuchungEinordnen.Eingabe(id, BankTransactionClassification.TRANSFER))).pruefen()
            Buchungsart.PRIVAT -> bank.einordnen.ausfuehren(BuchungEinordnen.Eingabe(id, BankTransactionClassification.PRIVATE_IGNORED)).pruefen()
            Buchungsart.ZUORDNEN, Buchungsart.BELEG -> if (v.erledigt) bank.pruefstandSetzen.ausfuehren(PruefstandSetzen.Eingabe(id, true)).pruefen()
        }
        return verbindung
    }

    override suspend fun zuruecksetzen(buchungen: List<BankTransaction>, verbindung: Belegverbindung?) {
        verbindung?.let { v ->
            bank.belegLoesen.ausfuehren(v.linkId).pruefen()
            // Das Lösen kennt die alte Zahlungsart nicht und setzt sie auf „Unbekannt“.
            belege.beleg(v.belegId)?.takeIf { it.zahlungsartQuelle == "UNBEKANNT" }
                ?.let { belege.speichern(it.copy(zahlungsart = v.zahlungsart.art, zahlungsartQuelle = v.zahlungsart.quelle, zahlungsartConfidence = v.zahlungsart.sicherheit)) }
        }
        // Kam danach noch ein Beleg, eine Miete oder eine Rate dazu, passt der alte Stand nicht mehr.
        val spaeter = buchungen.any { database.bankDao().getLinksForTransaction(it.transactionId).isNotEmpty() } ||
            buchungen.map { it.transactionId }.toSet().let { ids -> database.bankRentAssignmentDao().getAll().any { it.transactionId in ids } || database.bankLoanAssignmentDao().getAll().any { it.transactionId in ids } }
        if (spaeter) throw AenderungAbgelehnt("Die Buchung wurde danach noch einmal geändert. Sie bleibt, wie sie jetzt ist.")
        bank.zuruecksetzen.ausfuehren(buchungen).pruefen()
    }
}
