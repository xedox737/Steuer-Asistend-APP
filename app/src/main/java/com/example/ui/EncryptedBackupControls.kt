package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
    onConfigure: (CharArray, CharArray, Boolean) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onReload: () -> Unit,
    onHistory: () -> Unit = {},
    onRestore: () -> Unit = {},
    onIssue: () -> Unit = {},
) {
    var passwordDialog by remember { mutableStateOf(false) }
    val enabled = state.loaded && !state.busy && !blocked
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val success = state.history?.lastFullSuccess
        if (success == null) Text(if (state.historyProblem == null) "Noch keine erfolgreiche Vollsicherung." else "Verlauf nicht verfügbar.", color = SlateGray)
        else {
            BackupBadge("Sicherung erfolgreich · ${backupSize(requireNotNull(success.bytes))}", positive = true)
            Text("Zuletzt am ${backupTime(success.timeMillis)}", color = DarkNavy)
            state.lastSuccessTargetLabel?.let { Text(it, color = SlateGray) }
        }
        if (!state.configured || !state.folderReady) Text(when {
            state.keyProblem != null -> "Passwortschutz nicht verfügbar. Bitte erneut prüfen."
            !state.configured && !state.folderReady -> "Zum Start Ordner wählen und Passwort einrichten."
            !state.configured -> "Bitte Wiederherstellungspasswort einrichten."
            else -> "Bitte Sicherungsordner auswählen."
        }, color = SlateGray)
        Button(onClick = onSave, enabled = state.canSave && !blocked,
            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
            modifier = Modifier.fillMaxWidth().testTag("offline_backup_export")) {
            Text("Jetzt Vollsicherung erstellen")
        }
        OutlinedButton(onClick = onRestore, enabled = enabled,
            modifier = Modifier.fillMaxWidth().testTag("offline_backup_restore_inspect")) { Text("Sicherung wiederherstellen") }
        BackupRow("Sicherungsordner", Icons.Default.Folder, Modifier.testTag("offline_backup_folder"),
            state.folderLabel, enabled, onFolder)
        BackupRow("Sicherungshistorie", Icons.Default.History, Modifier.testTag("backup_history"), action = onHistory)
        BackupRow("Wiederherstellungspasswort", Icons.Default.Lock, Modifier.testTag("offline_backup_password_setup"),
            if (state.configured) "Eingerichtet · ändern" else "Einrichten", enabled && state.keyProblem == null) { passwordDialog = true }
        if (state.busy && state.operation != OfflineBackupController.Operation.CLOUD) {
            LinearProgressIndicator(Modifier.fillMaxWidth().testTag("offline_backup_progress"))
            if (state.operation != OfflineBackupController.Operation.LOADING) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("offline_backup_cancel")) { Text("Abbrechen") }
            }
        }
        state.status?.let { message ->
            if (state.busy || state.operationFailed.not()) Text(message, Modifier.testTag("offline_backup_v2_status"), color = SlateGray)
            else {
                Text(state.failureTitle, Modifier.testTag("offline_backup_v2_status"), color = CrimsonRed)
                TextButton(onClick = onIssue) { Text("Fehler und Hilfe anzeigen") }
            }
        }
        if (!state.loaded && !state.busy || state.keyProblem != null && !state.busy) {
            TextButton(onClick = onReload, enabled = !blocked) { Text("Erneut prüfen") }
        }
    }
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
    state.historyProblem?.let { Text(it, Modifier.testTag("offline_backup_history_error"), color = MaterialTheme.colorScheme.error) }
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
    if (success == null) Text("Noch keine erfolgreiche Vollsicherung.", Modifier.testTag("offline_backup_history_success"))
    else {
        Text("Letzte erfolgreiche Vollsicherung: ${time(success)}", Modifier.testTag("offline_backup_history_success"))
        Text("Ziel: ${state.lastSuccessTargetLabel ?: "Zielname nicht verfügbar"} · ${android.text.format.Formatter.formatFileSize(context, requireNotNull(success.bytes))} · ${success.fileCount} Dateien · ${success.rowCount} Datensätze")
    }
    history.lastAttempt?.let { event ->
        val kind = when {
            event.kind == OfflineBackupHistory.Kind.PARTIAL -> "Teilsicherung"
            event.origin == OfflineBackupHistory.Origin.AUTOMATIC -> "Automatische Vollsicherung"
            else -> "Vollsicherung"
        }
        Text("Letzter Versuch ($kind): ${outcome(event)} · ${time(event)}", Modifier.testTag("offline_backup_history_attempt"))
    }
    history.lastPartial?.let { Text("Letzte Rettungssicherung (unvollständig): ${time(it)}", Modifier.testTag("offline_backup_history_partial")) }
    history.lastRestore?.let { Text("Letzte Wiederherstellung: ${outcome(it)} · ${time(it)}", Modifier.testTag("offline_backup_history_restore")) }
}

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
