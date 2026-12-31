package com.example.assistent.regeln

import com.example.app.belege.Belegzuordnung
import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.data.BankReconciliationStatus
import com.example.data.BankReviewState
import com.example.data.BankTransaction
import com.example.data.BankTransactionClassification
import com.example.data.Receipt
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Der Teil einer Bankbuchung, der sich durch eine Zuordnung ändert. Was die Bank geliefert hat, gehört nie dazu. */
data class Buchungsstand(val propertyId: String, val unitId: String, val kategorie: String, val unterkategorie: String, val einordnung: String, val gegenkonto: String, val gegenbuchung: String,
    val status: String, val grund: String, val pruefstand: String) {
    fun auf(b: BankTransaction) = b.copy(propertyId = propertyId, unitId = unitId, category = kategorie, subcategory = unterkategorie, classification = einordnung, transferCounterAccountId = gegenkonto,
        linkedTransferTransactionId = gegenbuchung, reconciliationStatus = status, noReceiptReason = grund, reviewState = pruefstand)

    companion object {
        fun von(b: BankTransaction) = Buchungsstand(b.propertyId, b.unitId, b.category, b.subcategory, b.classification, b.transferCounterAccountId, b.linkedTransferTransactionId,
            b.reconciliationStatus, b.noReceiptReason, b.reviewState)
    }
}

enum class Buchungsart(val titel: String) { ZUORDNEN("Immobilie und Kategorie"), BELEG("Mit Beleg verbinden"), UMBUCHUNG("Umbuchung zwischen eigenen Konten"), PRIVAT("Privat, nicht auswerten") }

/** Was der Nutzer selbst genannt oder gewählt hat. Null heißt: Die App schlägt etwas vor, wenn die Angabe fehlt. */
data class Buchungsziel(val propertyId: String? = null, /** Leer: das ganze Haus. */ val unitId: String? = null, val kategorie: Pair<String, String>? = null, val art: Buchungsart? = null, val erledigt: Boolean = false)

/** Was die App über eine Buchung weiß. */
data class Buchungswissen(val zuordnung: Belegzuordnung = Belegzuordnung(), /** Passt genau und als einziger. */ val beleg: Receipt? = null, val grundBeleg: String = "", /** Betrag, Name und Tag passen, und keine zweite Buchung kommt in Frage. */ val belegSicher: Boolean = false,
    val gegenbuchung: BankTransaction? = null, /** Die IBAN zeigt, dass beide Konten eigene sind; sonst passen nur Betrag und Tag. */ val gegenbuchungSicher: Boolean = false,
    /** Name des Darlehens, zu dem die Zahlung passt. */ val darlehen: String = "", /** Beleg, Miete oder Darlehen hängt schon daran. */ val verbunden: Boolean = false)

/** Ändert noch nichts. Übernommen wird er nur mit [BuchungsvorschlagUebernehmen]. */
data class Buchungsvorschlag(val transactionId: String, val name: String, val datum: String, /** Mit Vorzeichen. */ val betrag: Double, val alt: Buchungsstand,
    val art: Buchungsart, val propertyId: String, val unitId: String, val einheit: String, val kategorie: Pair<String, String>, val belegId: Int?, val gegenbuchungId: String?, val erledigt: Boolean,
    val aenderungen: List<Aenderung>, val gruende: List<String>, /** Warum es keinen Vorschlag gibt. */ val hinweis: String, /** Was sich in der Karte wählen lässt. */ val moeglich: List<Buchungsart>, val ziel: Buchungsziel) : Vorschlag

class BuchungVorschlagen(private val daten: AssistentDaten) : Aktion<BuchungVorschlagen.Eingabe, Buchungsvorschlag> {
    data class Eingabe(val buchung: BankTransaction, val ziel: Buchungsziel = Buchungsziel())
    override val stufe = Gefahrenstufe.LESEN

