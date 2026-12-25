package com.example.app.darstellung

import android.content.Context
import android.content.SharedPreferences
import com.example.data.PersistentPreferenceInventory

/** Größe der Belegvorschauen; [faktor] gilt gegenüber der mittleren Größe. */
enum class Vorschaugroesse(val label: String, val faktor: Float) {
    KLEIN("Klein", .75f), MITTEL("Mittel", 1f), GROSS("Groß", 1.35f)
}

/** Was Übersichten und Belegliste an Bildern zeigen. Die Originaldateien sind davon nie betroffen. */
data class Darstellung(
    val immobilienbilder: Boolean = true,
    val belegvorschauen: Boolean = true,
    val groesse: Vorschaugroesse = Vorschaugroesse.MITTEL
)

/** Speichert die Darstellung nur auf diesem Gerät, weil sie zur Bildschirmgröße passt und kein Datenbestand ist. */
class DarstellungStore(private val prefs: SharedPreferences) {
    companion object { const val PREFS = "display_prefs" }

    constructor(context: Context) : this(PersistentPreferenceInventory.open(context, PREFS))

    fun laden() = Darstellung(
        prefs.getBoolean("property_images", true),
        prefs.getBoolean("receipt_previews", true),
        prefs.getString("preview_size", null)?.let { name -> Vorschaugroesse.entries.firstOrNull { it.name == name } } ?: Vorschaugroesse.MITTEL
    )

    fun speichern(wert: Darstellung) = prefs.edit()
        .putBoolean("property_images", wert.immobilienbilder)
        .putBoolean("receipt_previews", wert.belegvorschauen)
        .putString("preview_size", wert.groesse.name)
        .apply()
}
