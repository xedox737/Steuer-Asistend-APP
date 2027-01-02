package com.example.app.dokumente

import com.example.data.ManagedDocumentType
import com.example.data.ManagedDocumentType.*
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Erfundene Dokumente, so wie die Texterkennung sie liefert: Zeile für Zeile, Spalten durch drei Leerzeichen getrennt. */
class DokumentLesenTest {
    private val heute = LocalDate.of(2027, 1, 2)
    private fun lesen(text: String, art: ManagedDocumentType? = null) = DokumentLesen.lesen(text.trimIndent(), heute, art)
    private fun pruefe(text: String, art: ManagedDocumentType?, datum: String?, vararg werte: Pair<String, String>) {
        val inhalt = lesen(text)
        assertEquals(art, inhalt.art); assertEquals(datum, inhalt.datum?.toString())
        assertEquals(werte.toList().joinToString("\n"), inhalt.angaben.map { it.key to it.wert }.joinToString("\n"))
    }

    @Test fun rechnung() = pruefe("""
        [Seite 1]
        Musterbau Haustechnik GmbH
        Musterbau Haustechnik GmbH · Werkweg 8 · 12345 Musterstadt   Rechnung
        Erika Beispiel   Rechnungsnummer: RE-2026-0815
        Beispielgasse 3   Rechnungsdatum: 24.08.2026
        54321 Beispielort   Kundennummer: 10077
        Betreff: Austausch Umwälzpumpe Heizung
        Pos.   Bezeichnung   Menge   Einzelpreis   Gesamt
        1   Hocheffizienzpumpe   1   389,00   389,00
        2   Arbeitszeit Monteur   3   62,00   186,00
        Nettobetrag   575,00 €
        zzgl. 19 % MwSt.   109,25 €
        Gesamtbetrag   684,25 €
        Zahlbar bis 07.09.2026 ohne Abzug.
        IBAN DE02 1203 0000 0000 2020 51
    """, RECHNUNG, "2026-08-24", "aussteller" to "Musterbau Haustechnik GmbH", "rechnungsnummer" to "RE-2026-0815", "rechnungsbetrag" to "684,25",
        "leistung" to "Austausch Umwälzpumpe Heizung", "faelligkeit" to "2026-09-07")

    @Test fun adressenAufEinerRechnungSindNieDieObjektadresse() {
        val angaben = lesen("Rechnung\nMuster GmbH, Werkweg 8, 12345 Musterstadt\nObjekt: Lindenweg 12\nBaujahr 1994\nGesamtbetrag 100,00 €\nMwSt.").angaben.map { it.key }
        assertTrue(angaben.toString(), "objektadresse" !in angaben && "baujahr" !in angaben && "ort" !in angaben)
    }

    @Test fun mietvertrag() = pruefe("""
        [Seite 1]
        Wohnraummietvertrag
        Zwischen
        Erika Beispiel, Beispielgasse 3, 54321 Beispielort
        – nachfolgend Vermieterin genannt –
        und
        Max Mustermann, geb. 01.02.1990, Altstraße 5, 12345 Musterstadt
        – nachfolgend Mieter genannt –
        § 1 Mietsache
        Im Haus Musterstraße 1, 12345 Musterstadt, wird die Wohnung im Obergeschoss links vermietet.
        Sie hat 3 Zimmer, Küche und Bad. Die Wohnfläche beträgt ca. 68,5 m².
        § 2 Mietzeit
        Das Mietverhältnis beginnt am 1. Oktober 2026 und läuft auf unbestimmte Zeit.
        [Seite 2]
        § 3 Miete
        Die Nettokaltmiete beträgt monatlich   620,00 €
        Vorauszahlung auf die Betriebskosten   180,00 €
        Gesamtmiete   800,00 €
        § 4 Mietsicherheit
        Der Mieter zahlt eine Kaution in Höhe von drei Monatsmieten, das sind 1.860,00 €.
        Musterstadt, den 15.09.2026
    """, MIETVERTRAG, "2026-09-15", "objektadresse" to "Musterstraße 1, 12345 Musterstadt", "mieter" to "Max Mustermann", "vertragsbeginn" to "2026-10-01",
        "kaltmiete" to "620,00", "nebenkostenvorauszahlung" to "180,00", "kaution" to "1.860,00", "wohnflaeche" to "68,5", "zimmer" to "3")

    @Test fun versicherung() = pruefe("""
        Beispiel Versicherung AG   Versicherungsschein
        Frau   Versicherungsnummer   WG 4711-0815
        Erika Beispiel   Datum   12.11.2026
        Ihre Wohngebäudeversicherung
        Versicherungsort: Lindenweg 12, 12345 Musterstadt
        Versicherungsbeginn 01.01.2027, 12 Uhr
        Ablauf 01.01.2028
        Versicherungssumme 2.450.000 €
        Jahresbeitrag inkl. Versicherungsteuer   612,48 €
        Versicherungsnehmer: Erika Beispiel
    """, VERSICHERUNGSPOLICE, "2026-11-12", "objektadresse" to "Lindenweg 12, 12345 Musterstadt", "versicherer" to "Beispiel Versicherung AG", "versicherungsart" to "Wohngebäudeversicherung",
        "versicherungsnummer" to "WG 4711-0815", "jahresbeitrag" to "612,48", "deckungssumme" to "2.450.000", "vertragsbeginn" to "2027-01-01", "vertragsende" to "2028-01-01")

