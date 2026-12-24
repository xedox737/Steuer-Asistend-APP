package com.example.app.immobilien

import com.example.data.PropertyMetadata

internal const val IMMOBILIE_AKTIV = "Aktiv"
internal const val IMMOBILIE_ARCHIVIERT = "Archiviert"

/**
 * Holt eine archivierte Immobilie in die aktive Übersicht zurück. Gefahrenstufe: AENDERN.
 * Ändert nur den Status des aktuell gespeicherten Datensatzes; IDs, Zuordnungen und alle übrigen Angaben bleiben.
 * Rückgängig: erneut archivieren.
 */
internal class ImmobilieReaktivieren(
    private val laden: suspend (propertyId: String) -> PropertyMetadata?,
    private val speichern: suspend (PropertyMetadata) -> Unit
) {
    enum class Ergebnis { REAKTIVIERT, NICHT_ARCHIVIERT, NICHT_GEFUNDEN }

    suspend operator fun invoke(propertyId: String): Ergebnis {
        val gespeichert = laden(propertyId) ?: return Ergebnis.NICHT_GEFUNDEN
        if (gespeichert.status != IMMOBILIE_ARCHIVIERT) return Ergebnis.NICHT_ARCHIVIERT
        speichern(gespeichert.copy(status = IMMOBILIE_AKTIV))
        return Ergebnis.REAKTIVIERT
    }
}
