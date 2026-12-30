package com.example.app.gehirn

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegRegel
import java.time.LocalDate

/** Was die App über einen Aussteller weiß. [eigene]: vom Nutzer festgelegt; Gelerntes überschreibt das nie. */
data class GehirnEintrag(
    val aussteller: String,
    val hauptkategorie: String,
    val unterkategorie: String,
    val kontoNr: String,
    val wohneinheit: String = "",
    /** So oft kam die aktuelle Kategorie hintereinander vor. */
    val count: Int = 1,
    val eigene: Boolean = false,
    /** Der Nutzer hat den Vorschlag abgelehnt. */
    val abgelehnt: Boolean = false,
    /** Letzte Bestätigung als ISO-Datum; bei älteren Einträgen leer. */
    val zuletzt: String = "",
    /** Vom Nutzer gewählte Immobilie. */
    val propertyId: String = ""
) {
    val stand get() = when {
        eigene -> GehirnStand.REGEL
        abgelehnt -> GehirnStand.KEIN_VORSCHLAG
        count >= SICHER_AB -> GehirnStand.SICHER
        else -> GehirnStand.PRUEFEN
    }

    fun alsBelegRegel() = BelegRegel(aussteller, hauptkategorie, unterkategorie, kontoNr,
        eigene = eigene, sicher = stand == GehirnStand.SICHER, gesperrt = stand == GehirnStand.KEIN_VORSCHLAG, propertyId = propertyId)

    companion object {
        /** Einmal kann ein Einzelfall sein, erst die Wiederholung zählt als Wissen. */
        const val SICHER_AB = 2
    }
}

enum class GehirnStand { REGEL, SICHER, PRUEFEN, KEIN_VORSCHLAG }

interface GehirnSpeicher {
    /** Ändert den Eintrag des Ausstellers in einem Zug; null löscht ihn. Wirft [IllegalStateException] mit einer Meldung für den Nutzer. */
    fun aendern(aussteller: String, aenderung: (GehirnEintrag?) -> GehirnEintrag?)
}

/** Lernt aus einem Beleg, den der Nutzer gespeichert hat. Unbestätigte KI-Antworten gehören nicht hierher. */
class GehirnLernen(private val speicher: GehirnSpeicher, private val heute: () -> LocalDate = LocalDate::now) : Aktion<GehirnLernen.Eingabe, Unit> {
    override val stufe = Gefahrenstufe.AENDERN

    /** [zaehlen] ist falsch, wenn am Beleg nur eine Nebenangabe geändert wurde. */
    data class Eingabe(val aussteller: String, val hauptkategorie: String, val unterkategorie: String, val kontoNr: String,
        val wohneinheit: String = "", val zaehlen: Boolean = true)

    override suspend fun ausfuehren(eingabe: Eingabe) {
        val neu = lernbar(eingabe) ?: return
        speicher.aendern(neu.aussteller) { gelernt(it, neu, heute()) }
    }

    companion object {
        /** Null, wenn es nichts zu lernen gibt. Ohne Kategorie bliebe eine vorhandene Regel sonst leer zurück. */
        internal fun lernbar(eingabe: Eingabe): Eingabe? = eingabe.copy(aussteller = eingabe.aussteller.trim())
            .takeIf { it.aussteller.isNotEmpty() && it.hauptkategorie.isNotBlank() && !it.aussteller.contains("unbekannt", ignoreCase = true) }

        internal fun gelernt(bisher: GehirnEintrag?, neu: Eingabe, heute: LocalDate): GehirnEintrag? {
            val gleich = bisher != null && bisher.hauptkategorie == neu.hauptkategorie && bisher.unterkategorie == neu.unterkategorie
            return when {
                bisher?.eigene == true || gleich && bisher!!.abgelehnt -> bisher
                !neu.zaehlen -> if (gleich) bisher!!.copy(kontoNr = neu.kontoNr, wohneinheit = neu.wohneinheit) else bisher
                // Eine andere Kategorie beginnt von vorn und wird damit erst wieder zum Prüfen vorgeschlagen.
                else -> GehirnEintrag(neu.aussteller, neu.hauptkategorie, neu.unterkategorie, neu.kontoNr, neu.wohneinheit,
                    if (gleich) bisher!!.count + 1 else 1, zuletzt = heute.toString(), propertyId = bisher?.propertyId.orEmpty())
            }
        }
    }
}

/** „Stimmt“ oder „Nein“ zu einem Eintrag, den die App erst einmal gesehen hat. */
class GehirnEntscheiden(private val speicher: GehirnSpeicher, private val heute: () -> LocalDate = LocalDate::now) : Aktion<GehirnEntscheiden.Eingabe, Unit> {
    override val stufe = Gefahrenstufe.AENDERN
    data class Eingabe(val aussteller: String, val stimmt: Boolean)

    override suspend fun ausfuehren(eingabe: Eingabe) = speicher.aendern(eingabe.aussteller) { eintrag ->
        if (eintrag == null || eintrag.eigene) eintrag
        else if (eingabe.stimmt) eintrag.copy(abgelehnt = false, count = maxOf(eintrag.count, GehirnEintrag.SICHER_AB), zuletzt = heute().toString())
        else eintrag.copy(abgelehnt = true)
    }
}

/** Speichert, was der Nutzer selbst eingestellt hat, als sicheres Wissen oder als feste Regel. Ergebnis: Fehlermeldung oder null. */
class GehirnSpeichern(private val speicher: GehirnSpeicher, private val heute: () -> LocalDate = LocalDate::now) : Aktion<GehirnSpeichern.Eingabe, String?> {
    override val stufe = Gefahrenstufe.AENDERN

    /** [neu]: Der Eintrag wurde von Hand angelegt und darf keine vorhandene Regel ersetzen. */
    data class Eingabe(val eintrag: GehirnEintrag, val neu: Boolean = false)

    override suspend fun ausfuehren(eingabe: Eingabe): String? {
        val wunsch = eingabe.eintrag.copy(aussteller = eingabe.eintrag.aussteller.trim())
        if (wunsch.aussteller.isEmpty()) return "Bitte einen Händler eingeben."
        if (wunsch.hauptkategorie.isBlank()) return "Bitte eine Kategorie wählen."
        var fehler: String? = null
        try {
            speicher.aendern(wunsch.aussteller) { bisher ->
                if (eingabe.neu && bisher?.eigene == true) {
                    fehler = "Für „${bisher.aussteller}“ gibt es schon eine feste Regel."
                    bisher
                } else wunsch.copy(abgelehnt = false, zuletzt = heute().toString(), wohneinheit = bisher?.wohneinheit ?: wunsch.wohneinheit,
                    count = maxOf(bisher?.count ?: 1, if (wunsch.eigene) 1 else GehirnEintrag.SICHER_AB))
            }
        } catch (e: IllegalStateException) { fehler = e.message }
        return fehler
    }
}

/** Löscht die Einträge der genannten Aussteller. Belege bleiben unverändert. */
class GehirnVergessen(private val speicher: GehirnSpeicher) : Aktion<Set<String>, Unit> {
    override val stufe = Gefahrenstufe.KRITISCH
    override suspend fun ausfuehren(eingabe: Set<String>) = eingabe.forEach { name -> speicher.aendern(name) { null } }
}
