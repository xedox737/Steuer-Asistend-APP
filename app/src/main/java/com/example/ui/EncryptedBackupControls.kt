package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.OfflineBackupHistory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Presentation only. Password input deliberately never enters saved state. */
@Composable
internal fun EncryptedBackupControls(
    state: OfflineBackupController.State,
    blocked: Boolean = false,
    onFolder: () -> Unit,
    onPassword: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onReload: () -> Unit,
    onRestore: () -> Unit = {},
    summary: String? = null,
    onInventory: (() -> Unit)? = null,
    notice: String? = null,
) {
    val enabled = state.loaded && !state.busy && !blocked
    val success = state.history?.lastFullSuccess
    val setup = !state.folderReady || !state.configured
    val ok = success != null && !setup && !state.operationFailed && state.history?.lastAttempt == success
    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        BackupHero("Auf diesem Gerät", summary, when {
            !state.loaded -> "Sicherung wird geladen …"
            success != null -> "Letzte Vollsicherung: ${backupTime(success.timeMillis)} · ${backupSize(requireNotNull(success.bytes))}"
            else -> "Noch keine Vollsicherung"
        }, Modifier.testTag("backup_inventory").clip(RoundedCornerShape(16.dp))
            .then(if (onInventory != null) Modifier.clickable(onClickLabel = "Datenintegrität prüfen", onClick = onInventory) else Modifier))
        notice?.let {
            Box(Modifier.clip(Ui2.shape).then(if (onInventory != null) Modifier.clickable(onClick = onInventory) else Modifier)) {
                BackupBadge(it, warning = true)
            }
        }
        if (ok) BackupBadge("Sicherung erfolgreich", positive = true)
        if (setup && state.loaded) Ui2Section(if (success != null) "Sicherung einrichten" else "Erste Sicherung erstellen") {
            Text("Sichere deine Daten und Belege mit einem Passwort.", style = MaterialTheme.typography.bodyMedium)
            listOf("Ordner wählen" to state.folderReady, "Passwort festlegen" to state.configured).forEachIndexed { index, (text, done) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}. $text", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Ui2Badge(if (done) "erledigt" else "offen", if (done) Ui2Tone.Success else Ui2Tone.Neutral)
                }
            }
        }
        Ui2PrimaryButton(when {
            !state.folderReady && !state.configured -> "Sicherung einrichten"
            !state.folderReady -> "Ordner wählen"
            !state.configured -> "Passwort festlegen"
            else -> "Jetzt vollständig sichern"
        }, when {
            !state.folderReady -> onFolder
            !state.configured -> onPassword
            else -> onSave
        }, Modifier.fillMaxWidth().testTag(if (setup) "backup_setup" else "offline_backup_export"),
            enabled = enabled && state.keyProblem == null)
        Ui2SecondaryButton("Sicherung wiederherstellen", onRestore, Modifier.fillMaxWidth().testTag("backup_restore"), enabled = enabled)
        if (state.busy && state.operation != OfflineBackupController.Operation.CLOUD) {
            LinearProgressIndicator(Modifier.fillMaxWidth().testTag("offline_backup_progress"))
            if (state.operation != OfflineBackupController.Operation.LOADING) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("offline_backup_cancel")) { Text("Abbrechen") }
            }
        }
        state.status?.takeUnless { ok && it == "Lokale Sicherung erfolgreich." }?.let { message ->
            if (state.busy || state.operationFailed.not()) BackupNote(message, Modifier.testTag("offline_backup_v2_status"))
            else {
                BackupError(state.failureTitle, Modifier.testTag("offline_backup_v2_status"))
            }
        }
        if (!state.loaded && !state.busy || state.keyProblem != null && !state.busy) {
            TextButton(onClick = onReload, enabled = !blocked) { Text("Erneut prüfen") }
        }
    }
}

@Composable
internal fun BackupPreferences(state: OfflineBackupController.State, blocked: Boolean, onFolder: () -> Unit,
    onConfigure: (CharArray, CharArray, Boolean) -> Unit,
) {
    val enabled = !blocked && !state.busy && state.loaded
    var passwordDialog by remember { mutableStateOf(false) }
    BackupRow("Sicherungsordner", Icons.Outlined.Folder, Modifier.testTag("offline_backup_folder"),
        state.folderLabel, enabled, action = onFolder)
    Ui2RowDivider()
    BackupRow("Wiederherstellungspasswort", Icons.Outlined.Lock, Modifier.testTag("offline_backup_password_setup"),
        if (state.configured) "Eingerichtet · Passwort ändern" else "Einrichten", enabled && state.keyProblem == null,
        if (state.configured) Ui2Tone.Success else Ui2Tone.Info) { passwordDialog = true }
    if (passwordDialog) RecoveryPasswordDialog(change = state.configured,
        onDismiss = { passwordDialog = false }, onConfirm = { password, confirmation ->
            passwordDialog = false
            onConfigure(password, confirmation, state.configured)
        })
}

