package com.example.app.bank

import androidx.room.withTransaction
import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.data.*
import java.time.Instant

/** Belege, soweit der Bankabgleich sie braucht. Die Aktionen kennen nur diese Schnittstelle. */
interface Belegbestand {
    suspend fun beleg(id: Int): Receipt?
    suspend fun speichern(beleg: Receipt)
    /** Stabile ID der Einheit, zu der der Beleg gehört, sonst leer. */
    fun unitId(beleg: Receipt): String
}

enum class BankFehler { BUCHUNG_FEHLT, BELEG_FEHLT, DARLEHEN_FEHLT, ZUORDNUNG_FEHLT, PASST_NICHT }

sealed interface BankErgebnis {
    /** [vorher] sind die geänderten Buchungen im alten Stand, damit sich die Änderung protokollieren und zurücknehmen lässt. */
    data class Geaendert(val vorher: List<BankTransaction>, val uebersprungen: Int = 0) : BankErgebnis
    /** Status nach der Aktion; er bleibt gleich, wenn vorhandene Zuordnungen ihn vorgeben. */
    data class Status(val status: String) : BankErgebnis
    data class DarlehenZugeordnet(val zuordnung: BankLoanAssignment, val vorher: BankLoanAssignment?) : BankErgebnis
    data class Abgelehnt(val fehler: BankFehler, val hinweis: String = "") : BankErgebnis
}

/** Alle Aktionen des Bankmoduls auf vorhandenen Buchungen. Keine davon gibt etwas für DATEV oder die Steuer frei. */
class Bankbuchungen(database: AppDatabase, belege: Belegbestand, jetzt: () -> Instant = Instant::now) {
    private val ablage = Bankablage(database, jetzt)
    val einordnen = BuchungEinordnen(ablage)
    val zuordnen = BuchungZuordnen(ablage)
    val pruefstandSetzen = PruefstandSetzen(ablage)
    val zurPruefungMarkieren = ZurPruefungMarkieren(ablage)
    val wiederOeffnen = BuchungWiederOeffnen(ablage)
    val mehrereAendern = MehrereAendern(ablage)
    val zuruecksetzen = BuchungenZuruecksetzen(ablage)
    val umbuchungVerbinden = UmbuchungVerbinden(ablage)
    val umbuchungLoesen = UmbuchungLoesen(ablage)
    val belegZuordnen = BelegZuordnen(ablage, belege)
    val belegLoesen = BelegLoesen(ablage, belege)
    val belegbetragAendern = BelegbetragAendern(ablage)
    val darlehenZuordnen = DarlehenZuordnen(ablage)
    val darlehenLoesen = DarlehenLoesen(ablage)
}

/** Immobilie, Einheit und Kategorie einer Buchung, die noch keinen Beleg hat. Offen bleibt sie trotzdem. */
class BuchungZuordnen internal constructor(private val ablage: Bankablage) : Aktion<BuchungZuordnen.Eingabe, BankErgebnis> {
    data class Eingabe(val transactionId: String, val propertyId: String, val unitId: String, val kategorie: String, val unterkategorie: String)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val buchung = buchung(eingabe.transactionId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        bank.upsertTransaction(buchung.copy(propertyId = eingabe.propertyId, unitId = eingabe.unitId, category = eingabe.kategorie, subcategory = eingabe.unterkategorie, updatedAt = zeit()))
        BankErgebnis.Geaendert(listOf(buchung))
    }
}

/** Privat, Umbuchung oder normale Zahlung. */
class BuchungEinordnen internal constructor(private val ablage: Bankablage) : Aktion<BuchungEinordnen.Eingabe, BankErgebnis> {
    /** [art] ist ein Wert aus [BankTransactionClassification]. */
    data class Eingabe(val transactionId: String, val art: String)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val buchung = buchung(eingabe.transactionId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        val gegenbuchung = buchung.linkedTransferTransactionId.takeIf { it.isNotBlank() && eingabe.art != BankTransactionClassification.TRANSFER }
            ?.let { buchung(it) }?.takeIf { it.linkedTransferTransactionId == buchung.transactionId }
        // Die Gegenbuchung bleibt Umbuchung, verliert aber den Verweis auf eine Buchung, die keine mehr ist.
        gegenbuchung?.let { einordnung(it.transactionId, BankTransactionClassification.TRANSFER) }
        einordnung(buchung.transactionId, eingabe.art)
        BankErgebnis.Geaendert(listOfNotNull(buchung, gegenbuchung))
    }

    private suspend fun Bankablage.einordnung(id: String, art: String) =
        einordnungSpeichern(BankClassificationPolicy.classify(transactionId = id, classification = art, now = zeit()))
}