    @Test fun darlehen() = pruefe("""
        Musterbank eG
        Immobiliar-Verbraucherdarlehensvertrag
        Darlehensnummer: 600 123 456
        Darlehensnehmer: Erika Beispiel
        Nettodarlehensbetrag   250.000,00 EUR
        Gebundener Sollzinssatz   3,45 % p. a.
        Effektiver Jahreszins   3,52 %
        Anfängliche Tilgung   2,00 % p. a.
        Monatliche Rate   1.135,42 EUR
        Sollzinsbindung bis 30.06.2036
        Musterstadt, den 20.05.2026
    """, DARLEHENSVERTRAG, "2026-05-20", "bank" to "Musterbank eG", "darlehensnummer" to "600 123 456", "darlehensbetrag" to "250.000,00", "sollzins" to "3,45",
        "tilgung" to "2,00", "monatsrate" to "1.135,42", "zinsbindung" to "2036-06-30")

    @Test fun zinsbescheinigung() = pruefe("""
        Sparkasse Musterstadt
        Zinsbescheinigung für das Jahr 2025
        Darlehenskonto 600123456
        Gezahlte Zinsen   8.412,77 EUR
        Restschuld am 31.12.2025   241.108,15 EUR
        Musterstadt, den 14.01.2026
    """, ZINSBESCHEINIGUNG, "2026-01-14", "bank" to "Sparkasse Musterstadt", "restschuld" to "241.108,15", "gezahlte_zinsen" to "8.412,77", "jahr" to "2025")

    @Test fun grundsteuer() = pruefe("""
        Stadt Musterstadt   Datum: 10.01.2026
        Grundsteuerbescheid 2026
        Kassenzeichen: 5.0102.000123.4
        Lage des Grundstücks: Lindenweg 12
        Messbetrag   Hebesatz   Jahresbetrag
        98,40 EUR   410 %   403,44 EUR
    """, GRUNDSTEUERDOKUMENT, "2026-01-10", "objektadresse" to "Lindenweg 12", "aktenzeichen" to "5.0102.000123.4", "messbetrag" to "98,40", "hebesatz" to "410", "grundsteuer" to "403,44", "jahr" to "2026")

    @Test fun energieausweis() = pruefe("""
        ENERGIEAUSWEIS für Wohngebäude
        Gültig bis: 14.03.2034   Registriernummer: BW-2024-001234567
        Adresse   Lindenweg 12, 12345 Musterstadt
        Baujahr Gebäude   1994
        Baujahr Wärmeerzeuger   2011
        Anzahl Wohnungen   6
        Wesentliche Energieträger für Heizung   Erdgas
        Endenergieverbrauch des Gebäudes   118,4 kWh/(m²·a)
        Energieeffizienzklasse   D
    """, ENERGIEAUSWEIS, null, "objektadresse" to "Lindenweg 12, 12345 Musterstadt", "baujahr" to "1994", "energieausweistyp" to "Verbrauchsausweis", "energiekennwert" to "118,4",
        "effizienzklasse" to "D", "energietraeger" to "Erdgas", "gueltigkeitsdatum" to "2034-03-14", "wohnungen" to "6")

    @Test fun kaufvertrag() = pruefe("""
        Notarin Dr. Beate Beispiel
        Kaufvertrag
        Verhandelt zu Musterstadt am 03.02.2024
        Verkäufer: Hans Altbesitz
        Käufer: Erika Beispiel
        Grundbuch von Musterstadt, Blatt 1234, Flurstück 567/8, Größe 812 m²
        Lage: Lindenweg 12, 12345 Musterstadt
        Der Kaufpreis beträgt 510.000,00 €.
        Besitz, Nutzen und Lasten gehen am 01.04.2024 auf den Käufer über.
        Die Auflassung wird erklärt.
    """, KAUFVERTRAG, "2024-02-03", "objektadresse" to "Lindenweg 12, 12345 Musterstadt", "kaufpreis" to "510.000,00", "kaufvertragsdatum" to "2024-02-03", "kaeufer" to "Erika Beispiel", "verkaeufer" to "Hans Altbesitz",
        "nutzen_lasten" to "2024-04-01", "grundstuecksflaeche" to "812", "flurstuecke" to "567/8", "grundbuchblatt" to "1234")

