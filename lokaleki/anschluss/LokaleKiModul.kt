package com.example.lokaleki.anschluss

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.BackoffPolicy
import com.example.api.AiProvider
import com.example.api.LokaleKiFehltException
import com.example.api.LokaleKiStand
import com.example.api.LokaleKiVertrag
import com.example.data.ReceiptTextReader
import com.example.data.ReceiptTextSource
import com.example.lokaleki.Rechenclient
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Das Modul „Lokale KI“: ein Sprachmodell, das nur auf diesem Gerät rechnet. Entfernen: siehe `lokaleki/README.md`. */
object LokaleKiModul : LokaleKiVertrag {
    private const val ARBEIT = "lokale-ki-laden"
    /** Geräte mit 6 GB melden etwas weniger. */
    private const val MINDESTENS_RAM = 5_400_000_000L

    override val downloadGroesse = Gemma.GROESSE

    private var gemerkt: MutableStateFlow<LokaleKiStand>? = null
    private var client: Rechenclient? = null
    /** Unterscheidet „Nutzer hat abgebrochen“ von „WLAN ist weg“. */
    @Volatile internal var abgebrochen = false

    internal var neueDatei: (Context) -> Modelldatei = { Modelldatei(File(it.noBackupFilesDir, "lokale-ki"), File(it.cacheDir, "lokale-ki")) }
    internal var geeignet: (Context) -> String? = ::hindernis

    @Synchronized override fun stand(context: Context): StateFlow<LokaleKiStand> =
        gemerkt ?: MutableStateFlow(anfang(context.applicationContext)).also { gemerkt = it }
    internal fun melden(context: Context, stand: LokaleKiStand) { stand(context); gemerkt?.value = stand }

    private fun anfang(context: Context): LokaleKiStand {
        val datei = neueDatei(context)
        geeignet(context)?.let { return LokaleKiStand.NichtMoeglich(it) }
        return if (datei.vorhanden) LokaleKiStand.Bereit else LokaleKiStand.NichtGeladen(geladen = datei.geladen)
    }

    private fun hindernis(context: Context): String? {
        val speicher = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        return when {
            Build.SUPPORTED_64_BIT_ABIS.none { it == "arm64-v8a" } -> "Dieses Gerät kann die lokale KI nicht ausführen."
            speicher.totalMem < MINDESTENS_RAM -> "Dieses Gerät hat zu wenig Arbeitsspeicher. Die lokale KI braucht mindestens 6 GB."
            else -> null
        }
    }

    override fun laden(context: Context) {
        if (stand(context).value.let { it is LokaleKiStand.NichtMoeglich || it == LokaleKiStand.Bereit || it is LokaleKiStand.Laedt || it == LokaleKiStand.WirdGeprueft }) return
        val datei = neueDatei(context)
        val fehlt = datei.fehlenderPlatz()
        if (fehlt > 0) return melden(context, LokaleKiStand.NichtGeladen("Zu wenig Speicherplatz: Es fehlen noch ${gigabyte(fehlt)}.", datei.geladen))
        abgebrochen = false
        melden(context, LokaleKiStand.WartetAufWlan(datei.geladen))
        WorkManager.getInstance(context).enqueueUniqueWork(ARBEIT, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ModellLaden>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).build())
    }

    override fun entfernen(context: Context) {
        abgebrochen = true
        WorkManager.getInstance(context).cancelUniqueWork(ARBEIT)
        client?.trennen()
        neueDatei(context).loeschen()
        melden(context, LokaleKiStand.NichtGeladen())
    }

    override fun anbieter(context: Context): AiProvider = LokalerAnbieter(
        rechnen = { anweisung, text -> rechnen(context, anweisung, text) },
        textLesen = { bilder -> ReceiptTextReader().read(listOf(ReceiptTextSource(null, false, bilder))) }
    )

    override suspend fun formulieren(context: Context, auftrag: String): String? =
        fehlerUebersetzen { rechnen(context, "Antworte kurz und auf Deutsch.", auftrag.take(LokalerAnbieter.ABSCHNITT)) }.trim().ifEmpty { null }

    private suspend fun rechnen(context: Context, anweisung: String, text: String): String {
        if (stand(context).value != LokaleKiStand.Bereit) throw LokaleKiFehltException()
        val datei = neueDatei(context)
        datei.zwischenspeicher.mkdirs()
        return (client ?: Rechenclient(context).also { client = it }).antworten(datei.datei, datei.zwischenspeicher, anweisung, text)
    }

    private fun gigabyte(bytes: Long) = String.format(Locale.GERMANY, "%.1f GB", bytes / 1e9)
}
