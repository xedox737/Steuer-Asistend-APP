package com.example.app.belege

import com.example.data.BankTransaction
import com.example.data.Receipt
import com.example.ui.ReceiptCategories
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

/** Alle Belege, Namen und Kontonummern sind erfunden. */
class BelegErkennenTest {
    private val heute = LocalDate.of(2026, 12, 27)
    private val erkennen = BelegErkennen(ReceiptCategories::getSuggestedKonto)
    private val iban = "DE89370400440532013000" // öffentliche Beispiel-IBAN
    private val hausA = BelegObjekt("a", "Haus A", "Musterstraße 12, 12345 Musterstadt", "Musterstadt",
        listOf(BelegEinheit("we-1", "WE01", "EG links", "Erika Beispiel"), BelegEinheit("we-2", "WE02", "OG rechts", "Max Probe")))
    private val hausB = BelegObjekt("b", "Haus B", "Beispielweg 3 a", "Probedorf", listOf(BelegEinheit("b-1", "WE01", "EG", "")))

    private val handwerker = """
        Dachbau Muster GmbH · Werkstr. 5 · 12345 Musterstadt
        Herrn
        Max Mustermann
        Privatweg 7
        Rechnung Nr. RE-2026-118 Rechnungsdatum: 18.11.2026
        Kundennummer 4711 Leistungszeitraum 02.11.2026 bis 06.11.2026
        Bauvorhaben: Musterstr. 12, 12345 Musterstadt, WE 01
        Pos Menge Bezeichnung Einzelpreis Gesamt
        1 2,00 Std Dachrinne reinigen 50,00 100,00
        2 1 Stk Ablaufrohr 1.134,45 1.134,45
        Summe netto 1.234,45 €
        zzgl. 19 % MwSt. 234,55 €
        Rechnungsbetrag 1.469,00 €
        Zahlbar bis 02.12.2026 ohne Abzug, bei Zahlung in 7 Tagen 2 % Skonto 1.439,62 €
        Bitte überweisen Sie auf IBAN DE89 3704 0044 0532 0130 00
    """

    private fun lies(text: String, regeln: List<BelegRegel> = emptyList(), belege: List<Receipt> = emptyList(), objekte: List<BelegObjekt> = listOf(hausA, hausB),
        buchungen: List<BankTransaction> = emptyList(), ausBuchung: BankTransaction? = null, eigene: Set<String> = emptySet()) =
        erkennen.erkennen(BelegErkennen.Eingabe(text.trimIndent().lines(), heute, regeln, belege, objekte, buchungen, eigene, ausBuchung))
    private fun buchung(id: String, betrag: Double, name: String = "Dachbau Muster", zweck: String = "", iban: String = "", datum: String = "2026-12-01", objekt: String = "") =
        BankTransaction(id, "konto", datum, amount = betrag, counterparty = name, counterpartyIban = iban, purpose = zweck, propertyId = objekt)
    private fun beleg(id: Int, name: String, haupt: String, unter: String, objekt: String = "a", datum: String = "2026-01-01", betrag: Double = 1.0) =
        Receipt(id = id, aussteller = name, datum = datum, uhrzeit = "", bruttobetrag = betrag, hauptkategorie = haupt, unterkategorie = unter, kontoNr = "4830", beschreibung = "", propertyId = objekt)

    @Test fun craftsmanInvoiceIsReadAndAssigned() = with(lies(handwerker)) {
        assertEquals("Dachbau Muster GmbH", aussteller); assertEquals("2026-11-18", datum); assertEquals(146_900L, betragCent)
        assertEquals("Rechnung RE-2026-118", beschreibung); assertEquals("Überweisung", zahlungsart)
        assertEquals(listOf("a", "we-1", "WE01"), listOf(propertyId, unitId, unitName))
        // Neuer Aussteller und fehlende Kategorie werden markiert, der Rest ist eindeutig.
        assertEquals("", hauptkategorie); assertEquals(setOf(BelegAngabe.AUSSTELLER, BelegAngabe.KATEGORIE), pruefen.keys)
    }

