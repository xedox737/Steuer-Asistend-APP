package com.example.app.mieteingang

import androidx.room.withTransaction
import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.data.*
import java.time.Instant
import java.time.YearMonth

enum class Mietzahlungsstand { KEIN_SOLL, OFFEN, TEILWEISE, BEZAHLT }

/** Miete einer Einheit in einem Monat, aus Mietverlauf, bestätigten Bankbuchungen und Belegen. */
data class Mietstatus(
    val propertyId: String, val unitId: String, val objekt: String, val einheit: String,
    val monat: YearMonth, val soll: Double, val ist: Double, val mieter: List<String>
) {
    val offen: Double get() = (soll - ist).coerceAtLeast(0.0)
    val stand: Mietzahlungsstand get() = when {
        soll <= CENT -> Mietzahlungsstand.KEIN_SOLL
        ist + CENT >= soll -> Mietzahlungsstand.BEZAHLT
        ist <= CENT -> Mietzahlungsstand.OFFEN
        else -> Mietzahlungsstand.TEILWEISE
    }
}

data class Mietverhaeltnis(val referenz: String, val name: String)

/** Das Miet-Soll einer Einheit für einen Monat und alle Mietverhältnisse, denen eine Zahlung gehören kann. */
data class Mietziel(val einheit: String, val soll: Double, val mietverhaeltnisse: List<Mietverhaeltnis>)

/** Zugriff auf Objekte, Einheiten und Mietverläufe. Die Aktionen kennen nur diese Schnittstelle. */
interface Mietdaten {
    suspend fun objektVorhanden(propertyId: String): Boolean
    /** null, wenn es die Einheit in diesem Objekt nicht gibt. */
    suspend fun ziel(propertyId: String, unitId: String, monat: YearMonth): Mietziel?
    suspend fun status(monat: YearMonth, propertyId: String?): List<Mietstatus>
    /** Art der Zahlung laut Auftraggeber und Verwendungszweck. */
    fun zahlungsart(buchung: BankTransaction): String
}

enum class MieteingangFehler {
    BUCHUNG_FEHLT, BETRAG_UNGUELTIG, OBJEKT_FEHLT, MONAT_UNGUELTIG, EINHEIT_FEHLT, MIETVERHAELTNIS_FEHLT, KEIN_SOLL, ZUORDNUNG_FEHLT
}

sealed interface MieteingangErgebnis {
    /** [vorher] ist die ersetzte Zuordnung derselben Buchung, damit sich die Änderung protokollieren und zurücknehmen lässt. */
    data class Zugeordnet(val zuordnung: BankRentAssignment, val vorher: BankRentAssignment?) : MieteingangErgebnis
    data class Geloest(val vorher: BankRentAssignment) : MieteingangErgebnis
    data class Abgelehnt(val fehler: MieteingangFehler) : MieteingangErgebnis
}

/** Alle Aktionen rund um Mieteingänge. Sie ändern nie Belege, DATEV oder steuerliche Freigaben. */
class Mieteingaenge(database: AppDatabase, mietdaten: Mietdaten, jetzt: () -> Instant = Instant::now) {
    private val ablage = Zuordnungsablage(database, jetzt)
    val statusAbfragen = MietstatusAbfragen(mietdaten)
    val vorschlagBestaetigen = MietvorschlagBestaetigen(ablage)
    val manuellZuordnen = MieteManuellZuordnen(ablage, mietdaten)
    val zuordnungLoesen = MietzuordnungLoesen(ablage)
}

class MietstatusAbfragen(private val mietdaten: Mietdaten) : Aktion<MietstatusAbfragen.Eingabe, List<Mietstatus>> {
    /** Ohne [propertyId] alle Objekte. */
    data class Eingabe(val monat: YearMonth, val propertyId: String? = null)

    override val stufe = Gefahrenstufe.LESEN
    override suspend fun ausfuehren(eingabe: Eingabe): List<Mietstatus> = mietdaten.status(eingabe.monat, eingabe.propertyId)
}