/** Persönliche Prüfliste: erledigt oder wieder offen. Der fachliche Status bleibt gleich. */
class PruefstandSetzen internal constructor(private val ablage: Bankablage) : Aktion<PruefstandSetzen.Eingabe, BankErgebnis> {
    data class Eingabe(val transactionId: String, val erledigt: Boolean)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val buchung = buchung(eingabe.transactionId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        bank.updateTransactionReviewState(buchung.transactionId, if (eingabe.erledigt) BankReviewState.DONE else BankReviewState.OPEN, zeit())
        BankErgebnis.Geaendert(listOf(buchung))
    }
}

class ZurPruefungMarkieren internal constructor(private val ablage: Bankablage) : Aktion<String, BankErgebnis> {
    override val stufe = Gefahrenstufe.AENDERN
    /** [eingabe] ist die ID der Buchung. */
    override suspend fun ausfuehren(eingabe: String): BankErgebnis = ablage.aendern {
        BankReviewStatusService(bank, ::zeit).markForReview(eingabe)?.let(BankErgebnis::Status) ?: BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
    }
}

/** Nimmt „Kein Beleg erforderlich“ oder „Zuordnung prüfen“ zurück. */
class BuchungWiederOeffnen internal constructor(private val ablage: Bankablage) : Aktion<String, BankErgebnis> {
    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: String): BankErgebnis = ablage.aendern {
        BankReviewStatusService(bank, ::zeit).reopen(eingabe)?.let(BankErgebnis::Status) ?: BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
    }
}

/** Dieselbe Änderung für eine oder mehrere Buchungen; bereits zugeordnete nur mit [Eingabe.auchZugeordnete]. */
class MehrereAendern internal constructor(private val ablage: Bankablage) : Aktion<MehrereAendern.Eingabe, BankErgebnis> {
    /** [aenderung] ist ein Wert aus [BankBatchAction]. */
    data class Eingabe(
        val transactionIds: Set<String>, val aenderung: String, val propertyId: String = "", val kategorie: String = "", val unterkategorie: String = "",
        val grund: String = "", val auchZugeordnete: Boolean = false
    )

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val ergebnis = BankBatchActionService(database).apply(eingabe.transactionIds, eingabe.aenderung, eingabe.propertyId, eingabe.kategorie,
            eingabe.unterkategorie, eingabe.grund, eingabe.auchZugeordnete)
        BankErgebnis.Geaendert(ergebnis.before, ergebnis.skipped)
    }
}

/** Nimmt die letzte Änderung zurück. */
class BuchungenZuruecksetzen internal constructor(private val ablage: Bankablage) : Aktion<List<BankTransaction>, BankErgebnis> {
    override val stufe = Gefahrenstufe.AENDERN
    /** [eingabe] ist der alte Stand aus [BankErgebnis.Geaendert]. */
    override suspend fun ausfuehren(eingabe: List<BankTransaction>): BankErgebnis = ablage.aendern {
        BankBatchActionService(database).restore(eingabe)
        BankErgebnis.Geaendert(emptyList())
    }
}

