package com.example.app.dokumente

import com.example.data.ManagedDocumentType
import com.example.data.ManagedDocumentType.*

/** Wie ein Wert geschrieben wird: Beträge und Flächen ohne Einheit („1.250,00“), Daten als JJJJ-MM-TT. */
internal enum class Feldart { TEXT, ZAHL, DATUM, JAHR }

/** Eine Eckangabe. [arten] leer: bei jeder Art möglich. [hinweis] erklärt sie der KI, wo der Name nicht reicht. */
internal data class Dokumentfeld(val key: String, val name: String, val art: Feldart, val arten: Set<ManagedDocumentType>, val hinweis: String = "")

/** Alle Eckangaben, die aus Dokumenten gelesen werden. Regeln und jede KI benutzen dieselbe Liste. */
internal object DokumentFelder {
    private val kauf = setOf(KAUFVERTRAG, NOTARUNTERLAGE, KAUFPREISAUFTEILUNG, GRUNDBUCHAUSZUG)
    private val kredit = setOf(DARLEHENSVERTRAG, ZINSBESCHEINIGUNG)
    private val rechnung = setOf(RECHNUNG, KASSENBON)
    private val miete = setOf(MIETVERTRAG, UEBERGABEPROTOKOLL)
    private val bau = setOf(SANIERUNGSUNTERLAGE, BAUUNTERLAGE, PV_UNTERLAGE)
    private val gebaeude = setOf(KAUFVERTRAG, ENERGIEAUSWEIS, WOHNFLAECHENBERECHNUNG, GRUNDRISS, SONSTIGES)