internal fun backupFailureText(failure: OfflineBackupHistory.Failure?): String = when (failure) {
    OfflineBackupHistory.Failure.UNAVAILABLE -> "Ziel oder Zugriff nicht verfügbar. Bitte den Sicherungsordner erneut auswählen."
    OfflineBackupHistory.Failure.STORAGE -> "Speicher- oder Schreibfehler. Bitte freien Speicher prüfen."
    OfflineBackupHistory.Failure.CAPACITY -> "Freier Platz im Zielordner fehlt oder ist nicht prüfbar. Bitte Speicher oder Ordner prüfen."
    OfflineBackupHistory.Failure.BUSY -> "Während der Sicherung wurden Daten geändert. Bitte nach dem Speichern erneut sichern."
    OfflineBackupHistory.Failure.SCHEDULE -> "Der nächste Termin konnte nicht geplant werden. Bitte den Zeitplan prüfen."
    OfflineBackupHistory.Failure.PREPARATION -> "Die automatische Sicherung konnte nicht vorbereitet werden. Bitte die App öffnen und manuell sichern."
    OfflineBackupHistory.Failure.VALIDATION -> "Sicherheitsprüfung fehlgeschlagen. Bitte Datenintegrität und Sicherungsordner prüfen."
    else -> "Keine genauere Ursache gespeichert. Bitte eine manuelle Sicherung versuchen."
}

@Composable
internal fun BackupHistorySummary(state: OfflineBackupController.State) {
    val context = LocalContext.current
    state.historyProblem?.let { SummaryText(it, Modifier.testTag("offline_backup_history_error"), error = true) }
    val history = state.history ?: return
    fun time(event: OfflineBackupHistory.Event): String = try {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(event.timeMillis))
    } catch (_: Exception) { "Zeit nicht verfügbar" }
    fun outcome(event: OfflineBackupHistory.Event): String = when (event.outcome) {
        OfflineBackupHistory.Outcome.STARTED -> "begonnen; Abschluss nicht bestätigt"
        OfflineBackupHistory.Outcome.VERIFIED -> if (event.kind == OfflineBackupHistory.Kind.PARTIAL) "unvollständig gespeichert" else "erfolgreich"
        OfflineBackupHistory.Outcome.FAILED -> "fehlgeschlagen: ${backupFailureText(event.failure)}"
        OfflineBackupHistory.Outcome.CANCELLED -> "abgebrochen"
        OfflineBackupHistory.Outcome.INTERRUPTED -> "unterbrochen"
        OfflineBackupHistory.Outcome.RESTORED -> "abgeschlossen"
        OfflineBackupHistory.Outcome.ROLLED_BACK -> "zurückgesetzt"
    }
    val success = history.lastFullSuccess
    if (success == null) SummaryText("Noch keine erfolgreiche Vollsicherung.", Modifier.testTag("offline_backup_history_success"))
    else {
        SummaryText("Letzte erfolgreiche Vollsicherung: ${time(success)}", Modifier.testTag("offline_backup_history_success"))
        SummaryText("Ziel: ${state.lastSuccessTargetLabel ?: "Zielname nicht verfügbar"} · ${android.text.format.Formatter.formatFileSize(context, requireNotNull(success.bytes))} · ${success.fileCount} Dateien · ${success.rowCount} Datensätze")
    }
    history.lastAttempt?.let { event ->
        val kind = when {
            event.kind == OfflineBackupHistory.Kind.PARTIAL -> "Teilsicherung"
            event.origin == OfflineBackupHistory.Origin.AUTOMATIC -> "Automatische Vollsicherung"
            else -> "Vollsicherung"
        }
        SummaryText("Letzter Versuch ($kind): ${outcome(event)} · ${time(event)}", Modifier.testTag("offline_backup_history_attempt"))
    }
    history.lastPartial?.let { SummaryText("Letzte Rettungssicherung (unvollständig): ${time(it)}", Modifier.testTag("offline_backup_history_partial")) }
    history.lastRestore?.let { SummaryText("Letzte Wiederherstellung: ${outcome(it)} · ${time(it)}", Modifier.testTag("offline_backup_history_restore")) }
}

@Composable
private fun SummaryText(text: String, modifier: Modifier = Modifier, error: Boolean = false) =
    if (error) BackupError(text, modifier) else BackupNote(text, modifier)

@Composable
internal fun RecoveryPasswordDialog(change: Boolean, onDismiss: () -> Unit, onConfirm: (CharArray, CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    val valid = password.length in 16..1024 && password == confirmation
    AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface,onDismissRequest = onDismiss,
        title = { Text(if (change) "Wiederherstellungspasswort ändern" else "Wiederherstellungspasswort einrichten") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ohne dieses Passwort ist eine Wiederherstellung nicht möglich. Bitte außerhalb der App sicher aufbewahren.")
                if (change) Text("Ältere Archive benötigen weiterhin ihr bisheriges Passwort.")
                OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Passwort") },
                    modifier = Modifier.testTag("offline_backup_password"), singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    isError = password.length > 1024,
                    supportingText = { Text(if (password.length > 1024) "Höchstens 1024 Zeichen" else "Mindestens 16 Zeichen") })
                OutlinedTextField(value = confirmation, onValueChange = { confirmation = it }, label = { Text("Passwort bestätigen") },
                    modifier = Modifier.testTag("offline_backup_password_confirmation"), singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    isError = confirmation.isNotEmpty() && password != confirmation,
                    supportingText = { if (confirmation.isNotEmpty() && password != confirmation) Text("Die Passwörter stimmen nicht überein.") })
            }
        },
        confirmButton = { TextButton(enabled = valid, modifier = Modifier.testTag("offline_backup_password_confirm"), onClick = {
            val ownedPassword = password.toCharArray()
            val ownedConfirmation = confirmation.toCharArray()
            password = ""; confirmation = ""
            onConfirm(ownedPassword, ownedConfirmation)
        }) { Text("Einrichten") } },
        dismissButton = { TextButton(onClick = { password = ""; confirmation = ""; onDismiss() }) { Text("Abbrechen") } })
}
