package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Brush
import com.example.R
import java.time.LocalDate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class BackupPage(val label: String) {
    HOME("Datensicherung"), DRIVE("Google Drive"), HISTORY("Sicherung wiederherstellen"),
    SETTINGS("Daten und Einstellungen"), LOCAL("Lokal sichern"),
    POWER("Akku & Hintergrund"), LEGACY("Ältere ZIP-Sicherungen"),
    INTEGRITY("Datenintegrität"), CLOUD_HISTORY("Sicherung wiederherstellen")
}

internal fun backupTime(value: Long) = DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm")
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))

@Composable internal fun backupSize(value: Long) = android.text.format.Formatter.formatFileSize(LocalContext.current, value)

@Composable internal fun BackupPanel(title: String, icon: ImageVector, modifier: Modifier = Modifier,
    tint: Color = AccentBlue, subtitle: String? = null, action: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().then(if (action != null) Modifier.clickable(onClick = action) else Modifier),
        color = Color.White, shape = Ui2.shape, border = androidx.compose.foundation.BorderStroke(1.dp, BorderColor)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(44.dp).background(tint.copy(alpha = .11f), Ui2.iconShape), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = DarkNavy)
                    subtitle?.let { Text(it, color = SlateGray, style = MaterialTheme.typography.bodySmall) }
                }
                if (action != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = SlateGray)
            }
            content()
        }
    }
}

@Composable internal fun BackupRow(title: String, icon: ImageVector, modifier: Modifier = Modifier,
    detail: String? = null, enabled: Boolean = true, tint: Color = AccentBlue, positive: Boolean = false, action: () -> Unit) {
    Row(modifier.fillMaxWidth().clickable(enabled = enabled, onClick = action).heightIn(min = 48.dp)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = if (enabled) tint else SlateGray, modifier = Modifier.size(21.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) DarkNavy else SlateGray, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            detail?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (positive) Icon(Icons.Default.CheckCircle, null, tint = EmeraldGreen, modifier = Modifier.size(15.dp))
                    Text(it, color = SlateGray, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = SlateGray)
    }
}

@Composable internal fun BackupBadge(text: String, positive: Boolean = false, warning: Boolean = false) {
    val color = when { warning -> WarmOrange; positive -> EmeraldGreen; else -> SlateGray }
    Row(Modifier.fillMaxWidth().background(color.copy(alpha = .09f), Ui2.iconShape).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(when { warning -> Icons.Default.Warning; positive -> Icons.Default.CheckCircle; else -> Icons.Default.Info },
            null, tint = color, modifier = Modifier.size(20.dp))
        Text(text, color = DarkNavy, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable internal fun InventoryPanel(inventory: BackupInventory?, state: OfflineBackupController.State,
    unresolved: Int) {
    val report = state.integrityReport
    val count = inventory?.issues?.size
    val failed = report?.contains("Prüfung angehalten:") == true
    val warning = (count ?: 0) > 0 || failed || unresolved > 0
    val good = inventory != null && report?.contains("Originaldateien:") == true && !warning
    BackupPanel("Lokaler Datenbestand", Icons.Default.Smartphone, tint = if (good) EmeraldGreen else AccentBlue,
        subtitle = "Auf diesem Gerät") {
        val values = listOf("Belege" to inventory?.receipts?.toString(), "Dokumente" to inventory?.documents?.toString(),
            "Bankbuchungen" to inventory?.transactions?.toString(), "Lokaler Speicher" to inventory?.bytes?.let { backupSize(it) })
        Column(Modifier.fillMaxWidth().background(SoftBackground, Ui2.iconShape).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val columns = if (LocalDensity.current.fontScale > 1.4f) 1 else 2
            values.chunked(columns).forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { (label, value) ->
                        Column(Modifier.weight(1f)) {
                            Text(value ?: "–", color = DarkNavy, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(label, color = SlateGray, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        BackupBadge(when {
            count == 1 -> "Eine Originaldatei fehlt oder ist beschädigt."
            count != null && count > 1 -> "$count Originaldateien fehlen oder sind beschädigt."
            unresolved > 0 -> "$unresolved ältere Zuordnungen prüfen"
            failed -> "Prüfung nicht abgeschlossen"
            good -> "Zuletzt geprüft · 0 fehlerhafte Originale"
            else -> "Noch nicht vollständig geprüft"
        }, good, warning)
        report?.let { Text("Letzte Prüfung · ${it.lineSequence().first()}", style = MaterialTheme.typography.bodySmall, color = SlateGray) }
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

@Composable internal fun BackupGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = Ui2.shape, color = Color.White,
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderColor)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 3.dp), content = content)
    }
}

@Composable internal fun BackupHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = DarkNavy)
}

@Composable internal fun BackupHero(title: String, image: Int, detail: String? = null,
    positive: Boolean = false, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit = {}) {
    val colors = if (positive) listOf(Color(0xffe6faf3), Color(0xffcef7eb))
        else listOf(Color(0xffebf4ff), Color(0xffd7e8ff))
    Column(modifier.fillMaxWidth().background(Brush.linearGradient(colors), Ui2.shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (positive) Icon(Icons.Default.CheckCircle, null, tint = EmeraldGreen, modifier = Modifier.padding(top = 2.dp))
                    BackupHeading(title)
                }
                detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = DarkNavy) }
            }
            if (LocalDensity.current.fontScale < 1.4f)
                Image(painterResource(image), null, Modifier.fillMaxWidth(.33f).aspectRatio(1.08f))
        }
        content()
    }
}

