package com.example.lokaleki

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class RechenFehler(val art: Art) : Exception(art.name) {
    enum class Art { /** Android hat den Prozess beendet, fast immer wegen zu wenig Arbeitsspeicher. */ BEENDET, ZU_LANGE, MODELL }
}

/** Schickt Aufträge an den [Rechendienst], immer einen nach dem anderen. */
class Rechenclient(context: Context, private val hoechstdauer: Long = 5 * 60_000L, private val leerlauf: Long = 60_000L) {
    private val app = context.applicationContext
    private val haupt = Handler(Looper.getMainLooper())
    private val sperre = Mutex()
    private var verbindung: Verbindung? = null
    private val beenden = Runnable { trennen() }

    suspend fun antworten(modell: File, zwischenspeicher: File, anweisung: String, text: String): String = sperre.withLock {
        withContext(Dispatchers.Main) {
            haupt.removeCallbacks(beenden)
            var fertig = false
            try {
                withTimeout(hoechstdauer) {
                    (verbindung ?: verbinden()).fragen(Bundle().apply {
                        putString(Rechendienst.MODELL, modell.path); putString(Rechendienst.CACHE, zwischenspeicher.path)
                        putString(Rechendienst.ANWEISUNG, anweisung); putString(Rechendienst.TEXT, text)
                    })
                }.also { fertig = true }
            } catch (_: TimeoutCancellationException) {
                throw RechenFehler(RechenFehler.Art.ZU_LANGE)
            } finally {
                // Nach Fehler oder Abbruch neu beginnen; sonst kurz geladen lassen, falls gleich der nächste Beleg kommt.
                if (fertig) haupt.postDelayed(beenden, leerlauf) else trennen()
            }
        }
    }

    /** Beendet den Dienst und gibt seinen Arbeitsspeicher frei. Nur im Hauptthread. */
    fun trennen() {
        haupt.removeCallbacks(beenden)
        verbindung?.let { verbindung = null; it.schliessen(); app.unbindService(it) }
    }

    private fun verbinden() = Verbindung().also {
        verbindung = it
        if (!app.bindService(Intent(app, Rechendienst::class.java), it, Context.BIND_AUTO_CREATE)) throw RechenFehler(RechenFehler.Art.MODELL)
    }

    private inner class Verbindung : ServiceConnection {
        private val dienst = CompletableDeferred<Messenger>()
        private var offen: CompletableDeferred<String>? = null

        override fun onServiceConnected(name: ComponentName, binder: IBinder) { dienst.complete(Messenger(binder)) }
        override fun onServiceDisconnected(name: ComponentName) { schliessen(); if (verbindung === this) trennen() }

        fun schliessen() {
            val beendet = RechenFehler(RechenFehler.Art.BEENDET)
            dienst.completeExceptionally(beendet); offen?.completeExceptionally(beendet)
        }

        suspend fun fragen(daten: Bundle): String {
            val ziel = dienst.await()
            val antwort = CompletableDeferred<String>().also { offen = it }
            val auftrag = Message.obtain(null, Rechendienst.AUFTRAG, Process.myPid(), 0).apply {
                data = daten
                replyTo = Messenger(object : Handler(Looper.getMainLooper()) {
                    override fun handleMessage(ergebnis: Message) {
                        val text = ergebnis.data.getString(Rechendienst.TEXT)
                        if (ergebnis.what == Rechendienst.ANTWORT && text != null) antwort.complete(text)
                        else antwort.completeExceptionally(RechenFehler(RechenFehler.Art.MODELL))
                    }
                })
            }
            try { ziel.send(auftrag) } catch (_: RemoteException) { throw RechenFehler(RechenFehler.Art.BEENDET) }
            return antwort.await()
        }
    }
}