/** Verbindet zwei gegenläufige Buchungen auf eigenen Konten zu einer Umbuchung. */
class UmbuchungVerbinden internal constructor(private val ablage: Bankablage) : Aktion<UmbuchungVerbinden.Eingabe, BankErgebnis> {
    data class Eingabe(val transactionId: String, val gegenbuchungId: String)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val erste = buchung(eingabe.transactionId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        val zweite = buchung(eingabe.gegenbuchungId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        if (!BankTransferPairPolicy.canConfirm(erste, zweite)) return@aendern BankErgebnis.Abgelehnt(BankFehler.PASST_NICHT)
        val paar = BankTransferPairPolicy.confirm(erste, zweite, zeit())
        listOf(paar.first, paar.second).forEach { einordnungSpeichern(it) }
        BankErgebnis.Geaendert(listOf(erste, zweite))
    }
}

/** Trennt ein Umbuchungspaar; beide Buchungen bleiben Umbuchungen. */
class UmbuchungLoesen internal constructor(private val ablage: Bankablage) : Aktion<String, BankErgebnis> {
    override val stufe = Gefahrenstufe.KRITISCH
    override suspend fun ausfuehren(eingabe: String): BankErgebnis = ablage.aendern {
        val buchung = buchung(eingabe) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        val gegenbuchung = buchung.linkedTransferTransactionId.takeIf(String::isNotBlank)?.let { buchung(it) }
        val getrennt = BankTransferPairPolicy.unlink(buchung, gegenbuchung, zeit())
        einordnungSpeichern(getrennt.selected)
        getrennt.counterpart?.let { einordnungSpeichern(it) }
        BankErgebnis.Geaendert(listOfNotNull(buchung, gegenbuchung))
    }
}

/** Verknüpft eine Zahlung mit einem vorhandenen Beleg; der Beleg wird nicht kopiert. */
class BelegZuordnen internal constructor(private val ablage: Bankablage, private val belege: Belegbestand) : Aktion<BelegZuordnen.Eingabe, BankErgebnis> {
    data class Eingabe(val transactionId: String, val belegId: Int, /** Falsch, wenn niemand hingesehen hat: Daraus wird nichts gelernt. */ val bestaetigt: Boolean = true)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val buchung = buchung(eingabe.transactionId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        val beleg = belege.beleg(eingabe.belegId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BELEG_FEHLT)
        val anteil = BankLinkPolicy.propose(buchung, beleg, bank.getAllLinks())
        if (!anteil.allowed) return@aendern BankErgebnis.Abgelehnt(BankFehler.PASST_NICHT, anteil.reason)
        bank.upsertLink(BankReceiptLink(linkId = BankLinkPolicy.linkId(buchung.transactionId, beleg.id, beleg.internalId),
            transactionId = buchung.transactionId, receiptId = beleg.id, receiptInternalId = beleg.internalId, allocatedAmount = anteil.amount,
            status = BankLinkStatus.CONFIRMED, source = if (eingabe.bestaetigt) BankLinkSource.NUTZER_BESTAETIGT else BankLinkSource.AUTO_VORSCHLAG, createdAt = zeit()))
        val unitId = belege.unitId(beleg)
        if ((buchung.propertyId.isBlank() && beleg.propertyId.isNotBlank()) || (buchung.unitId.isBlank() && unitId.isNotBlank()))
            bank.upsertTransaction(buchung.copy(propertyId = buchung.propertyId.ifBlank { beleg.propertyId }, unitId = buchung.unitId.ifBlank { unitId }))
        BankPaymentMethodPolicy.fromConfirmedBankMatch(buchung, beleg)?.let {
            belege.speichern(beleg.copy(zahlungsart = it.method, zahlungsartQuelle = it.source, zahlungsartConfidence = it.confidence))
        }
        statusNeuBerechnen(buchung.transactionId)
        if (!eingabe.bestaetigt) return@aendern BankErgebnis.Geaendert(listOf(buchung))
        // Die Bestätigung ist ein Beispiel für die Lernregeln, schaltet aber nie eine Regel ein.
        val regeln = database.bankLearningRuleDao()
        val lernen = BankLearningService(regeln)
        lernen.recordConfirmed(buchung, beleg.copy(unitId = unitId))
        regeln.getActiveRules().filter { BankRuleEngine.score(buchung, it) != null }.forEach { lernen.recordRuleSuccess(it.ruleId) }
        BankErgebnis.Geaendert(listOf(buchung))
    }
}

class BelegLoesen internal constructor(private val ablage: Bankablage, private val belege: Belegbestand) : Aktion<String, BankErgebnis> {
    override val stufe = Gefahrenstufe.KRITISCH
    /** [eingabe] ist die ID der Verknüpfung. */
    override suspend fun ausfuehren(eingabe: String): BankErgebnis = ablage.aendern {
        val link = bank.getLink(eingabe) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.ZUORDNUNG_FEHLT)
        val buchung = buchung(link.transactionId)
        bank.deleteLink(link.linkId)
        statusNeuBerechnen(link.transactionId)
        val beleg = belege.beleg(link.receiptId)
        // Die Zahlungsart stammte nur aus dieser Verknüpfung.
        if (beleg != null && beleg.zahlungsartQuelle.equals("BANKABGLEICH", true) && bank.getLinksForReceipt(link.receiptId, link.receiptInternalId).isEmpty())
            belege.speichern(beleg.copy(zahlungsart = "Unbekannt", zahlungsartQuelle = "UNBEKANNT", zahlungsartConfidence = 0.0))
        BankErgebnis.Geaendert(listOfNotNull(buchung))
    }
}

/** Ändert, welcher Teil einer Zahlung zu einem verknüpften Beleg gehört. */
class BelegbetragAendern internal constructor(private val ablage: Bankablage) : Aktion<BelegbetragAendern.Eingabe, BankErgebnis> {
    data class Eingabe(val linkId: String, val betrag: Double)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val link = bank.getLink(eingabe.linkId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.ZUORDNUNG_FEHLT)
        val vorher = listOfNotNull(buchung(link.transactionId))
        val ergebnis = BankPhase2DService(database).changeAllocation(eingabe.linkId, eingabe.betrag, explicitlyConfirmed = true)
        if (ergebnis.success) BankErgebnis.Geaendert(vorher) else BankErgebnis.Abgelehnt(BankFehler.PASST_NICHT, ergebnis.message)
    }
}

