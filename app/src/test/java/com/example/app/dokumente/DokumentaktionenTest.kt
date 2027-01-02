package com.example.app.dokumente

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.app.Gefahrenstufe
import com.example.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DokumentaktionenTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
    private var verwendung: String? = null
    private val aktionen = Dokumentaktionen(db, object : Dokumentumfeld {
        override suspend fun einheiten(propertyId: String) = mapOf("haus-a" to setOf("we-a"), "haus-b" to setOf("we-b"))[propertyId]
        override suspend fun verwendung(documentId: String) = verwendung
    }) { Instant.parse("2026-03-05T08:00:00Z") }
    private val angelegt = "2026-03-01T12:00:00Z"
    private val importtag = Instant.parse(angelegt).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    private val start = ManagedDocument("d", "haus-a", "we-a", title = "Scan", originalFilename = "scan.pdf", storedFilename = "alt.pdf", documentDate = importtag, localUri = "documents/d.pdf",
        sha256 = "abc", ocrText = "Policentext", source = DocumentSource.DATEIIMPORT.name, createdAt = angelegt, updatedAt = angelegt)

    @Before fun anlegen() = runBlocking { db.managedDocumentDao().upsert(start) }
    @After fun ende() = db.close()
    private fun jetzt() = runBlocking { db.managedDocumentDao().getById("d")!! }
    private fun eingabe(titel: String = "Police", datum: String = "2025-01-02", haus: String = "haus-a", einheit: String? = "we-a", text: String = "") =
        DokumentSpeichern.Eingabe("d", titel, ManagedDocumentType.VERSICHERUNGSPOLICE, datum, haus, einheit, text)
    private fun abgelehnt(teil: String, block: suspend () -> Unit) {
        val vorher = jetzt()
        val fehler = assertThrows(DokumentAbgelehnt::class.java) { runBlocking { block() } }
        assertTrue(fehler.message, fehler.message!!.contains(teil)); assertEquals("Nichts geändert", vorher, jetzt())
    }

    @Test fun nurDerPapierkorbIstKritisch() = with(aktionen) {
        assertEquals(Gefahrenstufe.KRITISCH, inPapierkorb.stufe)
        assertEquals(setOf(Gefahrenstufe.AENDERN), setOf(speichern.stufe, datumSetzen.stufe, bestaetigen.stufe, ausText.stufe, wiederherstellen.stufe))
    }

    private val rechnung = "Musterbau GmbH\nRechnung Nr. 2026-77\nRechnungsdatum 24.02.2026\nMwSt. 19,00 €\nGesamtbetrag 119,00 €"
    private fun lies() = runBlocking { aktionen.ausText.ausfuehren(DokumentAusText.Eingabe("d", LocalDate.of(2026, 3, 5))) }

    @Test fun ausDemTextKommenArtUndDatumAberKeineBestaetigung() = runBlocking {
        db.managedDocumentDao().upsert(start.copy(ocrText = rechnung)); lies()
        with(jetzt()) {
            assertEquals(listOf("RECHNUNG", "2026-02-24", "PRUEFEN", "Scan", rechnung), listOf(documentType, documentDate, reviewStatus, title, ocrText))
            assertTrue(storedFilename, storedFilename != "alt.pdf")
        }
    }

    @Test fun ausDemTextWirdNichtsUeberschrieben() = runBlocking {
        aktionen.speichern.ausfuehren(eingabe()); db.managedDocumentDao().upsert(jetzt().copy(ocrText = rechnung)); lies()
        assertEquals("VERSICHERUNGSPOLICE" to "2025-01-02", jetzt().documentType to jetzt().documentDate)
        // Geprüft ist geprüft, auch ohne Datum und mit Art „Sonstiges“.
        db.managedDocumentDao().upsert(start.copy(ocrText = rechnung)); aktionen.bestaetigen.ausfuehren("d"); lies()
        assertEquals(listOf("SONSTIGES", "", "GEPRUEFT"), listOf(jetzt().documentType, jetzt().documentDate, jetzt().reviewStatus))
        db.managedDocumentDao().upsert(start); lies()
        assertEquals("Ohne klaren Titel bleibt alles", "SONSTIGES" to importtag, jetzt().documentType to jetzt().documentDate)
    }

    @Test fun speichernBehaeltDateiInhaltUndPruefstand() = runBlocking {
        aktionen.speichern.ausfuehren(eingabe(text = "Nr. 7"))
        with(jetzt()) {
            assertEquals(listOf("Police", "VERSICHERUNGSPOLICE", "2025-01-02", "we-a"), listOf(title, documentType, documentDate, unitId))
            assertEquals(listOf(start.localUri, start.sha256, start.ocrText, start.createdAt, "PRUEFEN"), listOf(localUri, sha256, ocrText, createdAt, reviewStatus))
            assertTrue(extractedFieldsJson.contains("Nr. 7")); assertTrue(storedFilename, storedFilename.endsWith(".pdf") && storedFilename != "alt.pdf")
            assertEquals("2026-03-05T08:00:00Z", updatedAt)
        }
        aktionen.speichern.ausfuehren(eingabe()); assertEquals("", jetzt().extractedFieldsJson)
    }

    @Test fun ungueltigeEingabenAendernNichts() {
        abgelehnt("Titel") { aktionen.speichern.ausfuehren(eingabe(titel = " ")) }
        abgelehnt("gültiges Datum") { aktionen.speichern.ausfuehren(eingabe(datum = "2025-02-31")) }
        abgelehnt("gehört nicht") { aktionen.speichern.ausfuehren(eingabe(haus = "haus-b")) }
        abgelehnt("nicht mehr verfügbar") { aktionen.speichern.ausfuehren(eingabe(haus = "weg", einheit = null)) }
    }

    @Test fun immobilieWechseltNurOhneDriveUndOhneNachweis() {
        verwendung = "Nachweis der Maßnahme „Dach“"
        abgelehnt("Dach") { aktionen.speichern.ausfuehren(eingabe(haus = "haus-b", einheit = "we-b")) }
        verwendung = null
        runBlocking { db.managedDocumentDao().upsert(start.copy(driveFileId = "drive", migrationStatus = "SYNCED")) }
        abgelehnt("Google Drive") { aktionen.speichern.ausfuehren(eingabe(haus = "haus-b", einheit = "we-b")) }
        runBlocking { aktionen.speichern.ausfuehren(eingabe()); assertEquals("DRIVE_REORGANIZATION_PENDING", jetzt().migrationStatus)
            db.managedDocumentDao().upsert(start); aktionen.speichern.ausfuehren(eingabe(haus = "haus-b", einheit = "we-b")) }
        assertEquals("haus-b" to "we-b", jetzt().propertyId to jetzt().unitId)
    }

    @Test fun eingetragenesDatumGiltAuchAmTagDesHinzufuegens() = runBlocking {
        assertTrue(DokumentOffen.datumFehlt(jetzt()))
        aktionen.datumSetzen.ausfuehren(DokumentDatumSetzen.Eingabe("d", importtag)); assertFalse(DokumentOffen.datumFehlt(jetzt()))
        aktionen.bestaetigen.ausfuehren("d"); assertEquals(importtag to "GEPRUEFT", jetzt().documentDate to jetzt().reviewStatus)
    }

    @Test fun bestaetigenErfindetKeinDatum() = runBlocking {
        aktionen.bestaetigen.ausfuehren("d")
        assertEquals("" to "GEPRUEFT", jetzt().documentDate to jetzt().reviewStatus); assertEquals(emptyList<DokumentSchritt>(), DokumentOffen.schritte(jetzt()))
    }

    @Test fun papierkorbMarkiertNurUndUebersteheAuslesenUndPruefung() = runBlocking {
        aktionen.inPapierkorb.ausfuehren("d")
        val weg = jetzt(); assertTrue(DocumentTrash.isDeleted(weg)); assertEquals("2026-03-05T08:00:00Z", DocumentTrash.deletedAt(weg)); assertEquals(start.localUri, weg.localUri)
        val repository = ReceiptRepository(db.receiptDao(), db.propertyDao(), managedDocumentDao = db.managedDocumentDao())
        repository.updateManagedDocumentProcessing(weg, fieldsJson = """{"mieter":"Muster"}""")
        assertTrue("Ein späteres Auslesen holt nichts zurück", DocumentTrash.isDeleted(jetzt())); assertTrue(jetzt().extractedFieldsJson.contains("Muster"))
        aktionen.wiederherstellen.ausfuehren("d")
        assertFalse(DocumentTrash.isDeleted(jetzt())); assertTrue(jetzt().extractedFieldsJson.contains("Muster"))
    }

    @Test fun nachweiseUndBelegoriginaleBleiben() {
        verwendung = "Nachweis für die Abschreibung von „Haus A“"
        abgelehnt("Abschreibung") { aktionen.inPapierkorb.ausfuehren("d") }
        verwendung = null; runBlocking { db.managedDocumentDao().upsert(start.copy(receiptInternalId = "beleg")) }
        abgelehnt("Beleg") { aktionen.inPapierkorb.ausfuehren("d") }; abgelehnt("Beleg") { aktionen.speichern.ausfuehren(eingabe()) }
    }
}
