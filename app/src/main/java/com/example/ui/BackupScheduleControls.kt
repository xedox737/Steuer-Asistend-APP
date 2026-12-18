package com.example.ui

import android.Manifest
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import com.example.data.OfflineBackupHistory
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.MaterialTheme
import com.example.data.CloudArchivePlan
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import com.example.data.OfflineBackupSchedule
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Job

private fun intervalLabel(rule: OfflineBackupSchedule.Rule) = when (rule.cadence) {
    OfflineBackupSchedule.Cadence.DAILY -> "Täglich"
    OfflineBackupSchedule.Cadence.WEEKLY -> "Wöchentlich · " + rule.day?.getDisplayName(TextStyle.FULL, Locale.GERMAN)
    OfflineBackupSchedule.Cadence.MONTHLY -> "Monatlich am 1."
}

internal fun scheduleLabel(rule: OfflineBackupSchedule.Rule) = "${intervalLabel(rule)} um ${rule.time} Uhr"

@Composable
internal fun BackupScheduleControls(
    state: OfflineBackupController.State,
    blocked: Boolean,
    cloud: CloudArchivePlan.State? = null,
    onFolder: (() -> Unit)? = null,
    onPower: (() -> Unit)? = null,
    save: (Boolean, OfflineBackupSchedule.Rule, Int) -> Job?,
) {
    var editing by remember { mutableStateOf(false) }
    val schedule = state.schedule.takeIf { cloud == null }
    val config = schedule?.config
    val current = cloud?.rule ?: config?.rule
    val enabled = if (cloud == null) config?.enabled == true else cloud.rule != null
    val ready = if (cloud == null) state.canSave && state.scheduleProblem == null else state.configured
    val target = if (cloud == null) state.scheduleLabel ?: state.folderLabel else "Google Drive"
    val zone = ZoneId.systemDefault()
    val locale = Locale.getDefault()
    val dateFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(locale).withZone(zone)
    val editable = !blocked && !state.busy
    BackupGroup {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(Icons.Default.Sync, null, tint = AccentBlue)
            Text("Automatisch sichern", Modifier.weight(1f).padding(horizontal = 10.dp), color = DarkNavy,
                style = MaterialTheme.typography.titleMedium)
            Switch(checked = enabled, enabled = editable && (ready || enabled),
                colors = SwitchDefaults.colors(checkedTrackColor = AccentBlue),
                onCheckedChange = { on ->
                    if (on) editing = true else current?.let { save(false, it, config?.warningDays ?: 7) }
                })
        }
        if (!ready && !enabled && !state.busy) Text(if (cloud == null) "Zuerst Ordner und Passwort einrichten."
            else "Verbindung und Passwort erforderlich.", color = SlateGray)
        if (cloud == null && state.scheduleProblem != null) Text("Zeitplan konnte nicht geladen werden.", color = CrimsonRed)
        if (enabled && current != null) {
            HorizontalDivider(color = BorderColor)
            if (cloud == null) {
                BackupRow("Intervall", Icons.Default.DateRange, detail = intervalLabel(current), enabled = editable) { editing = true }
                HorizontalDivider(color = BorderColor)
                BackupRow("Uhrzeit", Icons.Default.Schedule, detail = "${current.time} Uhr", enabled = editable) { editing = true }
                if (onFolder != null) {
                    HorizontalDivider(color = BorderColor)
                    BackupRow("Ordner", Icons.Default.Folder, detail = target, enabled = editable, action = onFolder)
                }
            } else {
                BackupRow(scheduleLabel(current), Icons.Default.Schedule, enabled = editable,
                    detail = cloud.due.takeIf { it > 0 && !cloud.retrying }?.let { "Nächste Sicherung ab ${backupMoment(it)}" }) { editing = true }
            }
        }
    }
    if (enabled && current != null) {
        if (cloud?.failurePhase != null) {
            val hint = when (cloud.failurePhase) {
                CloudArchivePlan.Phase.PREPARATION -> "Vorbereitung fehlgeschlagen. Bitte die App öffnen und manuell sichern."
                CloudArchivePlan.Phase.SIGN_IN -> "Google-Anmeldung fehlgeschlagen. Bitte die Verbindung prüfen."
                CloudArchivePlan.Phase.FOLDER -> "Sicherungsordner in Google Drive nicht erreichbar."
                CloudArchivePlan.Phase.SNAPSHOT -> "Archiv konnte nicht erstellt werden. Bitte Datenintegrität und Speicher prüfen."
                CloudArchivePlan.Phase.UPLOAD -> "Upload nicht bestätigt. Bitte zuerst den Cloud-Sicherungsverlauf prüfen."
            }
            Text(dateFormat.format(Instant.ofEpochMilli(cloud.failedAt)) + " · " + hint, color = CrimsonRed)
        }
        if (cloud?.retrying == true) Text("Android versucht die Sicherung erneut.", color = SlateGray)
        val due = cloud?.lastDue ?: schedule?.lastStart?.occurrence?.dueMillis
        val started = cloud?.lastStart ?: schedule?.lastStart?.startedMillis
        if (due != null && due > 0 && started != null && started >= due) {
            val delay = startDelayLabel(due, started)
            val id = schedule?.lastStart?.occurrence?.id
            val verified = id != null && (state.history?.lastFullSuccess?.operationId == id ||
                state.history?.recent.orEmpty().any { it.operationId == id && it.kind == OfflineBackupHistory.Kind.FULL &&
                    it.outcome == OfflineBackupHistory.Outcome.VERIFIED })
            if (cloud == null || delay != null || onPower == null) BackupGroup {
                Text("Letzter automatischer Start", color = DarkNavy, style = MaterialTheme.typography.titleMedium)
                if (verified) BackupBadge("Sicherung erfolgreich", positive = true)
                Text("Geplant für ${dateFormat.format(Instant.ofEpochMilli(due))}\nGestartet am ${dateFormat.format(Instant.ofEpochMilli(started))}", color = SlateGray)
                delay?.let { BackupBadge(it, warning = true) }
            }
        }
        schedule?.active?.let { Text("Sicherung läuft seit ${dateFormat.format(Instant.ofEpochMilli(it.startedMillis))}") }
        if (onPower == null) {
            BackgroundBackupSettings()
            if (cloud == null) BackupNotificationPermission()
        }
    }
    if (onPower != null && (cloud == null || enabled)) BackupGroup {
        if (cloud == null) {
            var retention by remember { mutableStateOf(false) }
            BackupRow("Aufbewahrung", Icons.Default.Storage) { retention = !retention }
            if (retention) Text("7 tägliche, 4 wöchentliche und 3 monatliche Sicherungen.", color = SlateGray)
            HorizontalDivider(color = BorderColor)
        }
        BackupRow("Akku & Hintergrund", Icons.Default.BatteryChargingFull, action = onPower)
    }
    if (!editing) return

    var options by remember { mutableStateOf(false) }
    var time by remember { mutableStateOf(current?.time?.toString() ?: "07:00") }
    var cadence by remember { mutableStateOf(current?.cadence ?: OfflineBackupSchedule.Cadence.DAILY) }
    var day by remember { mutableStateOf(current?.day) }
    var warningDays by remember { mutableStateOf((config?.warningDays ?: 7).toString()) }
    val warning = warningDays.toIntOrNull()?.takeIf { it in 1..90 }
    val parsed = time.takeIf { it.matches(Regex("[0-9]{2}:[0-9]{2}")) }
        ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface,
        onDismissRequest = { editing = false },
        title = { Text(if (cloud == null) "Lokaler Zeitplan" else "Drive-Zeitplan") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Ziel · ${if (cloud == null) state.folderLabel else target}")
                OutlinedTextField(value = time, onValueChange = { if (it.length <= 5) time = it },
                    label = { Text("Ortszeit (HH:MM)") }, singleLine = true)
                TextButton(onClick = {
                    cadence = when (cadence) {
                        OfflineBackupSchedule.Cadence.DAILY -> OfflineBackupSchedule.Cadence.WEEKLY
                        OfflineBackupSchedule.Cadence.WEEKLY -> OfflineBackupSchedule.Cadence.MONTHLY
                        OfflineBackupSchedule.Cadence.MONTHLY -> OfflineBackupSchedule.Cadence.DAILY
                    }
                }) {
                    Text(when (cadence) {
                        OfflineBackupSchedule.Cadence.DAILY -> "Täglich"
                        OfflineBackupSchedule.Cadence.WEEKLY -> "Wöchentlich"
                        OfflineBackupSchedule.Cadence.MONTHLY -> "Monatlich am 1."
                    })
                }
                if (cadence == OfflineBackupSchedule.Cadence.WEEKLY) {
                    val weekday = day ?: DayOfWeek.MONDAY
                    TextButton(onClick = { day = weekday.plus(1) }) { Text(weekday.getDisplayName(TextStyle.FULL, locale)) }
                }
                if (cloud == null) TextButton(onClick = { options = !options }) {
                    Text(if (options) "Erinnerung schließen" else "Erinnerung einstellen")
                }
                if (cloud == null && options) OutlinedTextField(value = warningDays, onValueChange = { if (it.length <= 2) warningDays = it },
                    label = { Text("Warnen nach Tagen ohne Vollsicherung (1–90)") },
                    singleLine = true, isError = warning == null)
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null && warning != null && ready && !blocked, onClick = {
                val rule = OfflineBackupSchedule.Rule(cadence, requireNotNull(parsed),
                    if (cadence == OfflineBackupSchedule.Cadence.WEEKLY) day ?: DayOfWeek.MONDAY else null, zone)
                if (save(true, rule, requireNotNull(warning)) != null) editing = false
            }) { Text("Zeitplan speichern") }
        },
        dismissButton = {
            TextButton(onClick = { editing = false }) { Text("Abbrechen") }
        },
    )
}

