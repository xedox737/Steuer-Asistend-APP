package com.example.app.gehirn

import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegText
import java.time.LocalDate

/** Was der Nutzer sich selbst notiert hat. Die App deutet den Text nicht und gibt ihn nicht an eine KI weiter. */
data class Notiz(val id: String, val text: String, val haendler: String = "", val propertyId: String = "", /** ISO-Datum. */ val geaendert: String = "") {
    val titel get() = text.lineSequence().first { it.isNotBlank() }.trim()

    /** Nur Notizen mit Händler gehören an einen Beleg, sonst stünden sie an jedem. */
    fun gehoertZu(aussteller: String, objekt: String): Boolean {
        val name = BelegText.nameOhneRechtsform(haendler)
        return name.isNotEmpty() && name == BelegText.nameOhneRechtsform(aussteller) && (propertyId.isEmpty() || propertyId == objekt)
    }
}

/** Wirft [IllegalStateException] mit einer Meldung für den Nutzer, wenn nichts gespeichert wurde. */
interface NotizSpeicher {
    fun notizSichern(notiz: Notiz)
    fun notizEntfernen(id: String)
}

/** Legt eine Notiz an oder ersetzt die mit derselben ID. Ergebnis: Fehlermeldung oder null. */
class NotizSpeichern(private val speicher: NotizSpeicher, private val heute: () -> LocalDate = LocalDate::now) : Aktion<Notiz, String?> {
    override val stufe = Gefahrenstufe.AENDERN
    override suspend fun ausfuehren(eingabe: Notiz): String? {
        if (eingabe.text.isBlank()) return "Bitte einen Text eingeben."
        return try {
            speicher.notizSichern(eingabe.copy(text = eingabe.text.trim(), haendler = eingabe.haendler.trim(), geaendert = heute().toString())); null
        } catch (e: IllegalStateException) { e.message }
    }
}

class NotizLoeschen(private val speicher: NotizSpeicher) : Aktion<String, String?> {
    override val stufe = Gefahrenstufe.KRITISCH
    override suspend fun ausfuehren(eingabe: String): String? =
        try { speicher.notizEntfernen(eingabe); null } catch (e: IllegalStateException) { e.message }
}
