package com.example.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector
import java.util.Locale

/** Eine Hilfefrage mit stabiler [id] für Zustand und Tests. */
internal data class HelpQuestion(val id: String, val question: String, val answer: String)

internal data class HelpSection(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val tone: Ui2Tone,
    val questions: List<HelpQuestion>
)

/** Häufigste Fragen, stehen auf der Hilfeseite ganz oben. */
internal val topHelpQuestions = listOf(
    HelpQuestion("top_restore", "Sicherung wiederherstellen?", "Öffne Mehr → Daten & Sicherung und tippe auf „Sicherung wiederherstellen“. Wähle die Sicherung aus und prüfe die Vorschau, bevor du bestätigst. Für geschützte Sicherungen brauchst du das Passwort, das du beim Einrichten festgelegt hast."),
    HelpQuestion("top_missing_receipt", "Warum fehlt ein Beleg?", "Prüfe zuerst unter Belege, ob noch ein Suchtext oder ein Filter aktiv ist. Gelöschte Belege findest du unter Mehr → Einstellungen → Dokumente & Datenpflege → Papierkorb und kannst sie dort wiederherstellen."),
    HelpQuestion("top_rent_payments", "Wie prüfe ich Mietzahlungen?", "Öffne Mehr → Finanzen → Mieteingänge. Dort vergleichst du Soll und Ist. Gibt es noch nicht zugeordnete Zahlungen, erscheint „Zahlungen prüfen“.")
)