    override suspend fun ausfuehren(eingabe: Eingabe): Buchungsvorschlag {
        val (b, ziel) = eingabe
        val buch = daten.woerterbuch(); val alt = Buchungsstand.von(b); val wissen = daten.buchungswissen(b)
        val selbst = ziel.propertyId != null || ziel.unitId != null || ziel.kategorie != null
        val art = ziel.art ?: when {
            selbst -> Buchungsart.ZUORDNEN
            wissen.beleg != null -> Buchungsart.BELEG
            wissen.gegenbuchung != null && wissen.gegenbuchungSicher -> Buchungsart.UMBUCHUNG
            else -> Buchungsart.ZUORDNEN
        }
        // Miete braucht Monat und Mieter, eine Kreditrate Zins und Tilgung: Das geht nur in der Buchung selbst.
        val nurHand = when {
            art != Buchungsart.ZUORDNEN || selbst -> ""
            b.isIncome -> "Geldeingänge wie Miete ordnest du in der Buchung zu. Antippen öffnet sie."
            wissen.darlehen.isNotEmpty() -> "Das sieht nach der Rate für „${wissen.darlehen}“ aus. Die ordnest du in der Buchung zu."
            else -> ""
        }
        val raten = art == Buchungsart.ZUORDNEN && !b.isIncome && wissen.darlehen.isEmpty()
        val gruende = mutableListOf<String>()
        val bekannt = wissen.zuordnung
        val ausUnit = ziel.unitId?.takeIf(String::isNotEmpty)?.let { id -> buch.einheiten.firstOrNull { it.unitId == id && (ziel.propertyId == null || it.propertyId == ziel.propertyId) } }
        val haus = ziel.propertyId ?: ausUnit?.propertyId ?: if (raten && alt.propertyId.isBlank() && bekannt.propertyId.isNotEmpty()) bekannt.propertyId.also { gruende += bekannt.grundOrt } else alt.propertyId
        val unit = when {
            ziel.unitId != null -> ausUnit?.unitId.orEmpty()
            haus == alt.propertyId -> alt.unitId
            raten && ziel.propertyId == null -> bekannt.unitId
            else -> ""
        }
        val kategorie = ziel.kategorie ?: if (raten && alt.kategorie.isBlank() && bekannt.hauptkategorie.isNotEmpty()) (bekannt.hauptkategorie to bekannt.unterkategorie).also { gruende += bekannt.grundKategorie } else alt.kategorie to alt.unterkategorie
        val beleg = wissen.beleg.takeIf { art == Buchungsart.BELEG }
        val gegen = wissen.gegenbuchung.takeIf { art == Buchungsart.UMBUCHUNG }
        if (beleg != null) gruende += wissen.grundBeleg
        if (gegen != null) gruende += if (wissen.gegenbuchungSicher) "Auf dem anderen eigenen Konto steht derselbe Betrag, und die IBAN passt." else "Auf dem anderen Konto steht derselbe Betrag. Bitte sieh dir beide Buchungen an."

        fun hausname(id: String) = buch.immobilien.firstOrNull { it.id == id }?.name.orEmpty()
        fun einheit(id: String) = buch.einheiten.firstOrNull { it.unitId == id }?.name.orEmpty()
        val aenderungen = buildList {
            if (haus != alt.propertyId) add(Aenderung(Angabe.IMMOBILIE, hausname(alt.propertyId), hausname(haus)))
            if (unit != alt.unitId) add(Aenderung(Angabe.WOHNUNG, einheit(alt.unitId), einheit(unit).ifEmpty { "Ganzes Haus" }))
            if (kategorie != alt.kategorie to alt.unterkategorie) add(Aenderung(Angabe.KATEGORIE, alt.unterkategorie.ifBlank { alt.kategorie }, kategorie.second.ifBlank { kategorie.first }))
            if (beleg != null) add(Aenderung(Angabe.BELEG, "", listOf(beleg.aussteller.ifBlank { "Ohne Aussteller" }, AssistentText.tag(beleg.datum)).filter(String::isNotEmpty).joinToString(" vom ")))
            if (art == Buchungsart.UMBUCHUNG) add(Aenderung(Angabe.ART, "Normale Zahlung", "Umbuchung" + if (gegen == null) "" else " mit Gegenbuchung vom ${AssistentText.tag(gegen.bookingDate)}"))
            if (art == Buchungsart.PRIVAT) add(Aenderung(Angabe.ART, "Normale Zahlung", "Privat"))
            // Privat und Umbuchung sind damit schon abgehakt.
            if (ziel.erledigt && alt.pruefstand != BankReviewState.DONE && art !in setOf(Buchungsart.UMBUCHUNG, Buchungsart.PRIVAT)) add(Aenderung(Angabe.STATUS, "Offen", "Erledigt"))
        }
        return Buchungsvorschlag(b.transactionId, b.counterparty.ifBlank { b.purpose }.ifBlank { "Buchung" }, b.bookingDate, b.amount, alt, art, haus, unit, einheit(unit), kategorie, beleg?.id, gegen?.transactionId,
            ziel.erledigt, aenderungen, gruende.filter(String::isNotBlank).distinct(), when {
                nurHand.isNotEmpty() -> nurHand
                art == Buchungsart.BELEG && beleg == null -> "Ich finde keinen eindeutig passenden Beleg. In der Buchung kannst du ihn selbst wählen."
                aenderungen.isNotEmpty() -> ""
                alt.propertyId.isNotBlank() && alt.kategorie.isNotBlank() -> "Immobilie und Kategorie stehen schon. Es fehlt noch der Beleg."
                else -> "Dazu weiß ich noch nichts. Antippen und selbst zuordnen."
            }, listOfNotNull(Buchungsart.ZUORDNEN, Buchungsart.BELEG.takeIf { wissen.beleg != null }, Buchungsart.UMBUCHUNG, Buchungsart.PRIVAT), ziel.copy(art = art))
    }

