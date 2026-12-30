package com.example.lokaleki.anschluss

import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.api.LokaleKiStand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Lädt das Sprachmodell im Hintergrund. Es wird nichts gesendet, nur eine öffentliche Datei abgerufen. */
internal class ModellLaden(context: Context, parameter: WorkerParameters) : CoroutineWorker(context, parameter) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val datei = LokaleKiModul.neueDatei(applicationContext)
        val umgebung = currentCoroutineContext()
        fun melden(stand: LokaleKiStand) { if (!LokaleKiModul.abgebrochen) LokaleKiModul.melden(applicationContext, stand) }
        try {
            imVordergrund(0)
            melden(LokaleKiStand.Laedt(datei.geladen, Gemma.GROESSE))
            var prozent = -1
            when (val ergebnis = datei.laden(fortschritt = { geladen ->
                val neu = (geladen * 100 / Gemma.GROESSE).toInt()
                if (neu != prozent) {
                    prozent = neu
                    melden(LokaleKiStand.Laedt(geladen, Gemma.GROESSE))
                    setForegroundAsync(hinweis(neu))
                }
            }, pruefung = { melden(LokaleKiStand.WirdGeprueft) }, weiter = { umgebung.isActive && !isStopped })) {
                Modelldatei.Ergebnis.Fertig -> { melden(LokaleKiStand.Bereit); Result.success() }
                Modelldatei.Ergebnis.Spaeter -> if (runAttemptCount < VERSUCHE) { melden(LokaleKiStand.WartetAufWlan(datei.geladen)); Result.retry() }
                    else { melden(LokaleKiStand.NichtGeladen("Die Verbindung wurde zu oft unterbrochen.", datei.geladen)); Result.failure() }
                Modelldatei.Ergebnis.Abgebrochen -> { melden(LokaleKiStand.WartetAufWlan(datei.geladen)); Result.retry() }
                is Modelldatei.Ergebnis.Fehler -> { melden(LokaleKiStand.NichtGeladen(ergebnis.text, datei.geladen)); Result.failure() }
            }
        } catch (abbruch: CancellationException) {
            melden(LokaleKiStand.WartetAufWlan(datei.geladen)); throw abbruch
        }
    }

    // Im Hintergrund darf Android den Hinweis ablehnen; dann lädt die App ohne ihn weiter.
    private suspend fun imVordergrund(prozent: Int) {
        try { setForeground(hinweis(prozent)) } catch (fehler: IllegalStateException) {
            if (fehler is CancellationException || Build.VERSION.SDK_INT < 31 || fehler !is ForegroundServiceStartNotAllowedException) throw fehler
        }
    }

    override suspend fun getForegroundInfo() = hinweis(0)

    private fun hinweis(prozent: Int): ForegroundInfo {
        if (Build.VERSION.SDK_INT >= 26) (applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(KANAL, "Lokale KI laden", NotificationManager.IMPORTANCE_LOW))
        val oeffnen = PendingIntent.getActivity(applicationContext, 0, Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val meldung = NotificationCompat.Builder(applicationContext, KANAL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Lokale KI wird geladen").setContentText("$prozent %").setProgress(100, prozent, false)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(oeffnen).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(KENNUNG, meldung, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(KENNUNG, meldung)
    }

    private companion object { const val KANAL = "lokale_ki"; const val KENNUNG = 1410; const val VERSUCHE = 30 }
}
