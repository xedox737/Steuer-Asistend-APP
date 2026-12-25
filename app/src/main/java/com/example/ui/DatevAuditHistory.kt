package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ExportAuditRun
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Display boundary only: historical raw audit codes and ordering remain untouched. */
internal object DatevAuditPresentation {
    const val PREVIEW_LIMIT = 5
    fun statusLabel(status: String): String = when (status) {
        "SUCCESS" -> "Erfolgreich"
        "CREATED_NOT_READY" -> "Erstellt · noch nicht bereit"
        "CANCELLED" -> "Abgebrochen"
        "FAILED" -> "Fehlgeschlagen"
        else -> "Status unbekannt"
    }

    fun dateLabel(timestamp: Long): String = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("dd.MM.uuuu · HH:mm", Locale.GERMANY))

    fun formatLabel(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "csv" -> "CSV (DATEV)"
        "zip" -> "ZIP (DATEV)"
        else -> "Keine Datei"
    }

    fun tone(status: String): Ui2Tone = when (status) {
        "SUCCESS" -> Ui2Tone.Success
        "FAILED" -> Ui2Tone.Danger
        "CREATED_NOT_READY" -> Ui2Tone.Warning
        else -> Ui2Tone.Neutral
    }

    fun preview(runs: List<ExportAuditRun>): List<ExportAuditRun> = runs.take(PREVIEW_LIMIT)
    fun hasMore(runs: List<ExportAuditRun>): Boolean = runs.size > PREVIEW_LIMIT
}

/** Die neuesten Läufe auf der Ergebnisseite; ältere stehen in der Exporthistorie. */
@Composable
internal fun DatevAuditPreview(runs: List<ExportAuditRun>, onShowAll: () -> Unit) {
    Text("Exporthistorie (${runs.size})", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
    if (runs.isEmpty()) {
        DatevAuditEmptyState()
    } else {
        if (DatevAuditPresentation.hasMore(runs)) {
            Ui2SecondaryButton("Alle anzeigen (${runs.size})", onShowAll, Modifier.fillMaxWidth().testTag("datev_audit_show_all"))
        }
        DatevAuditPresentation.preview(runs).forEach { DatevAuditRunCard(it) }
    }
}

/** Alle Läufe, neuester zuerst. Ein Tipp zeigt die Details: auf dem Tablet rechts, auf dem Handy in der Karte. */
@Composable
internal fun DatevAuditHistory(runs: List<ExportAuditRun>) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // The DAO already orders timestamp DESC. Do not re-sort or re-load historical audits here.
            LazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("datev_audit_history"), contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                item {
                    Text("Alle Exportläufe (${runs.size}) · neuester zuerst", style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground)
                }
                if (runs.isEmpty()) item { DatevAuditEmptyState() }
                items(runs, key = { it.exportlaufId }) { run ->
                    val open = selectedId == run.exportlaufId
                    DatevAuditRunCard(run, expanded = open && !twoColumns, onClick = { selectedId = run.exportlaufId.takeIf { twoColumns || !open } })
                }
            }
            val shown = runs.firstOrNull { it.exportlaufId == selectedId } ?: runs.firstOrNull()
            if (twoColumns && shown != null) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Ui2Section("Details", Modifier.testTag("datev_audit_details")) { DatevAuditFacts(shown) }
            }
        }
    }
}

@Composable
private fun DatevAuditEmptyState() {
    Text("Bisher keine protokollierten Exportläufe vorhanden.", style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DatevAuditRunCard(run: ExportAuditRun, expanded: Boolean = false, onClick: (() -> Unit)? = null) {
    val tone = DatevAuditPresentation.tone(run.status)
    Ui2Card(Modifier.testTag("datev_audit_${run.exportlaufId}")) {
        Ui2ListRow(DatevAuditPresentation.dateLabel(run.timestamp),
            subtitle = "${run.bookingCount} ${if (run.bookingCount == 1) "Datensatz" else "Datensätze"} · ${DatevAuditPresentation.formatLabel(run.zipFileName)}",
            icon = if (run.status == "SUCCESS") Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, tone = tone, onClick = onClick,
            trailing = if (onClick == null) null else ({ Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "Details") }))
        Surface(shape = RoundedCornerShape(12.dp), color = tone.colors.container, contentColor = tone.colors.content) {
            Text(DatevAuditPresentation.statusLabel(run.status), Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                .testTag("datev_audit_status_${run.exportlaufId}"), style = MaterialTheme.typography.labelMedium)
        }
        if (expanded) { Ui2RowDivider(); DatevAuditFacts(run) }
    }
}

@Composable
private fun DatevAuditFacts(run: ExportAuditRun) {
    listOf(
        "Export-ID" to run.exportlaufId,
        "Objekt" to run.propertyName,
        "Zeitraum" to listOf(run.periodStart, run.periodEnd).filter(String::isNotBlank).map(com.example.util.DateFormatUtils::safeFormat).distinct().joinToString(" bis "),
        "Auswahl" to run.filterSummary,
        "Datensätze" to run.bookingCount.toString(),
        "Summe" to unitMoney(run.totalAmount),
        "Warnungen" to run.warningsCount.takeIf { it > 0 }?.toString().orEmpty(),
        "Dateiformat" to DatevAuditPresentation.formatLabel(run.zipFileName),
        "Datei" to run.zipFileName,
        "Kanzleiprofil" to run.kanzleiprofilNameVersion,
        "SHA-256" to run.zipSha256
    ).filter { it.second.isNotBlank() }.forEach { (label, value) -> Ui2FactRow(label, value) }
    if (run.logMessage.isNotBlank()) Text(run.logMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