    companion object {
        /** Null, wenn der Assistent die Buchung ändern darf. */
        fun gesperrt(b: BankTransaction, verbunden: Boolean): String? = when {
            b.classification == BankTransactionClassification.PRIVATE_IGNORED -> "Die Buchung ist als privat markiert. Das änderst du in der Buchung."
            b.classification == BankTransactionClassification.TRANSFER -> "Die Buchung ist eine Umbuchung. Das änderst du in der Buchung."
            verbunden || b.reconciliationStatus in setOf(BankReconciliationStatus.MATCHED, BankReconciliationStatus.PARTIAL) -> "Die Buchung ist schon zugeordnet. Das änderst du in der Buchung."
            b.reconciliationStatus == BankReconciliationStatus.NO_RECEIPT_REQUIRED -> "Die Buchung ist ohne Beleg abgeschlossen. Das änderst du in der Buchung."
            else -> null
        }
    }
}

data class Buchungswechsel(val transactionId: String, val alt: Buchungsstand, val neu: Buchungsstand)
/** Zahlungsart eines Belegs, bevor ihn die Bankbuchung bestimmt hat. */
data class Zahlungsartstand(val art: String, val quelle: String, val sicherheit: Double)
data class Belegverbindung(val linkId: String, val belegId: Int, val zahlungsart: Zahlungsartstand)

interface Buchungsablage {
    suspend fun buchung(id: String): BankTransaction?
    /** Ganz oder gar nicht: Wirft [block], bleibt alles, wie es war. */
    suspend fun <T> zusammen(block: suspend () -> T): T
    /** Warum die Buchung nicht geändert werden darf, zum Beispiel weil ihr Beleg für DATEV freigegeben ist. [belegId]: soll verbunden werden. */
    suspend fun sperre(transactionId: String, belegId: Int?): String?
    /** Führt den Vorschlag mit den Aktionen des Bankmoduls aus. [selbst]: ohne Bestätigung, daraus wird nichts gelernt. */
    suspend fun aendern(vorschlag: Buchungsvorschlag, selbst: Boolean = false): Belegverbindung?
    suspend fun zuruecksetzen(buchungen: List<BankTransaction>, verbindung: Belegverbindung?)
}

/** Bricht eine Änderung ab; [message] ist für den Nutzer. */
class AenderungAbgelehnt(message: String) : Exception(message)

/** Übernimmt einen bestätigten Vorschlag und schreibt ihn ins Protokoll, beides zusammen oder gar nicht. */
class BuchungsvorschlagUebernehmen(private val buchungen: Buchungsablage, private val protokoll: ProtokollSpeicher, private val selbst: Boolean = false, private val jetzt: () -> LocalDateTime = LocalDateTime::now) : Aktion<Buchungsvorschlag, Aenderungsergebnis> {
    override val stufe = Gefahrenstufe.AENDERN

    override suspend fun ausfuehren(eingabe: Buchungsvorschlag): Aenderungsergebnis {
        if (eingabe.aenderungen.isEmpty()) return Aenderungsergebnis(fehler = "Es gibt nichts zu ändern.")
        val id = UUID.randomUUID().toString()
        return try {
            buchungen.zusammen {
                val b = buchungen.buchung(eingabe.transactionId) ?: throw AenderungAbgelehnt("Diese Buchung ist nicht mehr vorhanden.")
                if (Buchungsstand.von(b) != eingabe.alt || b.amount != eingabe.betrag || b.bookingDate != eingabe.datum) throw AenderungAbgelehnt("Die Buchung wurde inzwischen geändert. Bitte frag noch einmal.")
                buchungen.sperre(b.transactionId, eingabe.belegId)?.let { throw AenderungAbgelehnt(it) }
                val gegen = eingabe.gegenbuchungId?.let { buchungen.buchung(it) ?: throw AenderungAbgelehnt("Die Gegenbuchung ist nicht mehr vorhanden.") }
                gegen?.let { buchungen.sperre(it.transactionId, null) }?.let { throw AenderungAbgelehnt(it) }
                val verbindung = buchungen.aendern(eingabe, selbst)
                val wechsel = listOfNotNull(b, gegen).map { Buchungswechsel(it.transactionId, Buchungsstand.von(it), Buchungsstand.von(checkNotNull(buchungen.buchung(it.transactionId)))) }
                try {
                    protokoll.sichern(Protokolleintrag(id, jetzt().truncatedTo(ChronoUnit.SECONDS).toString(), eingabe.name, Buchungseingriff(b.transactionId, wechsel, verbindung), eingabe.aenderungen, selbst = selbst))
                } catch (e: IllegalStateException) { throw AenderungAbgelehnt("Das Protokoll konnte nicht gespeichert werden. Die Buchung bleibt, wie sie war.") }
            }
            Aenderungsergebnis(id)
        } catch (e: AenderungAbgelehnt) { Aenderungsergebnis(fehler = e.message.orEmpty()) } catch (e: Exception) { protokoll.entfernen(id); throw e }
    }
}
