package com.example.app.dokumente

import androidx.room.withTransaction
import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.data.AppDatabase
import com.example.data.DOCUMENT_DATE_SET
import com.example.data.DocumentDrivePathResolver
import com.example.data.DocumentFilenameGenerator
import com.example.data.DocumentReviewStatus
import com.example.data.DocumentSearchFts
import com.example.data.DocumentSearchTextBuilder
import com.example.data.DocumentTrash
import com.example.data.ManagedDocument
import com.example.data.ManagedDocumentDriveReorganization
import com.example.data.ManagedDocumentType
import java.time.Instant
import java.time.LocalDate
import org.json.JSONObject

/** Die Aktion ist nicht möglich; [message] ist für den Nutzer gedacht. */
class DokumentAbgelehnt(message: String) : Exception(message)

/** Was die Aktionen von der übrigen App wissen müssen. */
interface Dokumentumfeld {
    /** Stabile IDs der Einheiten einer Immobilie; null, wenn es die Immobilie nicht gibt. */
    suspend fun einheiten(propertyId: String): Set<String>?
    /** Wofür das Dokument als Nachweis gebraucht wird, sonst null. */
    suspend fun verwendung(documentId: String): String?
}

/** Alle Änderungen an vorhandenen Dokumenten. Keine davon braucht eine KI, und keine löscht eine Datei. */
internal class Dokumentaktionen(database: AppDatabase, umfeld: Dokumentumfeld, jetzt: () -> Instant = Instant::now) {
    private val ablage = Dokumentablage(database, umfeld, jetzt)
    val speichern = DokumentSpeichern(ablage)
    val datumSetzen = DokumentDatumSetzen(ablage)
    val bestaetigen = DokumentBestaetigen(ablage)
    val ausText = DokumentAusText(ablage)
    val inPapierkorb = DokumentInPapierkorb(ablage)
    val wiederherstellen = DokumentWiederherstellen(ablage)
}

internal class Dokumentablage(private val database: AppDatabase, val umfeld: Dokumentumfeld, private val jetzt: () -> Instant) {
    fun zeit(): String = jetzt().toString()

    /** Liest und schreibt in einem Zug, damit ein gleichzeitig fertiger Scan oder Drive-Abgleich nicht verloren geht. */
    suspend fun aendern(documentId: String, regel: suspend (ManagedDocument) -> ManagedDocument): ManagedDocument = database.withTransaction {
        val dao = database.managedDocumentDao()
        val vorher = dao.getById(documentId) ?: throw DokumentAbgelehnt("Das Dokument ist nicht mehr verfügbar.")
        if (Dokumentliste.istBelegoriginal(vorher)) throw DokumentAbgelehnt("Dieses Original gehört zu einem Beleg. Bitte dort ändern.")
        val nachher = regel(vorher).copy(updatedAt = zeit())
        check(dao.updateExisting(nachher) == 1)
        dao.deleteSearchEntry(documentId)
        dao.insertSearchEntry(DocumentSearchFts(documentId, DocumentSearchTextBuilder.build(nachher)))
        nachher
    }

    /** Dateiname und Drive-Ordner folgen den Angaben; verschoben wird beim nächsten Drive-Abgleich. */
    fun einsortieren(vorher: ManagedDocument, nachher: ManagedDocument): ManagedDocument {
        if (vorher.documentType == nachher.documentType && vorher.documentDate == nachher.documentDate && vorher.title == nachher.title &&
            vorher.unitId == nachher.unitId && vorher.propertyId == nachher.propertyId) return nachher
        val art = Dokumentart.von(nachher)
        val endung = nachher.storedFilename.substringAfterLast('.', nachher.originalFilename.substringAfterLast('.', "bin"))
        return nachher.copy(
            documentCategory = DocumentDrivePathResolver.route(nachher.propertyId, "", "", art, nachher.documentDate, nachher.unitId).segments.drop(1).joinToString("/"),
            storedFilename = DocumentFilenameGenerator.document(art, nachher.documentDate, nachher.title, endung, nachher.documentId),
            migrationStatus = ManagedDocumentDriveReorganization.statusAfterConfirmedChange(!vorher.driveFileId.isNullOrBlank(), true, vorher.migrationStatus)
        )
    }
}

/** Das Datum kommt vom Nutzer, auch wenn es zufällig der Tag des Hinzufügens ist. */
private fun mitDatum(dokument: ManagedDocument, datum: String): ManagedDocument {
    val neu = dokument.copy(documentDate = datum)
    if (datum.isBlank() || !DokumentOffen.datumFehlt(neu)) return neu
    val felder = runCatching { JSONObject(neu.extractedFieldsJson.ifBlank { "{}" }) }.getOrNull() ?: return neu
    return neu.copy(extractedFieldsJson = felder.put(DOCUMENT_DATE_SET, datum).toString())
}

private fun pruefeDatum(datum: String) {
    if (datum.isNotBlank() && runCatching { LocalDate.parse(datum) }.isFailure) throw DokumentAbgelehnt("Bitte ein gültiges Datum eingeben.")
}