    @Test fun uebergabe() = pruefe("""
        Wohnungsübergabeprotokoll
        Mieter: Max Mustermann
        Datum der Übergabe: 30.09.2026
        Strom Nr. 1EMH0012345678   Zählerstand 12.345 kWh
        Gas Nr. 7GMT99   Stand: 4.711,5 m³
        Kaltwasser Nr. 88   Stand 231
        Haustürschlüssel: 3
        Mängel: keine
    """, UEBERGABEPROTOKOLL, "2026-09-30", "mieter" to "Max Mustermann", "uebergabedatum" to "2026-09-30", "zaehler_strom" to "12.345", "zaehler_gas" to "4.711,5", "zaehler_wasser" to "231", "schluessel" to "3")

    @Test fun exposeBleibtSonstiges() = pruefe("""
        Exposé
        Gepflegtes Mehrfamilienhaus in Musterstadt
        Kaufpreis: 685.000 €
        Wohnfläche: ca. 412 m²   Grundstücksfläche: 790 m²
        Wohnungen: 6   Garagen: 4   Baujahr: 1994
        Kaltmiete im Jahr 39.600 €, Mieter seit langem, Kaution hinterlegt
    """, null, null, "objektart" to "Mehrfamilienhaus", "kaufpreis" to "685.000", "grundstuecksflaeche" to "790", "stellplaetze" to "4", "baujahr" to "1994", "wohnflaeche" to "412", "wohnungen" to "6")

    @Test fun abrechnungIstKeineRechnungUndKeinMietvertrag() {
        val text = "Betriebskostenabrechnung 2025\nMieter: Max Mustermann\nVermieter: Erika Beispiel\nVorauszahlung 1.800,00 €\nKaltmiete\nMietverhältnis\nGesamtbetrag 2.010,00 €\nKaution"
        assertNull(lesen(text).art)
    }

    @Test fun ohneBeschriftungWirdNichtsErfunden() {
        val inhalt = lesen("Hallo Erika,\nanbei 3 Fotos vom 12.03.2026, es kostet vielleicht 500,00 €.\n12345 Musterstadt")
        assertEquals(Dokumentinhalt(null, null, emptyList()), inhalt)
        assertEquals(Dokumentinhalt(null, null, emptyList()), lesen("  "))
    }

    @Test fun widerspruechlicheWerteWerdenMarkiert() {
        val miete = lesen("Mietvertrag\nVermieter\nKaltmiete 620,00 €\nNettokaltmiete 650,00 €").angaben.single { it.key == "kaltmiete" }
        assertEquals("620,00", miete.wert); assertTrue(!miete.sicher)
    }

    @Test fun betriebsUndHeizkostenWerdenZusammengerechnet() {
        fun neben(text: String) = lesen("Mietvertrag\nVermieter\n$text").angaben.single { it.key == "nebenkostenvorauszahlung" }
        assertEquals(Dokumentangabe("nebenkostenvorauszahlung", "180,00"), neben("Betriebskostenvorauszahlung   120,00 €\nHeizkostenvorauszahlung   60,00 €"))
        assertEquals("180,00", neben("Vorauszahlung Betriebs- und Heizkosten   180,00 €").wert)
        assertEquals("150,00", neben("Nebenkosten monatlich 150,00 €").wert)
    }

    @Test fun gewaehlteArtBestimmtDieAngaben() {
        val text = "Schreiben\nVersicherungsnummer 77-123\nKaltmiete 500,00 €"
        assertEquals(listOf("versicherungsnummer"), lesen(text, VERSICHERUNGSPOLICE).angaben.map { it.key })
        assertEquals(listOf("kaltmiete"), lesen(text, MIETVERTRAG).angaben.map { it.key })
    }

    @Test fun sehrLangeDokumenteBleibenLesbar() {
        val seite = (1..45).joinToString("\n") { "§ $it Der Mieter und der Vermieter vereinbaren zur Wohnung, zur Miete und zu den Betriebskosten weitere Bestimmungen mit 12,50 € und 3 Zimmern" }
        val text = "Mietvertrag\nKaltmiete 620,00 €\n" + (1..50).joinToString("\n") { "[Seite $it]\n$seite" }
        ManagedDocumentType.entries.forEach { art ->
            val start = System.nanoTime(); lesen(text, art); val dauer = (System.nanoTime() - start) / 1_000_000
            println("DAUER $art $dauer"); assertTrue("$art: $dauer ms", dauer < 15_000)
        }
    }

    @Test fun jedesFeldHatNamenUndPasstZuSeinenArten() {
        assertEquals(DokumentFelder.alle.size, DokumentFelder.alle.map { it.key }.toSet().size)
        assertTrue(!DokumentFelder.passt("objektadresse", RECHNUNG) && !DokumentFelder.passt("objektadresse", KASSENBON) && DokumentFelder.passt("objektadresse", KAUFVERTRAG))
        assertTrue("objektadresse" !in DokumentFelder.fuerKi(RECHNUNG) && "rechnungsbetrag" in DokumentFelder.fuerKi(RECHNUNG))
        // Ein unbekanntes Feld einer KI bleibt ein Vorschlag, den der Nutzer sieht.
        assertTrue(DokumentFelder.passt("sondervereinbarung", RECHNUNG))
    }
}
