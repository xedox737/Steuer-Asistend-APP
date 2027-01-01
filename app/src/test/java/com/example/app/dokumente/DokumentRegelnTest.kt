package com.example.app.dokumente

import com.example.data.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DokumentRegelnTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun dokument(art: ManagedDocumentType = ManagedDocumentType.SONSTIGES, titel: String = "Unterlage", text: String = "", datum: String = "2026-03-05", geprueft: Boolean = false, beleg: String? = null,
        angelegt: String = "2026-03-05T23:30:00Z") = ManagedDocument("d-$titel", "haus", receiptInternalId = beleg, documentType = art.name, title = titel, originalFilename = "$titel.pdf",
        documentDate = datum, ocrText = text, source = DocumentSource.DATEIIMPORT.name, createdAt = angelegt, reviewStatus = if (geprueft) "GEPRUEFT" else "PRUEFEN")

    @Test fun jedeArtHatIhrenOrdner() {
        fun arten(ordner: Dokumentordner) = ManagedDocumentType.entries.filter { Dokumentliste.ordner(dokument(it)) == ordner }.map { it.name }.toSet()
        assertEquals(setOf("MIETVERTRAG", "UEBERGABEPROTOKOLL"), arten(Dokumentordner.MIETE))
        assertEquals(setOf("KAUFVERTRAG", "NOTARUNTERLAGE", "GRUNDBUCHAUSZUG", "KAUFPREISAUFTEILUNG"), arten(Dokumentordner.KAUF))
        assertEquals(setOf("VERSICHERUNGSPOLICE", "GRUNDSTEUERDOKUMENT"), arten(Dokumentordner.STEUERN))
        assertEquals(setOf("DARLEHENSVERTRAG", "ZINSBESCHEINIGUNG"), arten(Dokumentordner.DARLEHEN))
        assertEquals(setOf("RECHNUNG", "KASSENBON", "SONSTIGES"), arten(Dokumentordner.SONSTIGES))
        assertEquals(emptySet<String>(), arten(Dokumentordner.BELEGE))
        assertEquals("Ein Belegoriginal steht nur dort", Dokumentordner.BELEGE, Dokumentliste.ordner(dokument(ManagedDocumentType.RECHNUNG, beleg = "b")))
    }

    @Test fun gewaehlteArtGehtVorExposeImText() {
        assertEquals("Exposé", Dokumentart.bezeichnung(dokument(text = "Exposé Haus am See"))); assertEquals(Dokumentordner.KAUF, Dokumentliste.ordner(dokument(titel = "PDF-Expose")))
        assertEquals("Mietvertrag", Dokumentart.bezeichnung(dokument(ManagedDocumentType.MIETVERTRAG, text = "siehe Exposé")))
    }

    @Test fun sucheFindetMieterUndInhaltUndBrauchtJedesWort() {
        val a = Dokumenteintrag(dokument(ManagedDocumentType.MIETVERTRAG, "Vertrag 1", "Kaution 900"), "Vertrag 1", "Haus A", "WE02", "Muster")
        val b = Dokumenteintrag(dokument(titel = "Police"), "Police", "Haus B")
        fun suche(text: String) = Dokumentliste.suche(listOf(a, b), text)
        assertEquals(listOf(a), suche("muster")); assertEquals(listOf(a), suche(" kaution  we02 ")); assertEquals(listOf(b), suche("haus police"))
        assertEquals(emptyList<Dokumenteintrag>(), suche("muster police")); assertEquals(listOf(a, b), suche("  "))
    }

    @Test fun tagDesHinzufuegensIstKeinDatumDesDokuments() {
        // 23:30 UTC ist in Berlin schon der nächste Tag.
        assertTrue(DokumentOffen.datumFehlt(dokument(datum = "2026-03-06"), zone)); assertFalse(DokumentOffen.datumFehlt(dokument(datum = "2026-03-05"), zone))
        assertFalse("Geprüft gilt", DokumentOffen.datumFehlt(dokument(datum = "2026-03-06", geprueft = true), zone))
        assertTrue(DokumentOffen.datumFehlt(dokument(datum = "", geprueft = true), zone))
        assertFalse("Vom Nutzer eingetragen", DokumentOffen.datumFehlt(dokument(datum = "2026-03-06").copy(extractedFieldsJson = """{"_dateSet":"2026-03-06"}"""), zone))
    }

    @Test fun schritteNennenNurWasFehlt() {
        assertEquals(listOf(DokumentSchritt.DATUM, DokumentSchritt.BESTAETIGEN), DokumentOffen.schritte(dokument(datum = "")))
        assertEquals(listOf(DokumentSchritt.BESTAETIGEN), DokumentOffen.schritte(dokument(datum = "2020-01-01")))
        assertEquals(emptyList<DokumentSchritt>(), DokumentOffen.schritte(dokument(datum = "", geprueft = true)))
        assertEquals(emptyList<DokumentSchritt>(), DokumentOffen.schritte(dokument(datum = "", beleg = "b")))
    }

    @Test fun datumAusDemTextBevorzugtAusstellungUndMeidetGeburtZukunftUndFristen() {
        fun finde(text: String) = DokumentDatum.vorschlaege(text, LocalDate.of(2026, 3, 1)).map { it.toString() }
        assertEquals(listOf("2024-05-12", "2024-06-01"), finde("Mietbeginn ab 01.06.2024\nMusterstadt, den 12. Mai 2024"))
        assertEquals(listOf("2025-02-03"), finde("Herr Muster, geb. 04.07.1980\nDatum: 3.2.2025\nAblauf 31.12.2030 · 31.02.2024"))
        assertEquals(emptyList<String>(), finde("Nr. 12.03.20245, Betrag 1.200.2024"))
        assertEquals(3, finde("01.01.2020 02.01.2020 03.01.2020 04.01.2020 01.01.2020").size)
    }
}
