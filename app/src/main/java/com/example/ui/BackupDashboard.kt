package com.example.ui

import androidx.compose.foundation.background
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
    HOME("Datensicherung"), DRIVE("Google Drive"), HISTORY("Sicherungshistorie"),
    INTEGRITY("Datenintegrität"), CLOUD_HISTORY("Cloud-Sicherungsverlauf")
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
    detail: String? = null, enabled: Boolean = true, action: () -> Unit) {
    Row(modifier.fillMaxWidth().clickable(enabled = enabled, onClick = action).heightIn(min = 48.dp)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = if (enabled) AccentBlue else SlateGray, modifier = Modifier.size(21.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) DarkNavy else SlateGray, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            detail?.let { Text(it, color = SlateGray, style = MaterialTheme.typography.bodySmall) }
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
    unresolved: Int, blocked: Boolean, check: () -> Unit, details: () -> Unit) {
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
        OutlinedButton(onClick = check, enabled = !blocked, modifier = Modifier.fillMaxWidth()) { Text("Datenintegrität prüfen") }
        BackupRow(if (warning) "Fehlende Dateien anzeigen" else "Prüfdetails und Export", Icons.Default.FactCheck,
            Modifier.testTag("backup_details"), action = details)
    }
}

@Composable internal fun BackupHistoryPage(state: OfflineBackupController.State) {
    BackupPanel("Letzte Ergebnisse", Icons.Default.History) { BackupHistorySummary(state) }
    val events = state.history?.recent.orEmpty()
    if (events.isNotEmpty()) BackupPanel("Verlauf", Icons.Default.Schedule) {
        events.sortedByDescending { it.timeMillis }.forEach { item ->
            HorizontalDivider(color = BorderColor)
            val label = when (item.kind) {
                OfflineBackupHistory.Kind.FULL -> if (item.origin == OfflineBackupHistory.Origin.AUTOMATIC) "Automatische Vollsicherung" else "Vollsicherung"
                OfflineBackupHistory.Kind.PARTIAL -> "Rettung · unvollständig"
                OfflineBackupHistory.Kind.RESTORE -> "Wiederherstellung"
            }
            Text(label, fontWeight = FontWeight.Bold, color = DarkNavy)
            Text(backupTime(item.timeMillis) + (item.bytes?.let { " · ${backupSize(it)}" } ?: ""), color = SlateGray)
            Text(when (item.outcome) {
                OfflineBackupHistory.Outcome.STARTED -> "Gestartet"
                OfflineBackupHistory.Outcome.VERIFIED -> if (item.kind == OfflineBackupHistory.Kind.PARTIAL) "Unvollständig gespeichert" else "Sicherung erfolgreich"
                OfflineBackupHistory.Outcome.CANCELLED -> "Abgebrochen"
                OfflineBackupHistory.Outcome.FAILED -> "Fehlgeschlagen · ${backupFailureText(item.failure)}"
                OfflineBackupHistory.Outcome.INTERRUPTED -> "Unterbrochen"
                OfflineBackupHistory.Outcome.RESTORED -> "Wiederhergestellt"
                OfflineBackupHistory.Outcome.ROLLED_BACK -> "Zurückgesetzt"
            }, color = if (item.outcome == OfflineBackupHistory.Outcome.FAILED) CrimsonRed else SlateGray)
        }
    }
}
