package com.example.lokaleki.anschluss

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import com.example.lokaleki.RechenFehler
import com.example.lokaleki.Rechenclient
import com.example.lokaleki.Rechendienst
import com.example.lokaleki.Rechner
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Auftrag und Antwort zwischen App und Rechendienst, mit einem einfachen Ersatz für das Sprachmodell. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RechendienstTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val geladen = mutableListOf<String>(); private var geschlossen = 0
    @Volatile private var antwort: (String, String) -> String = { anweisung, text -> "$anweisung|$text" }
    private lateinit var dienst: ServiceController<Rechendienst>

    @Before fun starten() {
        Rechendienst.fuerTests { modell, _ -> geladen += modell; object : Rechner {
            override fun antworten(anweisung: String, text: String) = antwort(anweisung, text)
            override fun close() { geschlossen++ }
        } }
        dienst = Robolectric.buildService(Rechendienst::class.java).create()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, Rechendienst::class.java), dienst.get().onBind(Intent()))
    }
    @After fun beenden() { dienst.destroy() }

    private fun Rechenclient.frage(text: String): Deferred<String> =
        CoroutineScope(Dispatchers.Main).async { antworten(File("/modell"), File("/cache"), "Anweisung", text) }
    private fun <T> Deferred<T>.warten(): Result<T> {
        val ende = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!isCompleted && System.nanoTime() < ende) { ShadowLooper.runUiThreadTasks(); Thread.sleep(5) }
        assertTrue("Keine Antwort", isCompleted)
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) return getCompletionExceptionOrNull()?.let { Result.failure(it) } ?: Result.success(getCompleted())
    }
    private fun Result<*>.art() = (exceptionOrNull() as RechenFehler).art

    @Test fun modelIsLoadedOnceAndAnswersInOrder() {
        val client = Rechenclient(app)
        val fragen = listOf("eins", "zwei").map { client.frage(it) }
        assertEquals(listOf("Anweisung|eins", "Anweisung|zwei"), fragen.map { it.warten().getOrThrow() })
        assertEquals(listOf("/modell"), geladen)
        assertTrue("Bleibt kurz geladen", shadowOf(app).unboundServiceConnections.isEmpty())
        ShadowLooper.idleMainLooper(61, TimeUnit.SECONDS)
        assertEquals("Danach wird der Speicher frei", 1, shadowOf(app).unboundServiceConnections.size)
    }

    @Test fun failureInTheModelIsReportedAndTheNextRequestStartsFresh() {
        val client = Rechenclient(app)
        antwort = { _, _ -> throw OutOfMemoryError() }
        assertEquals(RechenFehler.Art.MODELL, client.frage("a").warten().art())
        assertEquals(1, shadowOf(app).unboundServiceConnections.size)
        antwort = { _, text -> text }
        assertEquals("b", client.frage("b").warten().getOrThrow())
    }

    @Test fun killedProcessEndsTheRequestInsteadOfHanging() {
        val client = Rechenclient(app); val halt = java.util.concurrent.CountDownLatch(1)
        antwort = { _, _ -> halt.await(20, TimeUnit.SECONDS); "zu spät" }
        val frage = client.frage("a")
        ShadowLooper.runUiThreadTasks()
        shadowOf(app).boundServiceConnections.single().onServiceDisconnected(ComponentName(app, Rechendienst::class.java))
        assertEquals(RechenFehler.Art.BEENDET, frage.warten().art()); halt.countDown()
    }

    @Test fun missingServiceIsReported() {
        shadowOf(app).declareComponentUnbindable(ComponentName(app, Rechendienst::class.java))
        assertEquals(RechenFehler.Art.MODELL, Rechenclient(app).frage("a").warten().art())
    }

    @Test fun serviceRunsInItsOwnProcessAndIsNotReachableFromOutside() {
        val info = app.packageManager.getServiceInfo(ComponentName(app, Rechendienst::class.java), 0)
        assertFalse(info.exported); assertTrue(info.processName, info.processName.endsWith(":lokaleki"))
    }
}