internal val helpSections = listOf(
    HelpSection("start", "Erste Schritte", Icons.Default.RocketLaunch, Ui2Tone.Info, listOf(
        HelpQuestion("start_first_steps", "Wie starte ich mit ImmoPilot?", "Lege zuerst deine Immobilie und die zugehörigen Wohneinheiten an. Danach kannst du Belege erfassen, Dokumente zuordnen, Mieteingänge prüfen und weitere Bereiche nutzen."),
        HelpQuestion("start_drive_optional", "Muss ich Google Drive verwenden?", "Nein. ImmoPilot ist lokal-first und bleibt ohne Cloud-Verbindung nutzbar. Google Drive ist eine optionale Sicherungsfunktion.")
    )),
    HelpSection("properties", "Immobilien & Einheiten", Icons.Default.Apartment, Ui2Tone.Info, listOf(
        HelpQuestion("properties_units", "Wo verwalte ich Wohnungen und Mietverhältnisse?", "Öffne unten den Bereich Immobilien. Dort findest du deine Objekte, Wohneinheiten, Mietverhältnisse, Dokumente und weitere objektbezogene Funktionen."),
        HelpQuestion("properties_rent_data", "Wie ändere ich Mietdaten?", "Öffne die betreffende Immobilie und Wohneinheit. Änderungen an Miete und Mietverhältnis erfolgen dort, damit die Zuordnung zur Einheit erhalten bleibt.")
    )),
    HelpSection("receipts", "Belege & Dokumente", Icons.Default.ReceiptLong, Ui2Tone.Warning, listOf(
        HelpQuestion("receipts_assign", "Wie ordne ich einen Beleg einer Immobilie zu?", "Öffne den Beleg und wähle dort die passende Immobilien- bzw. Einheitenzuordnung. Änderungen solltest du anschließend speichern."),
        HelpQuestion("receipts_einvoice", "Wie erfasse ich eine E-Rechnung?", "Tippe auf Scannen → Datei importieren und wähle das PDF (ZUGFeRD) oder die XML-Datei (XRechnung), danach auf „Beleg lesen“. Die Angaben kommen direkt aus der Datei, ohne KI. Eine XML-Datei legt ImmoPilot als lesbares PDF ab; das Original steckt unverändert als Anhang darin."),
        HelpQuestion("receipts_documents", "Wo finde ich meine Dokumente?", "Die Dokumentenakte ist unter Mehr → Verwaltung erreichbar. Objektbezogene Dokumente findest du zusätzlich im jeweiligen Immobilienbereich.")
    )),
    HelpSection("bank", "Bank & Buchungen", Icons.Default.AccountBalance, Ui2Tone.Info, listOf(
        HelpQuestion("bank_statements", "Wo finde ich Kontoauszüge und Bankbuchungen?", "Öffne Mehr → Finanzen → Bank & Kontoauszüge. Dort kannst du importierte Buchungen prüfen und mit Belegen verknüpfen."),
        HelpQuestion("bank_unassigned", "Warum ist eine Buchung noch nicht zugeordnet?", "Eine Buchung bleibt offen, solange noch keine eindeutige Beleg-, Kategorie- oder Immobilienzuordnung bestätigt wurde. Öffne die Buchungsdetails und prüfe die Zuordnung.")
    )),
    HelpSection("rent", "Mieteingänge", Icons.Default.HomeWork, Ui2Tone.Success, listOf(
        HelpQuestion("rent_target_actual", "Was bedeutet Soll und Ist?", "Soll zeigt die erwarteten Mietzahlungen aus den hinterlegten Mietdaten. Ist zeigt die tatsächlich erfassten bzw. zugeordneten Mieteingänge."),
        HelpQuestion("rent_open_amount", "Warum wird ein offener Betrag angezeigt?", "Ein offener Betrag entsteht, wenn das berechnete Soll höher ist als die zugeordneten Ist-Einnahmen im betrachteten Zeitraum.")
    )),
    HelpSection("finance", "Einnahmen & Ausgaben", Icons.Default.Payments, Ui2Tone.Danger, listOf(
        HelpQuestion("finance_overview", "Was zeigt die Finanzübersicht?", "Die Übersicht fasst Einnahmen, Ausgaben, Ergebnis, Verlauf und Buchungen zusammen. Filter helfen dir, nach Jahr, Immobilie, Kategorie und Zeitraum einzugrenzen.")
    )),
    HelpSection("tax", "DATEV & Steuern", Icons.Default.Assessment, Ui2Tone.Warning, listOf(
        HelpQuestion("tax_datev", "Wo finde ich den DATEV-Export?", "Öffne Mehr → Steuern → DATEV Export."),
        HelpQuestion("tax_ai_export", "Werden KI-Ergebnisse automatisch exportiert?", "Nein. KI-Vorschläge müssen geprüft werden; ungeprüfte KI-Daten sollen nicht automatisch in DATEV übernommen werden.")
    )),
    HelpSection("backup", "Backup & Wiederherstellung", Icons.Default.Cloud, Ui2Tone.Success, listOf(
        HelpQuestion("backup_location", "Wo finde ich die Datensicherung?", "Öffne Mehr → Daten & Sicherung."),
        HelpQuestion("backup_local_first", "Bleiben meine lokalen Daten ohne Cloud erhalten?", "Ja. Die App ist lokal-first. Eine Cloud-Verbindung ist keine Voraussetzung für die Nutzung."),
        HelpQuestion("app_reset", "Wie setze ich die App zurück?", "Öffne Mehr → Einstellungen → App zurücksetzen. Das löscht alle Daten der App auf diesem Gerät, auch Beispieldaten, Belegbilder und API-Schlüssel. Danach ist die App leer wie nach der Installation. Dateien im Sicherungsordner und in Google Drive bleiben erhalten. Erstelle vorher eine Vollsicherung, wenn du etwas behalten möchtest.")
    )),
    HelpSection("ai", "KI & API-Schlüssel", Icons.Default.AutoAwesome, Ui2Tone.Ai, listOf(
        HelpQuestion("ai_without", "Kann ich ImmoPilot ohne KI nutzen?", "Ja. Belege werden auf dem Gerät gelesen und über gelernte Aussteller, Objektanschriften und Bankbuchungen zugeordnet. KI läuft nur, wenn du sie antippst oder ein Dokument in die Dokumentenakte importierst, und lässt sich unter Mehr → Einstellungen → KI-Einstellungen ganz ausschalten."),
        HelpQuestion("ai_providers", "Wo richte ich OpenAI, Gemini oder Google Routes ein?", "OpenAI und Gemini: Mehr → Einstellungen → KI-Einstellungen. Google Routes für das Fahrtenbuch steht in den Einstellungen unter Allgemein."),
        HelpQuestion("ai_keys", "Werden API-Schlüssel im Backup gespeichert?", "Nein. API-Schlüssel werden lokal geschützt gespeichert und nicht in die App-Sicherung oder Exporte aufgenommen.")
    )),
    HelpSection("logbook", "Fahrtenbuch", Icons.Default.DirectionsCar, Ui2Tone.Info, listOf(
        HelpQuestion("logbook_location", "Wo finde ich das Fahrtenbuch?", "Öffne Mehr → Verwaltung → Fahrtenbuch."),
        HelpQuestion("logbook_routes", "Wofür wird Google Routes verwendet?", "Wenn Google Routes eingerichtet ist, kann die vorhandene Fahrtenbuchfunktion Straßenentfernungen automatisch berechnen.")
    ))
)

/**
 * Sucht in Frage, Antwort und Thema. Alle Wörter müssen vorkommen, Groß- und Kleinschreibung ist egal.
 * Leere Suche liefert `null`: dann zeigt die Seite ihren normalen Aufbau.
 */
internal fun searchHelp(query: String): List<HelpQuestion>? {
    val words = query.lowercase(Locale.GERMAN).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return null
    fun matches(question: HelpQuestion, topic: String): Boolean {
        val text = "$topic ${question.question} ${question.answer}".lowercase(Locale.GERMAN)
        return words.all { it in text }
    }
    return topHelpQuestions.filter { matches(it, "") } +
        helpSections.flatMap { section -> section.questions.filter { matches(it, section.title) } }
}
