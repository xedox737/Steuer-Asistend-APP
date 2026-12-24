package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.example.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class BackupPage(val label: String, val subtitle: String) {
    HOME("Datensicherung", "Lokal und optional in Google Drive"),
    DRIVE("Google Drive", "Zusätzliche Sicherung in deinem Konto"),
    HISTORY("Sicherung wiederherstellen", "Lokal oder aus Google Drive"),
    SETTINGS("Daten und Einstellungen", "Sicherung verwalten"),
    LOCAL("Sicherung planen", "Lokale Datensicherung"),
    POWER("Akku & Hintergrund", "Damit geplante Sicherungen starten"),
    LEGACY("Ältere ZIP-Sicherungen", "V1-ZIP"),
    INTEGRITY("Datenintegrität", "Lokaler Datenbestand"),
    CLOUD_HISTORY("Sicherung wiederherstellen", "Lokal oder aus Google Drive")
}

internal fun backupTime(value: Long) = DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm")
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))

@Composable internal fun backupSize(value: Long) = android.text.format.Formatter.formatFileSize(LocalContext.current, value)

/**
 * Zwei Spalten, sobald genug Platz ist, sonst alles untereinander. Beide Spalten behalten beim
 * Drehen ihre Stelle im Aufbau, damit offene Dateiauswahlen und Eingaben nicht verloren gehen.
 */
@Composable internal fun BackupColumns(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    Layout({
        listOf(left, right).forEach { Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing), content = it) }
    }, Modifier.fillMaxWidth()) { columns, constraints ->
        val two = usesTwoColumns(constraints.maxWidth.toDp().value, fontScale)
        val gap = (if (two) 16.dp else Ui2.spacing).roundToPx()
        val width = if (two) (constraints.maxWidth - gap) / 2 else constraints.maxWidth
        val (first, second) = columns.map { it.measure(Constraints.fixedWidth(width)) }
        val below = if (first.height == 0) 0 else first.height + gap
        layout(constraints.maxWidth, if (two) maxOf(first.height, second.height)
            else if (second.height == 0) first.height else below + second.height) {
            first.place(0, 0)
            if (two) second.place(width + gap, 0) else second.place(0, below)
        }
    }
}

/** Zeile mit Symbol. [expanded] kennzeichnet Zeilen, die ihren Inhalt darunter aufklappen. */
@Composable internal fun BackupRow(title: String, icon: ImageVector, modifier: Modifier = Modifier,
    detail: String? = null, enabled: Boolean = true, tone: Ui2Tone = Ui2Tone.Info, expanded: Boolean? = null, action: () -> Unit) =
    Ui2ListRow(title, if (expanded == null) modifier else modifier.semantics {
        stateDescription = if (expanded) "Aufgeklappt" else "Zugeklappt"
    }, detail.orEmpty(), icon, tone, enabled, action, expanded?.let { open -> {
        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    } })

