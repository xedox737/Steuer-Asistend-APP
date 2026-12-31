package com.example.assistent.regeln

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.Belegzuordnung
import com.example.data.BankTransaction
import com.example.data.Receipt

/** Was der Nutzer dem Assistenten je Aufgabe erlaubt. */
enum class Freiheit(val titel: String) { AUS("Aus"), VORSCHLAGEN("Vorschlagen"), SELBST("Selbst") }

/** [grenze] sagt, wann der Assistent etwas selbst erledigt. Löschen, Senden und Freigaben gibt es hier absichtlich nicht. */
enum class Aufgabe(val titel: String, val grenze: String) {
    BELEGE("Belege zuordnen", "Selbst nur, wenn das Gedächtnis sicher ist. Als geprüft bestätigst nur du."),
    BUCHUNGEN("Bankbuchungen zuordnen", "Selbst nur, wenn Beleg, Gegenkonto oder Regel eindeutig passen. Mieten und Kreditraten nie."),
    FRISTEN("Fristen eintragen", "Selbst nur, wenn das Datum wörtlich im Dokument steht.");

    val aus get() = "„$titel“ ist ausgeschaltet. Das änderst du in den KI-Einstellungen unter „Selbstständigkeit“."
}

/** Ein Vorschlag, den der Nutzer bestätigt oder der Assistent selbst ausführen darf. */
sealed interface Vorschlag

/** Lässt alles weg, was die App nur vermutet. */
class NurSicheres(private val daten: AssistentDaten) : AssistentDaten by daten {
    override suspend fun zuordnung(beleg: Receipt) = daten.zuordnung(beleg).sicher()
    override suspend fun buchungswissen(buchung: BankTransaction): Buchungswissen {
        val wissen = daten.buchungswissen(buchung)
        // Vielleicht eine Umbuchung: Dann ist auch eine Kategorie nur geraten.
        if (wissen.gegenbuchung != null && !wissen.gegenbuchungSicher) return Buchungswissen(verbunden = wissen.verbunden)
        return wissen.copy(zuordnung = wissen.zuordnung.sicher(), beleg = wissen.beleg.takeIf { wissen.belegSicher })
    }

    private fun Belegzuordnung.sicher() = Belegzuordnung(propertyId.takeIf { ortSicher }.orEmpty(), unitId.takeIf { ortSicher && wohnungSicher }.orEmpty(), grundOrt.takeIf { ortSicher }.orEmpty(),
        hauptkategorie.takeIf { kategorieSicher }.orEmpty(), unterkategorie.takeIf { kategorieSicher }.orEmpty(), grundKategorie.takeIf { kategorieSicher }.orEmpty(), ortSicher, wohnungSicher, kategorieSicher)
}

/** Sucht heraus, was der Assistent bei Neuem ohne Rückfrage tun darf. Ändert selbst nichts. */
class SelbstVorschlagen(daten: AssistentDaten) : Aktion<SelbstVorschlagen.Eingabe, List<Vorschlag>> {
    data class Eingabe(val belege: List<Receipt> = emptyList(), val buchungen: List<BankTransaction> = emptyList(), val dokumente: List<Dokument> = emptyList())
    private val daten = NurSicheres(daten)
    override val stufe = Gefahrenstufe.LESEN

    override suspend fun ausfuehren(eingabe: Eingabe): List<Vorschlag> {
        val belege = eingabe.belege.filter { BelegVorschlagen.gesperrt(it) == null }.map { BelegVorschlagen(daten).ausfuehren(BelegVorschlagen.Eingabe(it)) }.filter { it.aenderungen.isNotEmpty() }
        val buchungen = eingabe.buchungen.filter { daten.istOffen(it) && BuchungVorschlagen.gesperrt(it, daten.buchungswissen(it).verbunden) == null }
            .map { BuchungVorschlagen(daten).ausfuehren(BuchungVorschlagen.Eingabe(it)) }.filter { it.aenderungen.isNotEmpty() }
        val haeuser = daten.woerterbuch().immobilien.map { it.id }.toSet()
        val fristen = FristenVorschlagen(daten).ausfuehren(eingabe.dokumente.filter { !it.ausBeleg && it.propertyId in haeuser }).vorschlaege.filter { it.hinweis.isEmpty() }
        return belege + buchungen + fristen
    }
}