    @Test fun learnedVendorFillsCategoryWithoutQuestions() {
        val regel = BelegRegel("Dachbau Muster GmbH & Co. KG", "Renovierungs- / Reparaturkosten & Investitionen", "Dach & Fassade", "4830")
        with(lies(handwerker, listOf(regel))) {
            assertEquals(regel.aussteller, aussteller); assertEquals("Dach & Fassade", unterkategorie); assertEquals("4830", kontoNr); assertTrue(pruefen.toString(), pruefen.isEmpty())
        }
        // Zwei Kategorien beim selben Aussteller: Vorschlag ja, aber markiert.
        val belege = listOf(beleg(1, "Dachbau Muster GmbH", regel.hauptkategorie, "Dach & Fassade"), beleg(2, "Dachbau Muster GmbH", "Betriebs- / Nebenkosten", "Regelmäßige Dachrinnenreinigung & Fassadenreinigung"))
        assertEquals(setOf(BelegAngabe.KATEGORIE), lies(handwerker, listOf(regel), belege).pruefen.keys)
    }

    @Test fun tillReceiptUsesItsTotalNotTheCashGiven() = with(lies("""
        BAUMARKT PROBE
        Industrieweg 1
        Schrauben 4,99 A
        Farbe weiss 34,95 A
        SUMME EUR 39,94
        Bar EUR 50,00
        Rückgeld EUR 10,06
        MwSt 19% Netto 33,56 6,38
        24.12.2026 14:05 Bon-Nr. 8812
    """)) {
        assertEquals(3_994L, betragCent); assertFalse(BelegAngabe.BETRAG in pruefen)
        assertEquals("2026-12-24", datum); assertEquals("14:05", uhrzeit); assertFalse(BelegAngabe.DATUM in pruefen)
        assertEquals("BAUMARKT PROBE", aussteller); assertEquals("Bar", zahlungsart)
        assertEquals("", propertyId); assertTrue(BelegAngabe.OBJEKT in pruefen)
    }

    @Test fun totalInTaxTableIsTheLastColumn() = with(lies("""
        Elektro Probe GmbH
        Datum 03.11.26
        Netto MwSt 19% Brutto
        Gesamtbetrag 100,00 19,00 119,00
    """)) { assertEquals(11_900L, betragCent); assertEquals("2026-11-03", datum); assertFalse(BelegAngabe.BETRAG in pruefen) }

    @Test fun labelAndValueMayStandBelowEachOther() = with(lies("""
        Versicherung Probe AG
        Rechnungsdatum
        3. März 2026
        Rechnungsbetrag
        412,80 €
        Wohngebäudeversicherung
    """)) {
        assertEquals("2026-03-03", datum); assertEquals(41_280L, betragCent)
        assertEquals("Betriebs- / Nebenkosten" to "Gebäudeversicherung", hauptkategorie to unterkategorie); assertTrue(BelegAngabe.KATEGORIE in pruefen)
    }

    @Test fun unclearValuesAreMarkedOrLeftEmpty() {
        with(lies("Firma Unklar\nPosition 12,50\nPosition 30,00")) { assertNull(betragCent); assertEquals("", datum); assertTrue(pruefen.keys.containsAll(listOf(BelegAngabe.BETRAG, BelegAngabe.DATUM))) }
        with(lies("Probe GmbH\nGesamtbetrag 1.000,00\nabzgl. Anzahlung 300,00\nZu zahlen 700,00")) { assertEquals(100_000L, betragCent); assertTrue(BelegAngabe.BETRAG in pruefen) }
        with(lies("Probe GmbH\nSumme netto 100,00\nMwSt 19,00\nRechnungsbetrag 191,00")) { assertTrue(BelegAngabe.BETRAG in pruefen) }
        with(lies("Probe GmbH\nRechnungsbetrag 80,00 CHF")) { assertTrue(BelegAngabe.BETRAG in pruefen) }
        with(lies("Probe GmbH\nRechnungsdatum 01.02.2027")) { assertTrue(BelegAngabe.DATUM in pruefen) }
        with(lies("Probe GmbH\nLieferdatum 01.02.2026\nFällig am 03.03.2026")) { assertEquals("", datum) }
        assertEquals("", lies("Probe GmbH\nWir akzeptieren Visa, girocard und PayPal").zahlungsart)
    }

