package com.example.app.einstellungen

import android.app.ActivityManager
import android.content.Context
import com.example.app.Aktion
import com.example.app.Gefahrenstufe
import com.example.data.OfflineBackupCoordinator
import com.example.data.OfflineBackupValidationException

enum class ZuruecksetzenErgebnis { GESTARTET, NICHT_BESTAETIGT, BESCHAEFTIGT, FEHLGESCHLAGEN }

/**
 * Setzt die App auf den Stand einer Neuinstallation zurück: Datenbank, Originale, Einstellungen und Schlüssel.
 *
 * Das Löschen übernimmt Android selbst. Es beendet die App dabei, damit weder ein halber Stand zurückbleibt noch eine
 * laufende Synchronisierung den leeren Bestand nach Google Drive überträgt. Dateien außerhalb des App-Speichers
 * (Sicherungsordner, Google Drive) bleiben unberührt.
 */
class AppZuruecksetzen internal constructor(
    private val sperre: OfflineBackupCoordinator,
    private val appDatenLoeschen: () -> Boolean
) : Aktion<String, ZuruecksetzenErgebnis> {
    companion object {
        const val BESTAETIGUNG = "LÖSCHEN"
        fun bestaetigt(eingabe: String) = eingabe.trim().equals(BESTAETIGUNG, ignoreCase = true)
    }

    constructor(context: Context) : this(OfflineBackupCoordinator.shared, {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).clearApplicationUserData()
    })

    override val stufe = Gefahrenstufe.KRITISCH

    /** [eingabe] ist das vom Nutzer eingetippte Bestätigungswort. */
    override suspend fun ausfuehren(eingabe: String): ZuruecksetzenErgebnis {
        if (!bestaetigt(eingabe)) return ZuruecksetzenErgebnis.NICHT_BESTAETIGT
        // Laufendes Speichern erst abschließen lassen; währenddessen beginnt kein neues.
        val wartung = try { sperre.beginMaintenance() }
            catch (_: OfflineBackupValidationException) { return ZuruecksetzenErgebnis.BESCHAEFTIGT }
        return wartung.use {
            val angenommen = try { appDatenLoeschen() } catch (_: RuntimeException) { false }
            if (angenommen) ZuruecksetzenErgebnis.GESTARTET else ZuruecksetzenErgebnis.FEHLGESCHLAGEN
        }
    }
}