/** Wohin eine Mietzahlung gehört; die Namen dienen nur der Anzeige und den gelernten Regeln. */
data class Mietzuordnung(
    val propertyId: String, val unitId: String, val rentMonth: String, val tenantReference: String, val paymentType: String,
    val einheit: String, val mieter: String
)

class MietvorschlagBestaetigen internal constructor(private val ablage: Zuordnungsablage) : Aktion<MietvorschlagBestaetigen.Eingabe, MieteingangErgebnis> {
    /** Ohne [betrag] zählt die ganze Buchung, bei [nurOffenerBetrag] höchstens die noch offene Miete ([soll] abzüglich Bestätigtem). */
    data class Eingabe(val transactionId: String, val ziel: Mietzuordnung, val soll: Double, val nurOffenerBetrag: Boolean = false, val betrag: Double? = null)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): MieteingangErgebnis = ablage.aendern {
        val buchung = buchung(eingabe.transactionId) ?: return@aendern MieteingangErgebnis.Abgelehnt(MieteingangFehler.BUCHUNG_FEHLT)
        val betrag = eingabe.betrag ?: if (eingabe.nurOffenerBetrag)
            minOf(buchung.absoluteAmount, (eingabe.soll - bestaetigt(eingabe.ziel)).coerceAtLeast(0.0)) else buchung.absoluteAmount
        if (!betragMoeglich(betrag, buchung)) MieteingangErgebnis.Abgelehnt(MieteingangFehler.BETRAG_UNGUELTIG)
        else speichern(buchung, eingabe.ziel, betrag, BankRentAssignmentSource.USER_CONFIRMED)
    }
}

class MieteManuellZuordnen internal constructor(private val ablage: Zuordnungsablage, private val mietdaten: Mietdaten) :
    Aktion<MieteManuellZuordnen.Eingabe, MieteingangErgebnis> {
    data class Eingabe(val transactionId: String, val propertyId: String, val unitId: String, val rentMonth: String, val tenantReference: String, val betrag: Double)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): MieteingangErgebnis {
        fun nein(fehler: MieteingangFehler) = MieteingangErgebnis.Abgelehnt(fehler)
        if (!mietdaten.objektVorhanden(eingabe.propertyId)) return nein(MieteingangFehler.OBJEKT_FEHLT)
        val monat = runCatching { YearMonth.parse(eingabe.rentMonth) }.getOrNull() ?: return nein(MieteingangFehler.MONAT_UNGUELTIG)
        val ziel = mietdaten.ziel(eingabe.propertyId, eingabe.unitId, monat) ?: return nein(MieteingangFehler.EINHEIT_FEHLT)
        val mieter = ziel.mietverhaeltnisse.firstOrNull { it.referenz == eingabe.tenantReference } ?: return nein(MieteingangFehler.MIETVERHAELTNIS_FEHLT)
        if (ziel.soll <= CENT) return nein(MieteingangFehler.KEIN_SOLL)
        return ablage.aendern {
            val buchung = buchung(eingabe.transactionId) ?: return@aendern nein(MieteingangFehler.BUCHUNG_FEHLT)
            if (!betragMoeglich(eingabe.betrag, buchung)) nein(MieteingangFehler.BETRAG_UNGUELTIG)
            else speichern(buchung, Mietzuordnung(eingabe.propertyId, eingabe.unitId, eingabe.rentMonth, mieter.referenz,
                mietdaten.zahlungsart(buchung), ziel.einheit, mieter.name), eingabe.betrag, BankRentAssignmentSource.MANUAL)
        }
    }
}

class MietzuordnungLoesen internal constructor(private val ablage: Zuordnungsablage) : Aktion<String, MieteingangErgebnis> {
    override val stufe = Gefahrenstufe.KRITISCH
    /** [eingabe] ist die ID der Zuordnung. */
    override suspend fun ausfuehren(eingabe: String): MieteingangErgebnis = ablage.aendern {
        loesen(eingabe)?.let(MieteingangErgebnis::Geloest) ?: MieteingangErgebnis.Abgelehnt(MieteingangFehler.ZUORDNUNG_FEHLT)
    }
}