/** Titel, Art, Datum, Zuordnung und Beschreibung. Ob das Dokument geprüft ist, ändert sich dadurch nicht. */
internal class DokumentSpeichern(private val ablage: Dokumentablage) : Aktion<DokumentSpeichern.Eingabe, ManagedDocument> {
    data class Eingabe(val documentId: String, val titel: String, val art: ManagedDocumentType, val datum: String, val propertyId: String, val unitId: String?, val beschreibung: String)

    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe): ManagedDocument = ablage.aendern(eingabe.documentId) { vorher ->
        if (eingabe.titel.isBlank()) throw DokumentAbgelehnt("Bitte einen Titel eingeben.")
        pruefeDatum(eingabe.datum)
        val einheit = eingabe.unitId?.takeIf(String::isNotBlank)
        val umgezogen = eingabe.propertyId != vorher.propertyId
        if (umgezogen || einheit != vorher.unitId?.takeIf(String::isNotBlank)) {
            val einheiten = ablage.umfeld.einheiten(eingabe.propertyId) ?: throw DokumentAbgelehnt("Die Immobilie ist nicht mehr verfügbar.")
            if (einheit != null && einheit !in einheiten) throw DokumentAbgelehnt("Die Wohneinheit gehört nicht zu dieser Immobilie.")
        }
        if (umgezogen) {
            // Die Datei in Drive ist fest mit der bisherigen Immobilie gekennzeichnet; eine andere würde die Wiederherstellung verwirren.
            if (!vorher.driveFileId.isNullOrBlank()) throw DokumentAbgelehnt("Das Dokument liegt schon in Google Drive. Die Immobilie lässt sich dann nicht mehr ändern.")
            if (vorher.loanId != null) throw DokumentAbgelehnt("Das Dokument gehört zu einem Darlehen dieser Immobilie.")
            ablage.umfeld.verwendung(vorher.documentId)?.let { throw DokumentAbgelehnt("Das Dokument ist $it. Bitte dort zuerst entfernen.") }
        }
        val felder = runCatching { JSONObject(vorher.extractedFieldsJson.ifBlank { "{}" }) }.getOrNull()
        if (felder == null && eingabe.beschreibung.isNotBlank()) throw DokumentAbgelehnt("Die Beschreibung konnte nicht gespeichert werden.")
        if (eingabe.beschreibung.isBlank()) felder?.remove(BESCHREIBUNG) else felder?.put(BESCHREIBUNG, eingabe.beschreibung.trim())
        val nachher = vorher.copy(title = eingabe.titel.trim(), documentType = eingabe.art.name,
            propertyId = eingabe.propertyId, unitId = if (!umgezogen && einheit == null && vorher.unitId.isNullOrBlank()) vorher.unitId else einheit,
            extractedFieldsJson = if (felder == null) vorher.extractedFieldsJson else if (felder.length() == 0) "" else felder.toString())
        ablage.einsortieren(vorher, mitDatum(nachher, eingabe.datum))
    }

    companion object { const val BESCHREIBUNG = "_displayDescription" }
}

internal class DokumentDatumSetzen(private val ablage: Dokumentablage) : Aktion<DokumentDatumSetzen.Eingabe, ManagedDocument> {
    data class Eingabe(val documentId: String, val datum: String)
    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe) = ablage.aendern(eingabe.documentId) { vorher ->
        if (eingabe.datum.isBlank()) throw DokumentAbgelehnt("Bitte ein Datum eingeben.")
        pruefeDatum(eingabe.datum)
        ablage.einsortieren(vorher, mitDatum(vorher, eingabe.datum))
    }
}

/**
 * Trägt Art und Datum ein, wenn sie im Text eindeutig sind. Nur wo noch nichts steht und niemand geprüft hat:
 * Das Dokument bleibt „zu prüfen“, und was der Nutzer gewählt hat, ändert sich nicht.
 */
internal class DokumentAusText(private val ablage: Dokumentablage) : Aktion<DokumentAusText.Eingabe, ManagedDocument> {
    data class Eingabe(val documentId: String, val heute: LocalDate = LocalDate.now())
    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Eingabe) = ablage.aendern(eingabe.documentId) { vorher ->
        if (!Dokumentliste.istZuPruefen(vorher) || DocumentTrash.isDeleted(vorher)) return@aendern vorher
        val inhalt = DokumentLesen.lesen(vorher.ocrText, eingabe.heute, Dokumentart.von(vorher))
        val art = if (Dokumentart.von(vorher) == ManagedDocumentType.SONSTIGES) inhalt.art ?: ManagedDocumentType.SONSTIGES else Dokumentart.von(vorher)
        val nachher = vorher.copy(documentType = art.name)
        val datum = inhalt.datum?.toString()
        ablage.einsortieren(vorher, if (datum != null && DokumentOffen.datumFehlt(vorher)) mitDatum(nachher, datum) else nachher)
    }
}

/** Der Nutzer hat die Angaben angesehen. Das ist keine Freigabe für Buchung oder DATEV. */
internal class DokumentBestaetigen(private val ablage: Dokumentablage) : Aktion<String, ManagedDocument> {
    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: String) = ablage.aendern(eingabe) { vorher ->
        // Der Tag des Hinzufügens soll nicht als geprüftes Datum stehen bleiben.
        val ehrlich = if (DokumentOffen.datumFehlt(vorher)) vorher.copy(documentDate = "") else vorher
        ablage.einsortieren(vorher, ehrlich).copy(reviewStatus = DocumentReviewStatus.GEPRUEFT.name)
    }
}

/** Markiert nur: Datei, Sicherungen und Drive-Ablage bleiben, und [DokumentWiederherstellen] holt alles zurück. */
internal class DokumentInPapierkorb(private val ablage: Dokumentablage) : Aktion<String, ManagedDocument> {
    override val stufe = Gefahrenstufe.KRITISCH
    override suspend fun ausfuehren(eingabe: String) = ablage.aendern(eingabe) { vorher ->
        ablage.umfeld.verwendung(vorher.documentId)?.let { throw DokumentAbgelehnt("Das Dokument ist $it. Bitte dort zuerst entfernen.") }
        DocumentTrash.mark(vorher, ablage.zeit())
    }
}

internal class DokumentWiederherstellen(private val ablage: Dokumentablage) : Aktion<String, ManagedDocument> {
    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: String) = ablage.aendern(eingabe) { DocumentTrash.mark(it, null) }
}
