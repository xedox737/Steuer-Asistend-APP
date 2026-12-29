package com.example.verbesserungen

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Baut den Text, den der Nutzer teilt, und den Auftrag an die KI. Beides enthält nur Gezähltes; dazu kommen im Bericht die eigenen Notizen. */
internal object Bericht {
    private val wichtig = listOf("egal", "gut", "wichtig")
    fun tag(zeit: Long): String = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date(zeit))

    fun text(version: String, geraet: String, ereignisse: List<Ereignis>, vorschlaege: List<Vorschlag>, stand: Stand): String = buildString {
        appendLine("ImmoPilot Test – Verbesserungen")
        appendLine("Version $version · $geraet")
        val sitzungen = Auswertung.sitzungen(ereignisse)
        if (ereignisse.isNotEmpty()) appendLine("Beobachtet: ${tag(ereignisse.first().zeit)} bis ${tag(ereignisse.last().zeit)}, ${sitzungen.size} ${if (sitzungen.size == 1) "Sitzung" else "Sitzungen"}")
        vorschlaege.filter { stand.urteile[it.id]?.imBericht == true }.sortedByDescending { stand.urteile.getValue(it.id).wichtig }.forEachIndexed { i, v ->
            val urteil = stand.urteile.getValue(v.id)
            appendLine(); appendLine("${i + 1}. ${v.titel} (${wichtig[urteil.wichtig.coerceIn(0, 2)]})")
            if (v.seite.isNotEmpty()) appendLine("Seite: ${Seiten.name(v.seite)} · seit ${tag(v.seit)}")
            appendLine("Vorschlag: ${v.text}")
            if (urteil.ki.isNotBlank()) appendLine("Von der KI ausgearbeitet: ${urteil.ki}")
            v.beobachtungen.forEach { appendLine("- ${it.was}: ${it.dazu}") }
        }
        if (stand.ideen.isNotEmpty()) {
            appendLine(); appendLine("Eigene Ideen")
            stand.ideen.forEach { appendLine("- ${it.text} (${if (it.seite.isEmpty()) "" else "Seite ${Seiten.name(it.seite)}, "}${tag(it.zeit)})") }
        }
        val seiten = sitzungen.flatten().groupBy { it.seite }.entries.sortedByDescending { it.value.size }.take(8)
        if (seiten.isNotEmpty()) {
            appendLine(); appendLine("Meistbesuchte Seiten")
            seiten.forEach { (seite, besuche) -> appendLine("- ${Seiten.name(seite)}: ${besuche.size}-mal, zusammen ${Auswertung.dauer(besuche.sumOf { it.aktivMs })}") }
        }
    }.trimEnd()

    fun auftrag(v: Vorschlag): String = buildString {
        appendLine("Du hilfst, eine deutsche Android-App für private Vermieter zu verbessern. Sie verwaltet Belege, Bankbuchungen, Mieten und Steuerwerte.")
        appendLine("Beim Testen wurde nur gezählt, wie sie benutzt wird:")
        appendLine("Auffälligkeit: ${v.titel}")
        if (v.seite.isNotEmpty()) appendLine("Seite: ${Seiten.name(v.seite)}")
        v.beobachtungen.forEach { appendLine("- ${it.was}: ${it.dazu}") }
        append("Schlage in höchstens drei kurzen Sätzen auf Deutsch eine konkrete Verbesserung vor. Stütze dich nur auf diese Beobachtungen, erfinde keine Zahlen und Ursachen. Antworte nur mit dem Vorschlag.")
    }
}