/** Ordnet eine Zahlung einem Darlehen zu. Zins und Tilgung werden nur rechnerisch vorgeschlagen, nicht verbucht. */
class DarlehenZuordnen internal constructor(private val ablage: Bankablage) : Aktion<DarlehenZuordnen.Eingabe, BankErgebnis> {
    /** Ohne [zahlungsart] (Wert aus [BankLoanPaymentType]) gilt die erkannte. */
    data class Eingabe(val transactionId: String, val darlehenId: Int, val zahlungsart: String? = null)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): BankErgebnis = ablage.aendern {
        val buchung = buchung(eingabe.transactionId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.BUCHUNG_FEHLT)
        val darlehen = database.loanDao().getLoanById(eingabe.darlehenId) ?: return@aendern BankErgebnis.Abgelehnt(BankFehler.DARLEHEN_FEHLT)
        val vorschlag = BankLoanMatcher.score(buchung, darlehen, bank.getAccount(buchung.accountId), bank.getAllTransactions(),
            database.bankLearningRuleDao().getAllRules())
        val art = eingabe.zahlungsart ?: vorschlag.paymentType
        val aufteilung = if (art == BankLoanPaymentType.REGULAERE_RATE)
            BankLoanSplitProposer.propose(darlehen, buchung.absoluteAmount, vorschlag.period) else null
        val vorher = database.bankLoanAssignmentDao().getForTransaction(buchung.transactionId)
        BankErgebnis.DarlehenZugeordnet(BankLoanAssignmentService(database.bankLoanAssignmentDao(), bank, ::zeit)
            .confirm(buchung, darlehen, vorschlag, art, aufteilung), vorher)
    }
}

class DarlehenLoesen internal constructor(private val ablage: Bankablage) : Aktion<String, BankErgebnis> {
    override val stufe = Gefahrenstufe.KRITISCH
    /** [eingabe] ist die ID der Buchung. */
    override suspend fun ausfuehren(eingabe: String): BankErgebnis = ablage.aendern {
        val dao = database.bankLoanAssignmentDao()
        if (dao.getForTransaction(eingabe) == null) return@aendern BankErgebnis.Abgelehnt(BankFehler.ZUORDNUNG_FEHLT)
        val vorher = listOfNotNull(buchung(eingabe))
        dao.deleteForTransaction(eingabe)
        statusNeuBerechnen(eingabe)
        BankErgebnis.Geaendert(vorher)
    }
}

/** Einziger Schreibweg des Moduls: von der Sicherung überwacht und je Aktion ganz oder gar nicht. */
internal class Bankablage(val database: AppDatabase, private val jetzt: () -> Instant) {
    val bank: BankDao get() = database.bankDao()
    fun zeit(): String = jetzt().toString()

    suspend fun <T> aendern(block: suspend Bankablage.() -> T): T =
        OfflineBackupCoordinator.shared.beginWrite().use { database.withTransaction { block() } }

    suspend fun buchung(id: String): BankTransaction? = bank.getTransaction(id)

    suspend fun einordnungSpeichern(neu: BankTransactionClassificationRecord) = bank.updateTransactionClassification(transactionId = neu.transactionId,
        classification = neu.classification, transferCounterAccountId = neu.transferCounterAccountId,
        linkedTransferTransactionId = neu.linkedTransferTransactionId, reviewState = neu.reviewState, updatedAt = zeit())

    suspend fun statusNeuBerechnen(id: String) {
        val buchung = buchung(id) ?: return
        val darlehen = database.bankLoanAssignmentDao().getForTransaction(id)
        val ohneDarlehen = BankTransactionSplitPolicy.statusFor(buchung, bank.getLinksForTransaction(id), database.bankRentAssignmentDao().getForTransaction(id))
        val status = when {
            // Eine Darlehenszuordnung deckt die ganze Zahlung ab, auch wenn ein Beleg wieder gelöst wird.
            darlehen == null || ohneDarlehen == BankReconciliationStatus.NO_RECEIPT_REQUIRED -> ohneDarlehen
            darlehen.status == BankLoanAssignmentStatus.CONFIRMED -> BankReconciliationStatus.MATCHED
            else -> BankReconciliationStatus.REVIEW
        }
        if (status != buchung.reconciliationStatus) bank.updateTransactionStatus(id, status, "", zeit())
    }
}
