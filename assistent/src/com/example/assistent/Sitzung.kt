package com.example.assistent

import com.example.assistent.regeln.Belegablage
import com.example.data.Receipt
import com.example.ui.AssistentSitzung
import com.example.ui.AssistentZugang
import com.example.ui.ReceiptViewModel

/** Verbindet Gespräch und Änderungen mit der App. Lebt so lange wie das ViewModel. */
internal class Sitzung(private val app: AssistentZugang) : AssistentSitzung {
    val aenderungen by lazy {
        AssistentAenderungen(app.scope, object : Belegablage {
            override suspend fun beleg(id: Int, internalId: String) = app.beleg(id, internalId)
            override suspend fun speichern(beleg: Receipt) = app.belegSpeichern(beleg)
        }, ProtokollPrefsSpeicher(app.lernspeicher), app.gehirn, BankVorschlagsablage(app.database, app.bankbuchungen, app.bankbelege, app::bankGeaendert), PropertyTaskAblage(app.context), app::gelerntesNeuLaden)
    }
    val gespraech by lazy {
        AssistentGespraech(app.scope, app.ki, { Offenes(app.offenerBeleg, app.offeneBuchung, app.offenesDokument) }, aenderungen) {
            assistentBestand(app.context, app.database, app.immobilien, app::einheiten, app.notizen, app.gelerntes, app::wiederkehrendes)
        }
    }
    override fun schliessen() = gespraech.oeffnen(false)
    override fun neuLaden() = aenderungen.neuLaden()
}

private val ReceiptViewModel.sitzung get() = assistentSitzung as Sitzung
internal val ReceiptViewModel.assistent get() = sitzung.gespraech
internal val ReceiptViewModel.assistentAenderungen get() = sitzung.aenderungen