    @Test fun bankTransactionConfirmsAmountAndVendor() {
        val passend = buchung("t1", -1469.0, "DACHBAU MUSTER GMBH", "Rechnung RE-2026-118", iban)
        with(lies(handwerker, buchungen = listOf(passend, buchung("t2", -1469.0, "Andere Firma"), buchung("t3", 1469.0)))) {
            assertEquals("t1", bankbuchung?.transactionId); assertTrue(bankbuchung!!.eindeutig); assertFalse(BelegAngabe.AUSSTELLER in pruefen)
        }
        assertFalse(lies(handwerker, buchungen = listOf(buchung("t1", -1469.0))).bankbuchung!!.eindeutig)
        // Zwei gleich gute, eine weit entfernte, eine schon zugeordnete oder private Buchung: keine Zuordnung.
        assertNull(lies(handwerker, buchungen = listOf(buchung("t1", -1469.0), buchung("t2", -1469.0))).bankbuchung)
        assertNull(lies(handwerker, buchungen = listOf(buchung("t1", -1469.0, datum = "2025-11-20"), buchung("t2", -1469.0).copy(reconciliationStatus = "MATCHED"),
            buchung("t3", -1469.0).copy(classification = "PRIVATE_IGNORED"))).bankbuchung)
        // Die eigene IBAN auf einer Lastschrift-Rechnung sagt nichts über den Aussteller.
        assertEquals("Dachbau Muster GmbH", lies(handwerker, buchungen = listOf(buchung("t9", -5.0, "Eigenes Konto", iban = iban)), eigene = setOf(iban)).aussteller)
    }

    @Test fun receiptFromTransactionKeepsItsPropertyAndFlagsAnotherAmount() {
        with(lies(handwerker, ausBuchung = buchung("t1", -1400.0, objekt = "b"))) {
            assertEquals("b", propertyId); assertEquals("Weicht von der Bankbuchung ab", pruefen[BelegAngabe.BETRAG]); assertNull(bankbuchung)
        }
    }

    @Test fun propertyIsNeverGuessed() {
        val gleich = hausB.copy(adresse = "Muster Str. 12", ort = "Probedorf")
        assertEquals("a", lies(handwerker, objekte = listOf(hausA, gleich)).propertyId)
        with(lies("Probe GmbH\nMusterstraße 12", objekte = listOf(hausA, gleich))) { assertEquals("", propertyId); assertTrue(BelegAngabe.OBJEKT in pruefen) }
        assertEquals("", lies("Probe GmbH\nMusterstraße 120").propertyId)
        assertEquals("b", lies("Probe GmbH\nBeispielweg 3a").propertyId)
        with(lies("Probe GmbH\nMusterstr. 12\nMieterin Erika Beispiel")) { assertEquals("we-1", unitId); assertTrue(BelegAngabe.OBJEKT in pruefen) }
        assertEquals("", lies("Probe GmbH\nMusterstr. 12\nWE01 und WE02").unitId)
    }

    @Test fun tenantOnAnInvoiceIsNotItsVendorAndDuplicatesAreReported() {
        val miete = beleg(1, "Max Mustermann", "Miete, Nebenkosten & Kaution", "Warmmiete")
        assertEquals("Dachbau Muster GmbH", lies(handwerker, belege = listOf(miete)).aussteller); assertFalse(lies(handwerker, belege = listOf(miete)).schonErfasst)
        assertTrue(lies(handwerker, belege = listOf(beleg(2, "Dachbau Muster", "Sonstige Ausgaben", "Sonstiges", datum = "2026-11-18", betrag = 1469.0))).schonErfasst)
    }

    @Test fun piecesOfASkewedPhotoBecomeLines() = assertEquals(listOf("Rechnung 18.11.2026", "Rechnungsbetrag 245,00 €"), BelegText.zeilen(listOf(
        BelegTextStueck("Rechnungsbetrag", 10, 100, 200, 120), BelegTextStueck("Rechnung", 10, 10, 120, 30),
        BelegTextStueck("245,00 €", 400, 108, 500, 128), BelegTextStueck("18.11.2026", 400, 17, 500, 37))))

    @Test fun checksumsAndCategoriesAreValid() {
        assertTrue(BelegAngabenLesen.ibanStimmt(iban)); assertFalse(BelegAngabenLesen.ibanStimmt(iban.replaceFirst("370", "376")))
        BelegErkennen.stichworte.forEach { (_, kategorie) -> assertTrue("$kategorie", kategorie.second in ReceiptCategories.subCategoriesMap.getValue(kategorie.first)) }
    }
}
