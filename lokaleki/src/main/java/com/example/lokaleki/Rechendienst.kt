package com.example.lokaleki

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig

/** Ein geladenes Sprachmodell. Jeder Auftrag steht für sich; es bleibt nichts vom vorigen übrig. */
interface Rechner : AutoCloseable { fun antworten(anweisung: String, text: String): String }

private class LiteRtRechner(modell: String, zwischenspeicher: String) : Rechner {
    private val engine = Engine(EngineConfig(modell, Backend.CPU(), maxNumTokens = KONTEXT, cacheDir = zwischenspeicher)).apply { initialize() }

    // Immer die wahrscheinlichste Antwort: Derselbe Beleg soll dasselbe Ergebnis liefern.
    override fun antworten(anweisung: String, text: String) = engine.createConversation(
        ConversationConfig(systemInstruction = Contents.of(anweisung), samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1))
    ).use { it.sendMessage(text).toString() }

    override fun close() = engine.close()

    // Anweisung, Text und Antwort zusammen. Der doppelte Wert braucht mehr als doppelt so viel Arbeitsspeicher.
    private companion object { const val KONTEXT = 4096 }
}

/** Rechnet mit dem Sprachmodell. Er bekommt nur Text und hat keinen Zugriff auf den Bestand der App. */
class Rechendienst : Service() {
    private val faden = HandlerThread("lokale-ki").apply { start() }
    private var rechner: Rechner? = null
    private var aufrufer = 0

    private val postfach by lazy { Messenger(object : Handler(faden.looper) {
        override fun handleMessage(auftrag: Message) {
            aufrufer = auftrag.arg1
            val antwort = Message.obtain(null, FEHLER)
            // Fehlende Bibliothek oder zu wenig Speicher kommen als Error, nicht als Exception.
            try {
                val daten = auftrag.data
                val bereit = rechner ?: neuerRechner(daten.getString(MODELL)!!, daten.getString(CACHE)!!).also { rechner = it }
                antwort.data = Bundle().apply { putString(TEXT, bereit.antworten(daten.getString(ANWEISUNG)!!, daten.getString(TEXT)!!)) }
                antwort.what = ANTWORT
            } catch (_: Throwable) { }
            try { auftrag.replyTo.send(antwort) } catch (_: RemoteException) { }
        }
    }) }

    override fun onBind(intent: Intent): IBinder = postfach.binder

    override fun onDestroy() {
        faden.quit()
        // Ein laufender Auftrag lässt sich nicht abbrechen; mit dem Prozess ist auch der Arbeitsspeicher sofort frei.
        if (aufrufer != 0 && aufrufer != Process.myPid()) Process.killProcess(Process.myPid())
        super.onDestroy()
    }

    companion object {
        const val AUFTRAG = 1; const val ANTWORT = 2; const val FEHLER = 3
        const val MODELL = "modell"; const val CACHE = "cache"; const val ANWEISUNG = "anweisung"; const val TEXT = "text"
        /** In Tests ersetzbar, weil das Modell 2,6 GB groß ist. */
        internal var neuerRechner: (modell: String, zwischenspeicher: String) -> Rechner = ::LiteRtRechner
        fun fuerTests(ersatz: (modell: String, zwischenspeicher: String) -> Rechner) { neuerRechner = ersatz }
    }
}
