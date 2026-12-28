package com.example.data

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.app.belege.BelegAngabe
import com.example.app.belege.BelegErkennen
import com.example.app.belege.BelegObjekt
import com.example.app.belege.BelegRegel
import com.example.app.belege.ERechnung
import com.example.app.belege.ERechnungLesen
import com.example.util.DatevOriginalAttachmentPolicy
import java.io.File
import java.time.LocalDate
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ERechnungTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val heute = LocalDate.of(2026, 12, 28)
    private fun lesen(xml: String): ERechnung = requireNotNull(ERechnungLesen.lesen(xml.toByteArray()))
    private fun datei(name: String, inhalt: ByteArray) = File(app.cacheDir, name).apply { writeBytes(inhalt) }
    private fun erkennen(rechnung: ERechnung, buchungen: List<BankTransaction> = emptyList(), regeln: List<BelegRegel> = emptyList()) = BelegErkennen { _, _ -> "4830" }.erkennen(
        BelegErkennen.Eingabe(rechnung.texte, heute, regeln, emptyList(), listOf(BelegObjekt("a", "Haus A", "Musterstraße 12", "Musterstadt", emptyList()),
            BelegObjekt("b", "Haus B", "Beispielweg 3", "Musterstadt", emptyList())), buchungen, rechnung = rechnung))

    @Test fun ciiFuelltAlleAngabenOhneRaten() {
        val rechnung = lesen(ERechnungBeispiele.cii())
        val v = erkennen(rechnung, listOf(BankTransaction("t", "k", "2026-11-25", amount = -245.0, counterparty = "DACHBAU MUSTER", counterpartyIban = "DE02120300000000202051")))
        assertEquals(listOf("Dachbau Muster GmbH", "2026-11-18", 24500L, "Rechnung RE-2026-118", "Überweisung", "a"),
            listOf(v.aussteller, v.datum, v.betragCent, v.beschreibung, v.zahlungsart, v.propertyId))
        assertTrue(v.eRechnung); assertTrue(requireNotNull(v.bankbuchung).eindeutig)
        assertEquals(setOf(BelegAngabe.KATEGORIE), v.pruefen.keys)
        assertEquals(listOf("Dachrinne reinigen", "Fallrohr am Dach"), v.positionen.map { it.bezeichnung })
        assertEquals(245.0, v.positionen.sumOf { it.gesamtpreis }, 0.001)
        assertEquals(listOf(2.0, 89.25, 178.5, 19.0), v.positionen.first().run { listOf(menge, einzelpreis, gesamtpreis, steuersatz) })
    }

    @Test fun ublUndAeltereZugferdDateienWerdenGelesen() {
        val ubl = lesen(ERechnungBeispiele.ubl()); val v = erkennen(ubl)
        assertEquals(listOf("Hausmeisterservice Beispiel UG", "2026-11-05", 8500L, "Lastschrift", "a"), listOf(v.aussteller, v.datum, v.betragCent, v.zahlungsart, v.propertyId))
        // Bei einer Lastschrift steht das eigene Konto in der Datei, nicht das des Ausstellers.
        assertTrue(ubl.ibans.isEmpty()); assertEquals(85.0, v.positionen.single().gesamtpreis, 0.001)
        val alt = lesen(ERechnungBeispiele.zugferd1)
        assertEquals(listOf("Schornsteinfeger Beispiel", LocalDate.of(2026, 10, 15), 6420L), listOf(alt.aussteller, alt.datum, alt.belegbetrag))
        assertTrue(alt.positionen().isEmpty())
    }

    @Test fun gelernterNameUndKategorieHabenVorrang() {
        val v = erkennen(lesen(ERechnungBeispiele.cii()), regeln = listOf(BelegRegel("Dachbau Muster", "Betriebs- / Nebenkosten", "Hausverwaltungskosten", "4970")))
        assertEquals(listOf("Dachbau Muster", "Hausverwaltungskosten", "4970"), listOf(v.aussteller, v.unterkategorie, v.kontoNr)); assertTrue(v.pruefen.isEmpty())
    }

    @Test fun gutschriftenZaehlenNegativUndWerdenNichtMitAusgabenVerbunden() {
        val ausgabe = listOf(BankTransaction("t", "k", "2026-11-25", amount = -245.0, counterparty = "Dachbau Muster", counterpartyIban = "DE02120300000000202051"))
        for (xml in listOf(ERechnungBeispiele.cii(art = "381"), ERechnungBeispiele.ubl("CreditNote"))) {
            val v = erkennen(lesen(xml), ausgabe)
            assertTrue(requireNotNull(v.betragCent) < 0); assertNull(v.bankbuchung); assertTrue(BelegAngabe.BETRAG in v.pruefen); assertTrue(v.beschreibung.startsWith("Gutschrift"))
            assertEquals(v.betragCent!! / 100.0, v.positionen.sumOf { it.gesamtpreis }, 0.001)
        }
        assertEquals(-24500L, lesen(ERechnungBeispiele.cii(art = "381", netto = "-205.88", brutto = "-245.00")).belegbetrag)
    }

    @Test fun abschlagBezahltFremdwaehrungUndUnpassendePositionen() {
        val rest = lesen(ERechnungBeispiele.cii(offen = "100.00"))
        assertEquals(10000L, rest.belegbetrag); assertTrue(rest.angaben(heute).betrag.pruefen!!.contains("245,00 €")); assertTrue(rest.positionen().isEmpty())
        assertEquals(24500L, lesen(ERechnungBeispiele.cii(offen = "0.00")).belegbetrag)
        val fremd = lesen(ERechnungBeispiele.cii(waehrung = "USD"))
        assertNull(fremd.angaben(heute).betrag.wert); assertTrue(fremd.positionen().isEmpty())
        // Rabatt auf die ganze Rechnung oder eine Rabattzeile: Die Positionen ergeben die Summe nicht.
        assertTrue(lesen(ERechnungBeispiele.cii(brutto = "200.00")).positionen().isEmpty())
        assertTrue(lesen(ERechnungBeispiele.cii(zweiteZeile = "-55.88", brutto = "112.00")).positionen().isEmpty())
        assertNull(lesen(ERechnungBeispiele.cii(zahlweg = "ZZZ")).zahlungsart)
        assertEquals("Datum liegt in der Zukunft", rest.angaben(LocalDate.of(2026, 11, 1)).datum.pruefen)
    }

    @Test fun rechnungWirdAusDemPdfGelesen() {
        val xml = ERechnungBeispiele.cii().toByteArray()
        for (gepackt in listOf(true, false)) {
            val pdf = ERechnungBeispiele.pdf("AGB.xml" to "<agb>stream endstream</agb>".toByteArray(), "factur-x.xml" to xml, gepackt = gepackt)
            assertArrayEquals(xml, ERechnungDatei.anhaenge(pdf).single())
            assertEquals("RE-2026-118", ERechnungDatei.lesen(datei("r.pdf", pdf)).single().nummer)
        }
        assertEquals(1, ERechnungDatei.lesen(datei("doppelt.pdf", ERechnungBeispiele.pdf("a.xml" to xml, "b.xml" to xml))).size)
        assertTrue(ERechnungDatei.lesen(datei("ohne.pdf", ERechnungBeispiele.pdf())).isEmpty())
        assertTrue(ERechnungDatei.lesen(datei("kaputt.pdf", ERechnungBeispiele.pdf("a.xml" to xml).copyOf(900))).isEmpty())
    }

    @Test fun gefaehrlicheOderFremdeXmlWirdAbgelehnt() {
        val angriff = ERechnungBeispiele.cii().replace("<rsm:CrossIndustryInvoice", "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><rsm:CrossIndustryInvoice")
        for (xml in listOf(angriff, "<Invoice><ID>1</ID></Invoice>", "<html/>", "kein xml", "", ERechnungBeispiele.cii().take(900))) assertNull(ERechnungLesen.lesen(xml.toByteArray()))
        assertEquals("Dachbau Muster GmbH", ERechnungLesen.lesen(ERechnungBeispiele.cii().replace("UTF-8", "UTF-16").toByteArray(Charsets.UTF_16))?.aussteller)
        // Eine riesige Datei in wenigen Kilobyte darf den Speicher nicht füllen.
        assertTrue(ERechnungDatei.anhaenge(ERechnungBeispiele.pdf("a.xml" to (ERechnungBeispiele.cii() + " ".repeat(6 * 1024 * 1024)).toByteArray())).isEmpty())
    }

    @Test fun reineXmlWirdLesbaresPdfMitUnveraendertemOriginal() {
        val xml = ERechnungBeispiele.cii().toByteArray()
        val original = ReceiptOriginalStorage(app).importOriginal(Uri.fromFile(datei("Rechnung 118.XML", xml)))
        val pdf = LocalOriginalPath.resolve(app, original.localUri)
        assertEquals(listOf("Rechnung 118.pdf", "application/pdf", StableDocumentIdentity.sha256(pdf.readBytes()), pdf.length()),
            listOf(original.originalFilename, original.mimeType, original.sha256, original.fileSizeBytes))
        ReceiptOriginalStorage.validate(listOf(original))
        File("build/reports/e-rechnung").apply { mkdirs() }.resolve("lesefassung.pdf").writeBytes(pdf.readBytes())
        assertEquals("application/pdf" to "pdf", DatevOriginalAttachmentPolicy.detect(pdf))
        PDDocument.load(pdf).use { document ->
            val anhang = document.documentCatalog.names.embeddedFiles.names.values.single()
            assertArrayEquals(xml, anhang.embeddedFile.toByteArray())
            val text = PDFTextStripper().getText(document)
            for (teil in listOf("Dachbau Muster GmbH", "Erika Beispiel", "RE-2026-118", "18.11.2026", "2 x Dachrinne reinigen: 150,00 EUR, 19 % USt.", "Brutto: 245,00 EUR",
                "DE02120300000000202051", "Fällig am 02.12.2026", "(für Ihren Auftrag) \\ Größe")) assertTrue(teil, teil in text)
        }
        assertEquals("RE-2026-118", ERechnungDatei.lesen(pdf).single().nummer)
        val fehler = assertThrows(IllegalStateException::class.java) { ReceiptOriginalStorage(app).importOriginal(Uri.fromFile(datei("camt.xml", "<Document/>".toByteArray()))) }
        assertEquals("Diese XML-Datei ist keine lesbare E-Rechnung.", fehler.message)
    }

    @Test fun langeRechnungBekommtMehrereSeiten() {
        val zeile = Regex("<ram:IncludedSupplyChainTradeLineItem>.*?</ram:IncludedSupplyChainTradeLineItem>").find(ERechnungBeispiele.cii())!!.value
        val xml = ERechnungBeispiele.cii().replaceFirst(zeile, zeile.repeat(120)).toByteArray()
        PDDocument.load(requireNotNull(ERechnungDatei.alsPdf(datei("lang.xml", xml)))).use { assertTrue(it.numberOfPages >= 3) }
    }
}
