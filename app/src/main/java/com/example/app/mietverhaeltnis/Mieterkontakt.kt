package com.example.app.mietverhaeltnis

import android.content.Context
import com.example.ui.TenantHistoryStore

/** Telefon und E-Mail gehören zum Mietverhältnis und bleiben nach einem Mieterwechsel beim früheren Mieter. */
internal object Mieterkontakt {
    private val telefonMuster = Regex("[+]?[0-9 ()/.-]{3,40}")
    private val emailMuster = Regex("[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]+")

    fun telefonFehler(text: String): String? = if (text.isBlank() || telefonMuster.matches(text.trim())) null
        else "Bitte nur Ziffern, Leerzeichen und + / ( ) - eingeben."

    fun emailFehler(text: String): String? = if (text.isBlank() || emailMuster.matches(text.trim())) null
        else "Bitte eine gültige E-Mail-Adresse eingeben."

    /** Speichert den Kontakt genau eines Mietverhältnisses; liefert eine Meldung, wenn nichts gespeichert wurde. */
    fun speichern(context: Context, propertyId: String, unitId: String, unitName: String, mietverhaeltnisId: Long,
        telefon: String, email: String): String? {
        (telefonFehler(telefon) ?: emailFehler(email))?.let { return it }
        val verlauf = TenantHistoryStore.read(context, propertyId, unitId, unitName)
        if (verlauf.damaged) return verlauf.error ?: "Der Mieterverlauf ist beschädigt. Es wurde nichts geändert."
        if (verlauf.entries.none { it.id == mietverhaeltnisId }) return "Das Mietverhältnis wurde nicht gefunden. Es wurde nichts geändert."
        val neu = verlauf.entries.map {
            if (it.id == mietverhaeltnisId) it.copy(telefon = telefon.trim(), email = email.trim()) else it
        }
        return if (TenantHistoryStore.save(context, propertyId, unitId, unitName, neu)) null
            else "Der Kontakt konnte nicht gespeichert werden."
    }
}
