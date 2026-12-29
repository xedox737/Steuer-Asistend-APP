package com.example.api

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/** Stand der lokalen KI auf diesem Gerät. */
sealed interface LokaleKiStand {
    data class NichtMoeglich(val grund: String) : LokaleKiStand
    /** [geladen] Bytes eines abgebrochenen Downloads liegen schon da. */
    data class NichtGeladen(val fehler: String? = null, val geladen: Long = 0) : LokaleKiStand
    data class WartetAufWlan(val geladen: Long = 0) : LokaleKiStand
    data class Laedt(val geladen: Long, val gesamt: Long) : LokaleKiStand
    data object WirdGeprueft : LokaleKiStand
    data object Bereit : LokaleKiStand
}

/** Was das Modul „Lokale KI“ der App anbietet. */
interface LokaleKiVertrag {
    /** Größe des Downloads in Bytes. */
    val downloadGroesse: Long
    fun stand(context: Context): StateFlow<LokaleKiStand>
    /** Lädt das Sprachmodell über WLAN, auch wenn die App im Hintergrund ist. */
    fun laden(context: Context)
    /** Löscht das Modell oder bricht den Download ab. Belege und Gelerntes sind davon nicht betroffen. */
    fun entfernen(context: Context)
    fun anbieter(context: Context): AiProvider
    suspend fun formulieren(context: Context, auftrag: String): String?
}

class LokaleKiFehltException : AiAnalysisException("Die lokale KI ist auf diesem Gerät nicht geladen. Du kannst sie in den KI-Einstellungen laden oder dort eine andere KI wählen.", "LOCAL_MODEL_MISSING")

/**
 * Die einzige Stelle, an der die App das Modul „Lokale KI“ kennt. Es liegt im Ordner `lokaleki/`; ohne den Ordner ist [modul]
 * `null`, die Einträge dazu verschwinden und alles andere läuft weiter.
 */
object LokaleKiAnschluss {
    // Nur über den Namen, damit die App auch ohne das Modul gebaut werden kann.
    var modul: LokaleKiVertrag? = runCatching {
        Class.forName("com.example.lokaleki.anschluss.LokaleKiModul").getField("INSTANCE").get(null) as LokaleKiVertrag
    }.getOrNull()
        @androidx.annotation.VisibleForTesting set

    fun bereit(context: Context) = modul?.stand(context)?.value == LokaleKiStand.Bereit
}