@Composable
internal fun BackupNotificationPermission() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    if (!allowed) {
        Text("Android-Benachrichtigungen für Sicherungsprobleme sind ausgeschaltet.")
        if (Build.VERSION.SDK_INT >= 33) {
            TextButton(onClick = { request.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                Text("Sicherungsbenachrichtigungen erlauben")
            }
        }
    }
}

internal fun startDelayLabel(due: Long, started: Long): String? {
    val minutes = (started - due) / 60_000
    if (minutes < 1) return null
    val delay = if (minutes < 60) "$minutes Min." else "${minutes / 60} Std. ${minutes % 60} Min."
    return "Start um $delay verzögert"
}

internal fun backgroundHint(restricted: Boolean, saving: Boolean, optimized: Boolean): String? = when {
    restricted -> "Android schränkt die Hintergrundaktivität ein. Bitte unter Akku „Keine Einschränkungen“ wählen."
    saving -> "Der Energiesparmodus ist aktiv und kann Sicherungen verzögern."
    optimized -> "Die Akkuoptimierung kann den Start verzögern. Bei Problemen auch den Autostart prüfen."
    else -> null
}

private fun backgroundHint(context: Context): String? {
    val activity = context.getSystemService(ActivityManager::class.java)
    val power = context.getSystemService(PowerManager::class.java)
    return backgroundHint(Build.VERSION.SDK_INT >= 28 && activity?.isBackgroundRestricted == true,
        power?.isPowerSaveMode == true, power?.isIgnoringBatteryOptimizations(context.packageName) == false)
}

@Composable
internal fun BackgroundBackupSettings() {
    val context = LocalContext.current
    var hint by remember { mutableStateOf<String?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hint = backgroundHint(context)
    }
    val message = hint
    if (message != null) BackupBadge(message, warning = true)
    else Text("Android kann den Start verzögern.", style = MaterialTheme.typography.bodySmall, color = SlateGray)
    TextButton(onClick = {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        try {
            context.startActivity(intent)
            unavailable = false
        } catch (_: android.content.ActivityNotFoundException) {
            unavailable = true
        } catch (_: SecurityException) {
            unavailable = true
        }
    }) { Text("Android-Einstellungen öffnen") }
    if (unavailable) Text("Unter Einstellungen → Apps → ImmoPilot die Akkuoptionen prüfen.", color = SlateGray)
}