    val alle: List<Dokumentfeld> = listOf(
        Dokumentfeld("aussteller", "Aussteller", Feldart.TEXT, rechnung + bau, "Firma, die den Beleg oder die Unterlage geschrieben hat, nicht der Empfänger"),
        Dokumentfeld("rechnungsnummer", "Rechnungsnummer", Feldart.TEXT, rechnung),
        Dokumentfeld("rechnungsbetrag", "Rechnungsbetrag", Feldart.ZAHL, rechnung, "Endbetrag mit Mehrwertsteuer"),
        Dokumentfeld("leistung", "Leistung", Feldart.TEXT, rechnung + bau, "was geliefert oder gearbeitet wurde, kurz und mit Wörtern aus dem Text"),
        Dokumentfeld("leistungsdatum", "Leistungsdatum", Feldart.DATUM, rechnung),
        Dokumentfeld("faelligkeit", "Zahlbar bis", Feldart.DATUM, rechnung + GRUNDSTEUERDOKUMENT),
        Dokumentfeld("objektadresse", "Objektadresse", Feldart.TEXT, kauf + gebaeude + MIETVERTRAG + GRUNDSTEUERDOKUMENT + VERSICHERUNGSPOLICE,
            "Straße, Hausnummer und Ort der Immobilie, um die es geht; niemals die Anschrift von Absender, Empfänger, Käufer, Mieter oder Vermieter"),
        Dokumentfeld("objektart", "Objektart", Feldart.TEXT, setOf(SONSTIGES)),
        Dokumentfeld("kaufpreis", "Kaufpreis", Feldart.ZAHL, kauf + SONSTIGES),
        Dokumentfeld("kaufvertragsdatum", "Kaufvertragsdatum", Feldart.DATUM, kauf),
        Dokumentfeld("notartermin", "Notartermin", Feldart.DATUM, setOf(KAUFVERTRAG, NOTARUNTERLAGE)),
        Dokumentfeld("kaeufer", "Käufer", Feldart.TEXT, kauf - GRUNDBUCHAUSZUG),
        Dokumentfeld("verkaeufer", "Verkäufer", Feldart.TEXT, kauf - GRUNDBUCHAUSZUG),
        Dokumentfeld("nutzen_lasten", "Übergang Nutzen und Lasten", Feldart.DATUM, setOf(KAUFVERTRAG, NOTARUNTERLAGE)),
        Dokumentfeld("grundstuecksflaeche", "Grundstücksfläche", Feldart.ZAHL, kauf + GRUNDSTEUERDOKUMENT + SONSTIGES),
        Dokumentfeld("flurstuecke", "Flurstücke", Feldart.TEXT, kauf + GRUNDSTEUERDOKUMENT),
        Dokumentfeld("grundbuchblatt", "Grundbuchblatt", Feldart.TEXT, kauf),
        Dokumentfeld("inventar", "Inventar", Feldart.TEXT, setOf(KAUFVERTRAG, KAUFPREISAUFTEILUNG)),
        Dokumentfeld("pv_anteil", "Photovoltaik-Anteil", Feldart.TEXT, setOf(KAUFVERTRAG, KAUFPREISAUFTEILUNG, PV_UNTERLAGE)),
        Dokumentfeld("stellplaetze", "Stellplätze", Feldart.TEXT, setOf(KAUFVERTRAG, MIETVERTRAG, SONSTIGES)),
        Dokumentfeld("baujahr", "Baujahr", Feldart.JAHR, gebaeude),
        Dokumentfeld("energieausweistyp", "Art des Energieausweises", Feldart.TEXT, setOf(ENERGIEAUSWEIS), "Bedarfsausweis oder Verbrauchsausweis"),
        Dokumentfeld("energiekennwert", "Energiekennwert", Feldart.ZAHL, setOf(ENERGIEAUSWEIS, SONSTIGES), "Endenergie in kWh je m² und Jahr"),
        Dokumentfeld("effizienzklasse", "Effizienzklasse", Feldart.TEXT, setOf(ENERGIEAUSWEIS, SONSTIGES)),
        Dokumentfeld("energietraeger", "Energieträger", Feldart.TEXT, setOf(ENERGIEAUSWEIS)),
        Dokumentfeld("gueltigkeitsdatum", "Gültig bis", Feldart.DATUM, setOf(ENERGIEAUSWEIS)),
        Dokumentfeld("bank", "Bank", Feldart.TEXT, kredit),
        Dokumentfeld("darlehensnummer", "Darlehensnummer", Feldart.TEXT, kredit),
        Dokumentfeld("darlehensbetrag", "Darlehensbetrag", Feldart.ZAHL, kredit),
        Dokumentfeld("sollzins", "Sollzins", Feldart.ZAHL, kredit, "gebundener Sollzinssatz in Prozent, nicht der effektive Jahreszins"),
        Dokumentfeld("tilgung", "Tilgung", Feldart.ZAHL, kredit, "Tilgungssatz in Prozent"),
        Dokumentfeld("monatsrate", "Monatsrate", Feldart.ZAHL, kredit),
        Dokumentfeld("startdatum", "Startdatum", Feldart.DATUM, kredit),
        Dokumentfeld("zinsbindung", "Zinsbindung bis", Feldart.DATUM, kredit),
        Dokumentfeld("laufzeit", "Laufzeit bis", Feldart.DATUM, kredit),
        Dokumentfeld("restschuld", "Restschuld", Feldart.ZAHL, kredit),
        Dokumentfeld("gezahlte_zinsen", "Gezahlte Zinsen", Feldart.ZAHL, setOf(ZINSBESCHEINIGUNG)),
        Dokumentfeld("versicherer", "Versicherer", Feldart.TEXT, setOf(VERSICHERUNGSPOLICE)),
        Dokumentfeld("versicherungsart", "Versicherungsart", Feldart.TEXT, setOf(VERSICHERUNGSPOLICE)),
        Dokumentfeld("versicherungsnummer", "Versicherungsnummer", Feldart.TEXT, setOf(VERSICHERUNGSPOLICE)),
        Dokumentfeld("jahresbeitrag", "Jahresbeitrag", Feldart.ZAHL, setOf(VERSICHERUNGSPOLICE), "Beitrag für ein Jahr mit Versicherungsteuer"),
        Dokumentfeld("deckungssumme", "Deckungssumme", Feldart.ZAHL, setOf(VERSICHERUNGSPOLICE)),
        Dokumentfeld("mieter", "Mieter", Feldart.TEXT, miete, "nur der Name"),
        Dokumentfeld("vertragsbeginn", "Vertragsbeginn", Feldart.DATUM, setOf(MIETVERTRAG, VERSICHERUNGSPOLICE)),
        Dokumentfeld("vertragsende", "Vertragsende", Feldart.DATUM, setOf(MIETVERTRAG, VERSICHERUNGSPOLICE)),
        Dokumentfeld("kaltmiete", "Kaltmiete", Feldart.ZAHL, setOf(MIETVERTRAG), "monatliche Grundmiete oder Nettomiete ohne Nebenkosten"),
        Dokumentfeld("nebenkostenvorauszahlung", "Nebenkostenvorauszahlung", Feldart.ZAHL, setOf(MIETVERTRAG), "monatliche Vorauszahlung auf Betriebs- und Heizkosten"),
        Dokumentfeld("kaution", "Kaution", Feldart.ZAHL, setOf(MIETVERTRAG)),
        Dokumentfeld("uebergabedatum", "Übergabedatum", Feldart.DATUM, setOf(UEBERGABEPROTOKOLL)),
        Dokumentfeld("zaehler_strom", "Zählerstand Strom", Feldart.ZAHL, setOf(UEBERGABEPROTOKOLL)),
        Dokumentfeld("zaehler_gas", "Zählerstand Gas", Feldart.ZAHL, setOf(UEBERGABEPROTOKOLL)),
        Dokumentfeld("zaehler_wasser", "Zählerstand Wasser", Feldart.ZAHL, setOf(UEBERGABEPROTOKOLL)),
        Dokumentfeld("schluessel", "Schlüssel", Feldart.TEXT, setOf(UEBERGABEPROTOKOLL), "Anzahl der übergebenen Schlüssel"),
        Dokumentfeld("wohnflaeche", "Wohnfläche", Feldart.ZAHL, gebaeude + MIETVERTRAG),
        Dokumentfeld("zimmer", "Zimmer", Feldart.ZAHL, setOf(MIETVERTRAG, GRUNDRISS, SONSTIGES)),
        Dokumentfeld("wohnungen", "Wohnungen", Feldart.ZAHL, setOf(ENERGIEAUSWEIS, SONSTIGES)),
        Dokumentfeld("aktenzeichen", "Aktenzeichen", Feldart.TEXT, setOf(GRUNDSTEUERDOKUMENT)),
        Dokumentfeld("grundsteuerwert", "Grundsteuerwert", Feldart.ZAHL, setOf(GRUNDSTEUERDOKUMENT)),
        Dokumentfeld("messbetrag", "Messbetrag", Feldart.ZAHL, setOf(GRUNDSTEUERDOKUMENT)),
        Dokumentfeld("hebesatz", "Hebesatz", Feldart.ZAHL, setOf(GRUNDSTEUERDOKUMENT)),
        Dokumentfeld("grundsteuer", "Grundsteuer im Jahr", Feldart.ZAHL, setOf(GRUNDSTEUERDOKUMENT)),
        Dokumentfeld("jahr", "Jahr", Feldart.JAHR, kredit + GRUNDSTEUERDOKUMENT, "Jahr, für das die Bescheinigung gilt")
    )
    private val nachKey = alle.associateBy { it.key }

    fun feld(key: String): Dokumentfeld? = nachKey[key]
    fun name(key: String): String? = nachKey[key]?.name

    /** Ob die Angabe bei dieser Art vorkommt. Eine Adresse auf einer Rechnung ist zum Beispiel nie die des Objekts. */
    fun passt(key: String, art: ManagedDocumentType): Boolean = nachKey[key]?.let { it.arten.isEmpty() || art in it.arten } ?: true

    /** Nur die passenden Angaben, damit eine KI nicht nach etwas sucht, das es in diesem Dokument nicht gibt. Ohne Art alle. */
    fun fuer(art: ManagedDocumentType?): List<Dokumentfeld> = if (art == null) alle else alle.filter { passt(it.key, art) }

    /** Die Liste für eine KI, eine Angabe je Zeile. Ohne erkannte Art steht dabei, wohin eine Angabe gehört. */
    fun fuerKi(art: ManagedDocumentType?): String = fuer(art).joinToString("\n") { feld ->
        "- ${feld.key}: ${feld.name}" + (if (feld.art == Feldart.DATUM) " (JJJJ-MM-TT)" else "") + (if (feld.hinweis.isEmpty()) "" else ", ${feld.hinweis}")
    }
}