@Composable internal fun HistoryTabs(cloud: Boolean, enabled: Boolean, change: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color.White, Ui2.controlShape).padding(3.dp)) {
        listOf("Lokal", "Google Drive").forEachIndexed { index, text ->
            val selected = cloud == (index == 1)
            TextButton(onClick = { if (!selected) change() }, enabled = enabled, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColors(containerColor = if (selected) AccentBlue.copy(alpha = .14f) else Color.Transparent)) {
                Text(text, color = DarkNavy, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable internal fun BackupHistoryPage(state: OfflineBackupController.State, enabled: Boolean,
    restore: (android.net.Uri) -> Unit, selectFile: () -> Unit, openLegacy: () -> Unit) {
    val latest = state.history?.lastFullSuccess
    // A verified backup may still be retained after its event leaves the bounded history.
    val events = (state.history?.recent.orEmpty().asReversed() + listOfNotNull(latest))
        .distinctBy { it.operationId to it.kind }.sortedByDescending { it.timeMillis }
    when {
        state.historyProblem != null -> Text(state.historyProblem, color = CrimsonRed)
        !state.loaded -> LinearProgressIndicator(Modifier.fillMaxWidth())
        latest == null -> BackupHero("Keine lokale Vollsicherung im Verlauf", R.drawable.backup_restore,
            "Wähle eine Datei aus oder öffne Google Drive.")
        else -> BackupHero("Letzte erfolgreiche Sicherung", R.drawable.backup_history,
            "${backupMoment(latest.timeMillis)} · ${backupSize(requireNotNull(latest.bytes))}", positive = true)
    }
    var showAll by remember { mutableStateOf(false) }
    val visible = if (showAll) events else events.take(5)
    visible.groupBy { backupDay(it.timeMillis) }.forEach { (day, rows) ->
        BackupHeading(day)
        BackupGroup {
            rows.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(color = BorderColor)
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
                    BackupRow(time, if (automatic) Icons.Default.Sync else Icons.Default.TouchApp,
                        detail = listOfNotNull(label, item.bytes?.let { backupSize(it) },
                            item.fileCount?.let { if (it == 1L) "1 Datei" else "$it Dateien" },
                            item.rowCount?.let { if (it == 1L) "1 Datensatz" else "$it Datensätze" }).joinToString(" · "),
                        positive = item.kind == OfflineBackupHistory.Kind.FULL, enabled = enabled
                    ) { restore(android.net.Uri.parse(uri)) }
                } else {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val failed = item.outcome == OfflineBackupHistory.Outcome.FAILED
                        Icon(if (failed) Icons.Default.ErrorOutline else Icons.Default.Info, null,
                            tint = if (failed) CrimsonRed else SlateGray, modifier = Modifier.size(21.dp))
                        Column {
                            Text("$time · $result", fontWeight = FontWeight.SemiBold, color = DarkNavy)
                            Text(listOfNotNull(label, item.failure?.let(::backupFailureText)).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium, color = SlateGray)
                        }
                    }
                }
            }
        }
    }
    if (events.size > 5) TextButton(onClick = { showAll = !showAll }) {
        Text(if (showAll) "Weniger anzeigen" else "Alle Einträge anzeigen (${events.size})")
    }
    BackupHeading("Weitere Möglichkeiten")
    BackupGroup {
        BackupRow("Sicherungsdatei auswählen", Icons.Default.FolderOpen, Modifier.testTag("offline_backup_restore_inspect"),
            enabled = enabled, action = selectFile)
        HorizontalDivider(color = BorderColor)
        BackupRow("Ältere ZIP-Sicherung öffnen", Icons.Default.Layers, enabled = enabled, action = openLegacy)
    }
    if (events.isNotEmpty()) {
        var summary by remember { mutableStateOf(false) }
        TextButton(onClick = { summary = !summary }) { Text("Letzte Ergebnisse") }
        if (summary) BackupHistorySummary(state)
    }
}
