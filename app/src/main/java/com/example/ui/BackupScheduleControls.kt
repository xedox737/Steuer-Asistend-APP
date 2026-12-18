package com.example.ui

import android.Manifest
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import com.example.data.CloudArchivePlan
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

    ScheduleDialog(current, cloud != null, if (cloud == null) state.folderLabel else target,
        config?.warningDays ?: 7, ready && editable, onDismiss = { editing = false }) { rule, days ->
        if (save(true, rule, days) != null) editing = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleDialog(current: OfflineBackupSchedule.Rule?, drive: Boolean, target: String,
    warningDays: Int, enabled: Boolean, onDismiss: () -> Unit,
    onSave: (OfflineBackupSchedule.Rule, Int) -> Unit) {
    val clock = rememberTimePickerState(current?.time?.hour ?: 7, current?.time?.minute ?: 0, is24Hour = true)
    var input by remember { mutableStateOf<String?>(null) }
    var cadence by remember { mutableStateOf(current?.cadence ?: OfflineBackupSchedule.Cadence.DAILY) }
    var day by remember { mutableStateOf(current?.day ?: DayOfWeek.MONDAY) }
    var options by remember { mutableStateOf(false) }
    var days by remember { mutableStateOf(warningDays.toString()) }
    val warning = days.toIntOrNull()?.takeIf { it in 1..90 }
    val time = if (input == null) LocalTime.of(clock.hour, clock.minute)
        else input?.takeIf { it.length == 5 }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 420.dp).fillMaxWidth().imePadding(),
            shape = MaterialTheme.shapes.extraLarge, color = Color.White) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BackupHeading(if (drive) "Drive-Zeitplan" else "Lokaler Zeitplan")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(if (drive) Icons.Default.Cloud else Icons.Default.Folder, null, tint = AccentBlue)
                        Text(target, color = SlateGray)
                    }
                    Text("Wie oft?", style = MaterialTheme.typography.titleMedium, color = DarkNavy)
                    CadenceButtons(cadence) { cadence = it }
                    if (cadence == OfflineBackupSchedule.Cadence.WEEKLY) {
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            BackupRow("Wochentag", Icons.Default.DateRange, detail = day.getDisplayName(TextStyle.FULL, Locale.GERMAN)) {
                                expanded = true
                            }
                            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                DayOfWeek.entries.forEach { choice ->
                                    DropdownMenuItem(text = { Text(choice.getDisplayName(TextStyle.FULL, Locale.GERMAN)) },
                                        onClick = { day = choice; expanded = false })
                                }
                            }
                        }
                    } else if (cadence == OfflineBackupSchedule.Cadence.MONTHLY) {
                        Text("Am 1. jedes Monats", color = SlateGray)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Uhrzeit", style = MaterialTheme.typography.titleMedium, color = DarkNavy)
                        IconButton(onClick = {
                            if (input == null) input = LocalTime.of(clock.hour, clock.minute).toString()
                            else {
                                time?.let { clock.hour = it.hour; clock.minute = it.minute }
                                input = null
                            }
                        }) {
                            if (input == null) Icon(Icons.Default.Keyboard, "Uhrzeit eingeben", tint = AccentBlue)
                            else Icon(Icons.Default.Schedule, "Uhr anzeigen", tint = AccentBlue)
                        }
                    }
                    if (input == null) {
                        TimePicker(clock, modifier = Modifier.align(Alignment.CenterHorizontally),
                            layoutType = TimePickerLayoutType.Vertical,
                            colors = TimePickerDefaults.colors(
                                clockDialColor = AccentBlue.copy(alpha = .08f), selectorColor = AccentBlue,
                                clockDialSelectedContentColor = Color.White, clockDialUnselectedContentColor = DarkNavy,
                                timeSelectorSelectedContainerColor = AccentBlue, timeSelectorSelectedContentColor = Color.White,
                                timeSelectorUnselectedContainerColor = AccentBlue.copy(alpha = .1f),
                                timeSelectorUnselectedContentColor = DarkNavy))
                    } else {
                        OutlinedTextField(value = input.orEmpty(), onValueChange = { value ->
                            if (value.length <= 5) input = value
                        }, modifier = Modifier.fillMaxWidth().testTag("schedule_time"),
                            label = { Text("Ortszeit (HH:MM)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            isError = time == null, supportingText = { if (time == null) Text("Bitte eine Uhrzeit von 00:00 bis 23:59 eingeben.") })
                    }
                    if (!drive) {
                        BackupRow(if (options) "Erinnerung schließen" else "Erinnerung einstellen",
                            Icons.Default.Notifications) { options = !options }
                        if (options) OutlinedTextField(value = days, onValueChange = { if (it.length <= 2) days = it },
                            label = { Text("Warnen nach Tagen ohne Vollsicherung (1–90)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true, isError = warning == null)
                    }
                }
                Button(onClick = {
                    val rule = OfflineBackupSchedule.Rule(cadence, requireNotNull(time),
                        day.takeIf { cadence == OfflineBackupSchedule.Cadence.WEEKLY }, ZoneId.systemDefault())
                    onSave(rule, requireNotNull(warning))
                }, enabled = time != null && warning != null && enabled, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)) { Text("Zeitplan speichern") }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Abbrechen") }
            }
        }
    }
}

@Composable
private fun CadenceButtons(selected: OfflineBackupSchedule.Cadence, select: (OfflineBackupSchedule.Cadence) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val stacked = maxWidth < 300.dp * LocalDensity.current.fontScale
        @Composable fun Choice(item: OfflineBackupSchedule.Cadence, modifier: Modifier) {
            val active = item == selected
            val label = when (item) {
                OfflineBackupSchedule.Cadence.DAILY -> "Täglich"
                OfflineBackupSchedule.Cadence.WEEKLY -> "Wöchentlich"
                OfflineBackupSchedule.Cadence.MONTHLY -> "Monatlich"
            }
            Surface(modifier.selectable(active, role = Role.RadioButton, onClick = { select(item) }),
                shape = Ui2.controlShape, color = if (active) AccentBlue else AccentBlue.copy(alpha = .1f)) {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = if (active) Color.White else DarkNavy)
                }
            }
        }
        if (stacked) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OfflineBackupSchedule.Cadence.entries.forEach { Choice(it, Modifier.fillMaxWidth()) }
        } else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OfflineBackupSchedule.Cadence.entries.forEach { Choice(it, Modifier.weight(1f)) }
        }
    }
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
