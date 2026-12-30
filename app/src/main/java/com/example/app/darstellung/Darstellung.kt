package com.example.app.darstellung

import android.content.Context
import android.content.SharedPreferences
import com.example.data.PersistentPreferenceInventory
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Größe der Belegvorschauen; [faktor] gilt gegenüber der mittleren Größe. */
enum class Vorschaugroesse(val label: String, val faktor: Float) {
    KLEIN("Klein", .75f), MITTEL("Mittel", 1f), GROSS("Groß", 1.35f)
}

/** Helle oder dunkle Oberfläche; [SYSTEM] folgt der Einstellung des Geräts. */
enum class Farbschema(val label: String, val beschreibung: String) {
    SYSTEM("Wie das Gerät", "Passt sich dem System an"),
    HELL("Hell", "Immer helle Oberfläche"),
    DUNKEL("Dunkel", "Immer dunkle Oberfläche");

    fun istDunkel(systemDunkel: Boolean) = when (this) {
        SYSTEM -> systemDunkel
        HELL -> false
        DUNKEL -> true
    }
}

/** Farbschema, Knopf des Assistenten und was Übersichten und Belegliste an Bildern zeigen. Die Originaldateien sind davon nie betroffen. */
data class Darstellung(
    val immobilienbilder: Boolean = true,
    val belegvorschauen: Boolean = true,
    val groesse: Vorschaugroesse = Vorschaugroesse.MITTEL,
    val farbschema: Farbschema = Farbschema.SYSTEM,
    /** Knopf des Assistenten im Kopfbereich. */
    val assistent: Boolean = true
)

/** Speichert die Darstellung nur auf diesem Gerät, weil sie zur Bildschirmgröße passt und kein Datenbestand ist. */
class DarstellungStore(private val prefs: SharedPreferences) {
    companion object { const val PREFS = "display_prefs" }

    constructor(context: Context) : this(PersistentPreferenceInventory.open(context, PREFS))

    fun laden() = Darstellung(
        prefs.getBoolean("property_images", true),
        prefs.getBoolean("receipt_previews", true),
        prefs.getString("preview_size", null)?.let { name -> Vorschaugroesse.entries.firstOrNull { it.name == name } } ?: Vorschaugroesse.MITTEL,
        prefs.getString("color_scheme", null)?.let { name -> Farbschema.entries.firstOrNull { it.name == name } } ?: Farbschema.SYSTEM,
        prefs.getBoolean("assistant_shown", true)
    )

    /** Meldet das Farbschema und jede Änderung. Braucht keine Datenbank und gilt daher auch während einer Wiederherstellung. */
    fun farbschema(): Flow<Farbschema> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(laden().farbschema) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(laden().farbschema)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun speichern(wert: Darstellung) = prefs.edit()
        .putBoolean("property_images", wert.immobilienbilder)
        .putBoolean("receipt_previews", wert.belegvorschauen)
        .putString("preview_size", wert.groesse.name)
        .putString("color_scheme", wert.farbschema.name)
        .putBoolean("assistant_shown", wert.assistent)
        .apply()
}