/** Einziger Schreibweg der Mieteingänge: von der Sicherung überwacht und je Aktion ganz oder gar nicht. */
internal class Zuordnungsablage(private val database: AppDatabase, private val jetzt: () -> Instant) {
    suspend fun <T> aendern(block: suspend Zuordnungsablage.() -> T): T =
        OfflineBackupCoordinator.shared.beginWrite().use { database.withTransaction { block() } }

    suspend fun buchung(id: String): BankTransaction? = database.bankDao().getTransaction(id)
    suspend fun bestaetigt(ziel: Mietzuordnung): Double = database.bankRentAssignmentDao().confirmedRentAmount(ziel.propertyId, ziel.unitId, ziel.rentMonth)
    fun betragMoeglich(betrag: Double, buchung: BankTransaction) = betrag.isFinite() && betrag > 0.0 && betrag <= buchung.absoluteAmount + CENT

    suspend fun speichern(buchung: BankTransaction, ziel: Mietzuordnung, betrag: Double, quelle: String): MieteingangErgebnis.Zugeordnet {
        val dao = database.bankRentAssignmentDao()
        val zeit = jetzt().toString()
        val id = BankRentAssignmentIdentity.id(buchung.transactionId, ziel.propertyId, ziel.unitId, ziel.rentMonth, ziel.paymentType)
        val vorher = dao.getById(id)
        val zuordnung = BankRentAssignment(assignmentId = id, transactionId = buchung.transactionId, propertyId = ziel.propertyId, unitId = ziel.unitId,
            rentMonth = ziel.rentMonth, tenantReference = ziel.tenantReference, allocatedAmount = betrag, paymentType = ziel.paymentType,
            status = BankRentAssignmentStatus.CONFIRMED, source = quelle, createdAt = zeit, updatedAt = zeit)
        dao.upsert(zuordnung)
        if (buchung.propertyId.isBlank() || buchung.unitId.isBlank()) database.bankDao().upsertTransaction(buchung.copy(
            propertyId = buchung.propertyId.ifBlank { ziel.propertyId }, unitId = buchung.unitId.ifBlank { ziel.unitId }, updatedAt = zeit))
        statusNeuBerechnen(buchung)
        // Die Bestätigung ist ein Beispiel für die Lernregeln, schaltet aber nie eine Regel ein.
        BankLearningService(database.bankLearningRuleDao()).recordConfirmed(buchung, Receipt(
            id = 0, aussteller = ziel.mieter, datum = buchung.bookingDate, uhrzeit = "", bruttobetrag = betrag,
            hauptkategorie = "Miete, Nebenkosten & Kaution",
            unterkategorie = when (ziel.paymentType) {
                "KAUTION" -> "Kaution"
                "NEBENKOSTEN" -> "Betriebskosten/Nachzahlung"
                else -> "Warmmiete"
            },
            kontoNr = "", beschreibung = buchung.purpose, wohneinheit = ziel.einheit, mieter = ziel.mieter, zahlungsart = "Überweisung",
            propertyId = ziel.propertyId, unitId = ziel.unitId))
        return MieteingangErgebnis.Zugeordnet(zuordnung, vorher)
    }

    suspend fun loesen(id: String): BankRentAssignment? {
        val dao = database.bankRentAssignmentDao()
        val zuordnung = dao.getById(id) ?: return null
        dao.deleteById(id)
        buchung(zuordnung.transactionId)?.let { statusNeuBerechnen(it) }
        return zuordnung
    }

    /** Nur ganz oder teilweise zugeordnete Buchungen zählen in der Mietübersicht als Zahlung. */
    private suspend fun statusNeuBerechnen(buchung: BankTransaction) {
        val id = buchung.transactionId
        val status = BankTransactionSplitPolicy.statusFor(buchung, database.bankDao().getLinksForTransaction(id), database.bankRentAssignmentDao().getForTransaction(id))
        if (status != buchung.reconciliationStatus) database.bankDao().updateTransactionStatus(id, status, "", jetzt().toString())
    }
}

private const val CENT = 0.01