/** Ruhiger Hinweistext unter Zeilen und Knöpfen. */
@Composable internal fun BackupNote(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable internal fun BackupError(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

@Composable internal fun BackupBadge(text: String, positive: Boolean = false, warning: Boolean = false) {
    val colors = (if (warning) Ui2Tone.Warning else if (positive) Ui2Tone.Success else Ui2Tone.Neutral).colors
    Surface(Modifier.fillMaxWidth(), shape = Ui2.shape, color = colors.container, contentColor = colors.content) {
        Row(Modifier.padding(Ui2.padding), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (warning) Icons.Outlined.WarningAmber else if (positive) Icons.Outlined.CheckCircle else Icons.Outlined.Info,
                null, Modifier.size(18.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable internal fun InventoryPanel(inventory: BackupInventory?) = Ui2Section("Auf diesem Gerät") {
    listOf("Belege" to inventory?.receipts?.toString(), "Dokumente" to inventory?.documents?.toString(),
        "Bankbuchungen" to inventory?.transactions?.toString(), "Lokaler Speicher" to inventory?.bytes?.let { backupSize(it) })
        .forEach { (label, value) -> Ui2FactRow(label, value ?: "–") }
}

/** Fortschritt beim Wiederherstellen: Datei, Prüfen, Übernehmen. */
@Composable internal fun RestoreSteps(current: Int) {
    val labels = listOf("Datei", "Prüfen", "Übernehmen")
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Schritt ${current + 1} von 3: ${labels[current]}" }) {
        labels.forEachIndexed { index, label ->
            val colors = (if (index <= current) Ui2Tone.Success else Ui2Tone.Neutral).colors
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Surface(shape = CircleShape, color = colors.container, contentColor = colors.content) {
                    Box(Modifier.sizeIn(minWidth = 24.dp, minHeight = 24.dp), contentAlignment = Alignment.Center) {
                        Text("${index + 1}", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Text(label, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    fontWeight = if (index == current) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

internal fun backupDay(value: Long): String {
    val day = Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when (day) {
        today -> "Heute"
        today.minusDays(1) -> "Gestern"
        today.plusDays(1) -> "Morgen"
        else -> day.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    }
}

internal fun backupMoment(value: Long) = "${backupDay(value)}, ${backupTime(value).takeLast(5)} Uhr"

/** Blaue Hauptkarte der Vorlagen. */
@Composable internal fun BackupHero(title: String, detail: String? = null, overline: String? = null,
    modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(unitHeroBrush, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        overline?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall) }
        Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge)
        detail?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable internal fun HistoryTabs(cloud: Boolean, enabled: Boolean, change: () -> Unit) {
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        listOf("Lokal", "Google Drive").forEachIndexed { index, text ->
            val selected = cloud == (index == 1)
            Ui2Choice(text, selected, horizontalPadding = 14.dp, enabled = enabled) { if (!selected) change() }
        }
    }
}

@Composable internal fun BackupHistoryPage(state: OfflineBackupController.State, enabled: Boolean,
    openCloud: () -> Unit, restore: (android.net.Uri) -> Unit, selectFile: () -> Unit, openLegacy: () -> Unit) {
    val latest = state.history?.lastFullSuccess
    // A verified backup may still be retained after its event leaves the bounded history.
    val events = (state.history?.recent.orEmpty().asReversed() + listOfNotNull(latest))
        .distinctBy { it.operationId to it.kind }.sortedByDescending { it.timeMillis }
    BackupColumns(left = {
        HistoryTabs(false, enabled, openCloud)
        when {
            state.historyProblem != null -> BackupError(state.historyProblem)
            !state.loaded -> LinearProgressIndicator(Modifier.fillMaxWidth())
            latest == null -> BackupHero("Keine lokale Vollsicherung im Verlauf", "Wähle eine Datei aus oder öffne Google Drive.")
            else -> BackupHero("Letzte erfolgreiche Sicherung",
                "${backupMoment(latest.timeMillis)} · ${backupSize(requireNotNull(latest.bytes))}")
        }
        var showAll by remember { mutableStateOf(false) }
        val visible = if (showAll) events else events.take(5)
        visible.groupBy { backupDay(it.timeMillis) }.forEach { (day, rows) ->
            Ui2Section(day) {
                rows.forEachIndexed { index, item ->
                    if (index > 0) Ui2RowDivider()
                    val automatic = item.origin == OfflineBackupHistory.Origin.AUTOMATIC
                    val label = when (item.kind) {
                        OfflineBackupHistory.Kind.FULL -> if (automatic) "Automatisch" else "Manuell"
                        OfflineBackupHistory.Kind.PARTIAL -> "Rettung · unvollständig"
                        OfflineBackupHistory.Kind.RESTORE -> "Wiederherstellung"
                    }
                    val result = when (item.outcome) {
                        OfflineBackupHistory.Outcome.STARTED -> "Gestartet"
                        OfflineBackupHistory.Outcome.VERIFIED -> if (item.kind == OfflineBackupHistory.Kind.PARTIAL) "Unvollständig" else "Erfolgreich"
                        OfflineBackupHistory.Outcome.CANCELLED -> "Abgebrochen"
                        OfflineBackupHistory.Outcome.FAILED -> "Fehlgeschlagen"
                        OfflineBackupHistory.Outcome.INTERRUPTED -> "Unterbrochen"
                        OfflineBackupHistory.Outcome.RESTORED -> "Wiederhergestellt"
                        OfflineBackupHistory.Outcome.ROLLED_BACK -> "Zurückgesetzt"
                    }
                    val uri = item.targetUri?.takeIf { item.outcome == OfflineBackupHistory.Outcome.VERIFIED }
                    val time = backupTime(item.timeMillis).takeLast(5) + " Uhr"
                    if (uri != null) {
                        BackupRow(time, if (automatic) Icons.Outlined.Sync else Icons.Outlined.Smartphone,
                            detail = listOfNotNull(label, item.bytes?.let { backupSize(it) },
                                item.fileCount?.let { if (it == 1L) "1 Datei" else "$it Dateien" },
                                item.rowCount?.let { if (it == 1L) "1 Datensatz" else "$it Datensätze" }).joinToString(" · "),
                            tone = if (item.kind == OfflineBackupHistory.Kind.FULL) Ui2Tone.Success else Ui2Tone.Warning, enabled = enabled
                        ) { restore(android.net.Uri.parse(uri)) }
                    } else {
                        val failed = item.outcome == OfflineBackupHistory.Outcome.FAILED
                        Ui2ListRow("$time · $result", subtitle = listOfNotNull(label, item.failure?.let(::backupFailureText)).joinToString(" · "),
                            icon = if (failed) Icons.Outlined.WarningAmber else Icons.Outlined.Info,
                            tone = if (failed) Ui2Tone.Warning else Ui2Tone.Neutral)
                    }
                }
            }
        }
        if (events.size > 5) TextButton(onClick = { showAll = !showAll }) {
            Text(if (showAll) "Weniger anzeigen" else "Alle Einträge anzeigen (${events.size})")
        }
    }, right = {
        Ui2Section("Weitere Möglichkeiten") {
            BackupRow("Sicherungsdatei auswählen", Icons.Outlined.Folder, Modifier.testTag("offline_backup_restore_inspect"),
                enabled = enabled, action = selectFile)
            Ui2RowDivider()
            BackupRow("Ältere ZIP-Sicherung öffnen", Icons.Outlined.Layers, tone = Ui2Tone.Neutral, enabled = enabled, action = openLegacy)
        }
        if (events.isNotEmpty()) {
            var summary by remember { mutableStateOf(false) }
            TextButton(onClick = { summary = !summary }) { Text("Letzte Ergebnisse") }
            if (summary) Ui2Card { BackupHistorySummary(state) }
        }
    })
}
