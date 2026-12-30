package com.example.lokaleki.anschluss

import android.app.Application
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.api.AiProviderSettings
import com.example.api.AiProviderState
import com.example.api.LokaleKiAnschluss
import com.example.api.LokaleKiFehltException
import com.example.api.LokaleKiStand
import com.example.api.ReceiptAnalysisProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Laden im Hintergrund und Anschluss an die App, mit einer kleinen Datei statt des Modells. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LokaleKiModulTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val inhalt = ByteArray(100_000) { it.toByte() }
    private var server: (Long) -> Modelldatei.Antwort = { Modelldatei.Antwort(200, { ByteArrayInputStream(inhalt) }) }
    private var platz = Long.MAX_VALUE
    private val stand get() = LokaleKiModul.stand(app).value

    @Before fun vorbereiten() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        LokaleKiModul.geeignet = { null }
        LokaleKiModul.neueDatei = { Modelldatei(File(it.noBackupFilesDir, "lokale-ki"), File(it.cacheDir, "lokale-ki"), "modell", inhalt.size.toLong(),
            MessageDigest.getInstance("SHA-256").digest(inhalt).joinToString("") { b -> "%02x".format(b) }, { platz }) { ab -> server(ab) } }
        LokaleKiModul.entfernen(app)
    }
    private fun arbeiten() = runBlocking { TestListenableWorkerBuilder<ModellLaden>(app).build().doWork() }
    private fun arbeit() = WorkManager.getInstance(app).getWorkInfosForUniqueWork("lokale-ki-laden").get()

    @Test fun appFindsTheModuleAndDownloadWaitsForWifi() {
        assertSame(LokaleKiModul, LokaleKiAnschluss.modul)
        assertEquals("Ohne Antippen lädt nichts", LokaleKiStand.NichtGeladen(), stand); assertTrue(arbeit().all { it.state.isFinished })
        LokaleKiModul.laden(app)
        assertEquals(LokaleKiStand.WartetAufWlan(), stand)
        arbeit().single { !it.state.isFinished }.let { assertEquals(WorkInfo.State.ENQUEUED, it.state); assertEquals(NetworkType.UNMETERED, it.constraints.requiredNetworkType) }
        LokaleKiModul.entfernen(app)
        assertEquals(LokaleKiStand.NichtGeladen(), stand); assertTrue(arbeit().all { it.state.isFinished })
    }

    @Test fun finishedDownloadMakesTheProviderReadyAndRemovingUndoesIt() {
        LokaleKiModul.laden(app)
        assertEquals(ListenableWorker.Result.success(), arbeiten()); assertEquals(LokaleKiStand.Bereit, stand)
        assertTrue(AiProviderSettings.saveSelection(app, ReceiptAnalysisProvider.LOKAL, "").ready)
        LokaleKiModul.entfernen(app)
        AiProviderSettings.loadState(app).let { assertEquals("Die Auswahl springt nicht auf eine Cloud-KI", ReceiptAnalysisProvider.LOKAL, it.provider); assertFalse(it.ready) }
        runBlocking { try { LokaleKiModul.anbieter(app).readReceipt("Text", emptyList(), null); fail() } catch (_: LokaleKiFehltException) { } }
    }

    @Test fun lostConnectionIsRetriedAndRealErrorsAreShown() {
        LokaleKiModul.laden(app)
        server = { throw IOException() }
        assertEquals(ListenableWorker.Result.retry(), arbeiten()); assertTrue(stand is LokaleKiStand.WartetAufWlan)
        server = { Modelldatei.Antwort(404, { throw IOException() }) }
        assertEquals(ListenableWorker.Result.failure(), arbeiten()); assertNotNull((stand as LokaleKiStand.NichtGeladen).fehler)
    }

    @Test fun lateMessageOfACancelledDownloadIsIgnored() {
        LokaleKiModul.laden(app); LokaleKiModul.entfernen(app)
        server = { throw IOException() }; arbeiten()
        assertEquals(LokaleKiStand.NichtGeladen(), stand)
    }

    @Test fun missingSpaceIsSaidBeforeLoading() {
        platz = 1_000_000L; LokaleKiModul.laden(app)
        assertEquals("Zu wenig Speicherplatz: Es fehlen noch 1,5 GB.", (stand as LokaleKiStand.NichtGeladen).fehler); assertTrue(arbeit().all { it.state.isFinished })
    }

    @Test fun chosenLocalProviderNeverFallsBackToTheCloud() {
        assertEquals(ReceiptAnalysisProvider.LOKAL, com.example.ui.KiAnschluss.lesen(app, AiProviderState(provider = ReceiptAnalysisProvider.LOKAL)).kind)
        LokaleKiAnschluss.modul.let { modul ->
            LokaleKiAnschluss.modul = null
            try {
                val ohne = com.example.ui.KiAnschluss.lesen(app, AiProviderState(provider = ReceiptAnalysisProvider.LOKAL))
                runBlocking { try { ohne.readReceipt("Text", emptyList(), null); fail() } catch (_: LokaleKiFehltException) { } }
                assertFalse(AiProviderSettings.loadState(app).localReady)
            } finally { LokaleKiAnschluss.modul = modul }
        }
    }
}
