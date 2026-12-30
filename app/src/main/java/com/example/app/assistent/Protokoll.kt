package com.example.app.assistent

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.gehirn.GehirnEintrag
import com.example.app.gehirn.GehirnLernen
import com.example.app.gehirn.GehirnSpeicher
import com.example.data.Receipt
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Was das Gedächtnis aus der Änderung gelernt hat, damit „Rückgängig“ auch das zurücknimmt. */
data class Gelernt(val vorher: GehirnEintrag?, val nachher: GehirnEintrag)

/** Eine bestätigte Änderung. [zurueckgenommen] ist leer, solange sie gilt. */
data class Protokolleintrag(val id: String, val zeit: String, val name: String, val belegId: Int, val internalId: String, val alt: Belegstand, val neu: Belegstand, val aenderungen: List<Aenderung>,
    val gelernt: Gelernt? = null, val zurueckgenommen: String = "")

interface ProtokollSpeicher {
    fun eintrag(id: String): Protokolleintrag?
    /** Wirft [IllegalStateException], wenn der Eintrag nicht gesichert werden konnte. */
    fun sichern(eintrag: Protokolleintrag)
    fun entfernen(id: String)
}

interface Belegablage {
    /** Nach einer Wiederherstellung kann die Nummer eine andere sein; [internalId] bleibt. */
    suspend fun beleg(id: Int, internalId: String): Receipt?
    suspend fun speichern(beleg: Receipt)
}

/** Genau eines von beiden ist gesetzt. */
data class Aenderungsergebnis(val protokollId: String = "", val fehler: String = "")

/** Übernimmt einen Vorschlag, den der Nutzer bestätigt hat, schreibt ihn ins Protokoll und lernt daraus. */
class VorschlagUebernehmen(private val belege: Belegablage, private val protokoll: ProtokollSpeicher, private val gehirn: GehirnSpeicher,
    private val jetzt: () -> LocalDateTime = LocalDateTime::now) : Aktion<Belegvorschlag, Aenderungsergebnis> {
    override val stufe = Gefahrenstufe.AENDERN

    override suspend fun ausfuehren(eingabe: Belegvorschlag): Aenderungsergebnis {
        if (eingabe.neu == eingabe.alt) return Aenderungsergebnis(fehler = "Es gibt nichts zu ändern.")
        val beleg = belege.beleg(eingabe.belegId, eingabe.internalId) ?: return Aenderungsergebnis(fehler = "Dieser Beleg ist nicht mehr vorhanden.")
        BelegVorschlagen.gesperrt(beleg)?.let { return Aenderungsergebnis(fehler = it) }
        // Bestätigt wurde, was auf der Karte stand; dazu gehören auch Betrag und Datum.
        if (Belegstand.von(beleg) != eingabe.alt || beleg.bruttobetrag != eingabe.betrag || beleg.datum != eingabe.datum)
            return Aenderungsergebnis(fehler = "Der Beleg wurde inzwischen geändert. Bitte frag noch einmal.")
        val heute = jetzt()
        val wissen = if (eingabe.neu.hauptkategorie == eingabe.alt.hauptkategorie && eingabe.neu.unterkategorie == eingabe.alt.unterkategorie) null
            else GehirnLernen.Eingabe(beleg.aussteller.trim(), eingabe.neu.hauptkategorie, eingabe.neu.unterkategorie, eingabe.neu.kontoNr, eingabe.neu.einheit)
        // Ein unlesbarer Eintrag im Gedächtnis soll den Beleg nicht aufhalten.
        val gelernt = wissen?.let { neu ->
            runCatching {
                var vorher: GehirnEintrag? = null
                gehirn.aendern(neu.aussteller) { vorher = it; it }
                GehirnLernen.lernbar(neu)?.let { GehirnLernen.gelernt(vorher, it, heute.toLocalDate()) }?.takeIf { it != vorher }?.let { Gelernt(vorher, it) }
            }.getOrNull()
        }
        val eintrag = Protokolleintrag(UUID.randomUUID().toString(), heute.truncatedTo(ChronoUnit.SECONDS).toString(), eingabe.name, beleg.id, beleg.internalId, eingabe.alt, eingabe.neu, eingabe.aenderungen, gelernt)
        // Erst das Protokoll: Eine Änderung ohne Eintrag ließe sich nicht zurücknehmen, ein Eintrag ohne Änderung schadet nicht.
        try { protokoll.sichern(eintrag) } catch (e: IllegalStateException) { return Aenderungsergebnis(fehler = "Das Protokoll konnte nicht gespeichert werden. Der Beleg bleibt, wie er war.") }
        try { belege.speichern(eingabe.neu.auf(beleg)) } catch (e: Exception) { protokoll.entfernen(eintrag.id); throw e }
        gelernt?.let { runCatching { gehirn.aendern(it.nachher.aussteller) { bisher -> if (bisher == it.vorher) it.nachher else bisher } } }
        return Aenderungsergebnis(eintrag.id)
    }
}

/** Stellt den Stand vor einer übernommenen Änderung wieder her, solange danach niemand etwas anderes eingetragen hat. */
class AenderungZuruecknehmen(private val belege: Belegablage, private val protokoll: ProtokollSpeicher, private val gehirn: GehirnSpeicher,
    private val jetzt: () -> LocalDateTime = LocalDateTime::now) : Aktion<String, Aenderungsergebnis> {
    override val stufe = Gefahrenstufe.AENDERN

    override suspend fun ausfuehren(eingabe: String): Aenderungsergebnis {
        val eintrag = protokoll.eintrag(eingabe) ?: return Aenderungsergebnis(fehler = "Dieser Eintrag ist nicht mehr vorhanden.")
        if (eintrag.zurueckgenommen.isNotEmpty()) return Aenderungsergebnis(eintrag.id)
        val beleg = belege.beleg(eintrag.belegId, eintrag.internalId) ?: return Aenderungsergebnis(fehler = "Dieser Beleg ist nicht mehr vorhanden.")
        BelegVorschlagen.gesperrt(beleg)?.let { return Aenderungsergebnis(fehler = it) }
        if (Belegstand.von(beleg) != eintrag.neu) return Aenderungsergebnis(fehler = "Der Beleg wurde danach noch einmal geändert. Er bleibt, wie er jetzt ist.")
        belege.speichern(eintrag.alt.auf(beleg))
        eintrag.gelernt?.let { runCatching { gehirn.aendern(it.nachher.aussteller) { bisher -> if (bisher == it.nachher) it.vorher else bisher } } }
        runCatching { protokoll.sichern(eintrag.copy(zurueckgenommen = jetzt().truncatedTo(ChronoUnit.SECONDS).toString())) }
        return Aenderungsergebnis(eintrag.id)
    }
}
