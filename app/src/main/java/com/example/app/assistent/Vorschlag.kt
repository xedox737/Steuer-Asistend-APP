package com.example.app.assistent

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegOffen
import com.example.app.belege.BelegPruefung
import com.example.data.Receipt

/** Der Teil eines Belegs, den der Assistent ändern darf. Aussteller, Betrag, Datum und DATEV-Freigabe gehören nicht dazu. */
data class Belegstand(val propertyId: String, val unitId: String, val einheit: String, val hauptkategorie: String, val unterkategorie: String, val kontoNr: String,
    val pruefstatus: String, val exportStatus: String) {
    fun auf(beleg: Receipt) = beleg.copy(propertyId = propertyId, unitId = unitId, wohneinheit = einheit, hauptkategorie = hauptkategorie, unterkategorie = unterkategorie, kontoNr = kontoNr,
        pruefstatus = pruefstatus, exportStatus = exportStatus)

    companion object {
        fun von(beleg: Receipt) = Belegstand(beleg.propertyId, beleg.unitId, beleg.wohneinheit, beleg.hauptkategorie, beleg.unterkategorie, beleg.kontoNr, beleg.pruefstatus, beleg.exportStatus)
    }
}

enum class Angabe(val titel: String) { IMMOBILIE("Immobilie"), WOHNUNG("Wohnung"), KATEGORIE("Kategorie"), STATUS("Status"), BELEG("Beleg"), ART("Art"), AUFGABE("Aufgabe"), FAELLIG("Fällig am") }
data class Aenderung(val angabe: Angabe, val alt: String, val neu: String)

/** Was der Nutzer selbst genannt oder gewählt hat. Null heißt: Die App schlägt etwas vor, wenn die Angabe fehlt. */
data class Belegziel(val propertyId: String? = null, /** Leer: das ganze Haus. */ val unitId: String? = null, /** Haupt- und Unterkategorie. */ val kategorie: Pair<String, String>? = null, val fertig: Boolean = false)

/** Was die App aus Bekanntem über einen Beleg ableitet, jeweils mit Grund. Leer: weiß sie nicht. */
data class Belegzuordnung(val propertyId: String = "", val unitId: String = "", val grundOrt: String = "", val hauptkategorie: String = "", val unterkategorie: String = "", val grundKategorie: String = "")

/** Ein Vorschlag ändert noch nichts. Übernommen wird er nur mit [VorschlagUebernehmen]. */
data class Belegvorschlag(val belegId: Int, val internalId: String, val name: String, val datum: String, val betrag: Double, val alt: Belegstand, val neu: Belegstand,
    val aenderungen: List<Aenderung>, val gruende: List<String>, /** Was danach noch fehlt. */ val fehlt: List<String>, val ziel: Belegziel)

/** Schlägt vor, was an einem Beleg fehlt oder was der Nutzer verlangt hat. Schon Eingetragenes ändert sie nur auf ausdrücklichen Wunsch. */
class BelegVorschlagen(private val daten: AssistentDaten) : Aktion<BelegVorschlagen.Eingabe, Belegvorschlag> {
    data class Eingabe(val beleg: Receipt, val ziel: Belegziel = Belegziel())
    override val stufe = Gefahrenstufe.LESEN

    override suspend fun ausfuehren(eingabe: Eingabe): Belegvorschlag {
        val (beleg, ziel) = eingabe
        val buch = daten.woerterbuch(); val alt = Belegstand.von(beleg); val bekannt = daten.zuordnung(beleg)
        val ohneOrt = daten.ohneImmobilie(beleg)
        val gruende = mutableListOf<String>()

        val einheitVomNutzer = ziel.unitId?.let { id -> buch.einheiten.firstOrNull { it.unitId == id && (ziel.propertyId == null || it.propertyId == ziel.propertyId) } }
        val haus = ziel.propertyId ?: einheitVomNutzer?.propertyId ?: if (ohneOrt && bekannt.propertyId.isNotEmpty()) bekannt.propertyId.also { gruende += bekannt.grundOrt } else alt.propertyId
        val wohnung = when {
            ziel.unitId != null -> einheitVomNutzer
            haus != alt.propertyId -> buch.einheiten.firstOrNull { it.propertyId == haus && it.unitId == bekannt.unitId }
            else -> null
        }
        // Eine Wohnung aus dem alten Haus darf nicht stehen bleiben.
        val ortNeu = if (ziel.unitId != null || haus != alt.propertyId) alt.copy(propertyId = haus, unitId = wohnung?.unitId.orEmpty(), einheit = wohnung?.name.orEmpty()) else alt

        val kategorie = ziel.kategorie ?: if (BelegOffen.kategorieFehlt(beleg) && bekannt.hauptkategorie.isNotEmpty()) (bekannt.hauptkategorie to bekannt.unterkategorie).also { gruende += bekannt.grundKategorie } else null
        val zugeordnet = if (kategorie == null || kategorie == alt.hauptkategorie to alt.unterkategorie) ortNeu
            else ortNeu.copy(hauptkategorie = kategorie.first, unterkategorie = kategorie.second, kontoNr = daten.konto(kategorie.first, kategorie.second))

        val danach = zugeordnet.auf(beleg)
        val hinweise = BelegPruefung.hinweise(danach, !daten.ohneImmobilie(danach), daten.heute)
        val neu = if (ziel.fertig && BelegPruefung.istZuPruefen(beleg) && hinweise.none { it.verhindertBestaetigung }) Belegstand.von(BelegPruefung.bestaetigt(danach)) else zugeordnet

        fun hausname(id: String) = buch.immobilien.firstOrNull { it.id == id }?.name.orEmpty()
        val aenderungen = buildList {
            if (neu.propertyId != alt.propertyId) add(Aenderung(Angabe.IMMOBILIE, hausname(alt.propertyId), hausname(neu.propertyId)))
            if (neu.unitId != alt.unitId || neu.unitId.isEmpty() && neu.einheit != alt.einheit) add(Aenderung(Angabe.WOHNUNG, alt.einheit, neu.einheit.ifEmpty { "Ganzes Haus" }))
            if (neu.hauptkategorie != alt.hauptkategorie || neu.unterkategorie != alt.unterkategorie) add(Aenderung(Angabe.KATEGORIE, alt.unterkategorie.ifBlank { alt.hauptkategorie }, neu.unterkategorie.ifBlank { neu.hauptkategorie }))
            if (BelegPruefung.istZuPruefen(alt.auf(beleg)) != BelegPruefung.istZuPruefen(neu.auf(beleg))) add(Aenderung(Angabe.STATUS, "Zu prüfen", "Geprüft"))
        }
        return Belegvorschlag(beleg.id, beleg.internalId, beleg.aussteller.ifBlank { "Ohne Aussteller" }, beleg.datum, beleg.bruttobetrag, alt, neu, aenderungen, gruende.filter(String::isNotBlank).distinct(),
            hinweise.map { it.text }, ziel)
    }

    companion object {
        /** Freigaben und fertige Exporte gibt nur der Nutzer selbst wieder auf. */
        fun gesperrt(beleg: Receipt): String? = when {
            beleg.freigabestatus == "FREIGEGEBEN" -> "Der Beleg ist für DATEV freigegeben. Das änderst nur du selbst am Beleg."
            beleg.exportStatus == "EXPORTIERT" -> "Der Beleg wurde schon exportiert. Das änderst nur du selbst am Beleg."
            else -> null
        }
    }
}
