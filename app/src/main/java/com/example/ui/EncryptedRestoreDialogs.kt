package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.OfflineBackupRestoreInspector
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun EncryptedRestorePasswordDialog(onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface,onDismissRequest = onDismiss, title = { Text("Sicherung entschlüsseln") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Bitte das Wiederherstellungspasswort dieser Sicherung eingeben. Der aktuelle Bestand wird bei der Prüfung nicht verändert.")
            OutlinedTextField(value = password, onValueChange = { password = it }, singleLine = true,
                modifier = Modifier.testTag("offline_restore_password"), label = { Text("Wiederherstellungspasswort") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                isError = password.length > 1024,
                supportingText = { if (password.length > 1024) Text("Höchstens 1024 Zeichen") })
        }
    }, confirmButton = {
        Button(enabled = password.length in 16..1024, modifier = Modifier.testTag("offline_restore_password_confirm"), onClick = {
            val owned = password.toCharArray(); password = ""; onConfirm(owned)
        }) { Text("Sicherung prüfen") }
    }, dismissButton = { TextButton(onClick = { password = ""; onDismiss() }) { Text("Abbrechen") } })
}

@Composable
internal fun EncryptedRestorePreviewDialog(preview: OfflineBackupRestoreInspector.Preview, onClose: () -> Unit,
    onRestore: (Boolean) -> Boolean) {
    val context = LocalContext.current
    var confirmation by remember(preview.backupId) { mutableStateOf(false) }
    var includeCredentials by remember(preview.backupId) { mutableStateOf(false) }
    val created = remember(preview.archiveInfo.createdAt) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
            .format(Instant.parse(preview.archiveInfo.createdAt))
    }
    RestoreSteps(if (confirmation) 2 else 1)
    if (!confirmation) Box(Modifier.fillMaxWidth().padding(top = Ui2.spacing).testTag("offline_restore_preview")) {
        BackupColumns(left = {
            BackupHero(if (preview.missing.isEmpty()) "Sicherung geprüft" else "Unvollständige Rettungssicherung", created)
            Ui2Section("Enthaltener Inhalt") {
                listOf(
                    Triple(Icons.Outlined.Apartment, "Immobilien", preview.rowCounts["property_metadata"] ?: 0L),
                    Triple(Icons.Outlined.Description, "Belege", preview.rowCounts["receipts"] ?: 0L),
                    Triple(Icons.Outlined.Image, "Dateiversionen", preview.fileVersions)
                ).forEachIndexed { index, (icon, label, count) ->
                    if (index > 0) Ui2RowDivider()
                    Ui2ListRow(label, icon = icon, tone = if (index == 0) Ui2Tone.Info else Ui2Tone.Success,
                        trailing = { Text(count.toString(), style = MaterialTheme.typography.titleSmall) })
                }
            }
            var technical by remember(preview.backupId) { mutableStateOf(false) }
            TextButton(onClick = { technical = !technical }) { Text("Technische Details") }
            if (technical) Ui2Card {
                BackupNote("App-Version ${preview.archiveInfo.appVersionName} · ${preview.rowCounts.values.sum()} Datensätze")
                BackupNote("${android.text.format.Formatter.formatFileSize(context, preview.originalBytes)} Originaldaten")
                preview.missing.forEach { BackupNote(it) }
            }
        }, right = {
            if (preview.missing.isNotEmpty()) BackupBadge("Fehlende Originale können nicht wiederhergestellt werden.", warning = true)
            BackupBadge("Deine aktuellen Daten werden ersetzt. Vorher sichert ImmoPilot den jetzigen Stand.", warning = true)
            BackupBadge(if (preview.credentialProviders.isEmpty()) "Keine persönlichen API-Schlüssel enthalten."
                else "Persönliche API-Schlüssel enthalten: ${preview.credentialProviders.joinToString { it.name }}")
            BackupNote("Die Prüfung hat noch keine Daten verändert.")
            Ui2PrimaryButton("Weiter zur Bestätigung", { includeCredentials = false; confirmation = true },
                Modifier.fillMaxWidth().testTag("offline_restore_replace"))
            Ui2SecondaryButton("Abbrechen", onClose, Modifier.fillMaxWidth().testTag("offline_restore_preview_close"))
        })
    }
    if (confirmation) AlertDialog(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface,onDismissRequest = { confirmation = false },
        modifier = Modifier.testTag("offline_restore_replace_confirmation"),
        title = { Text("Aktuellen Bestand ersetzen?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview.missing.isNotEmpty()) Text("Achtung! Der unvollständige Bestand ersetzt die aktuellen Daten. Fehlende Originale bleiben unzugänglich.")
            else Text("ImmoPilot ersetzt deine aktuellen Daten durch die gewählte Sicherung.")
            Text("Vorher wird dein jetziger Datenbestand lokal gesichert.")
            Text("Die automatische Drive-Synchronisierung bleibt danach aus.")
            if (preview.credentialProviders.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().testTag("offline_restore_include_credentials")
                    .toggleable(includeCredentials, role = Role.Switch, onValueChange = { includeCredentials = it }),
                    verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Switch(checked = includeCredentials, onCheckedChange = null)
                    Text("Enthaltene persönliche API-Schlüssel ebenfalls übernehmen")
                }
            }
        } },
        confirmButton = { Button(onClick = { if (onRestore(includeCredentials)) confirmation = false },
            modifier = Modifier.testTag("offline_restore_replace_confirm")) { Text("Bestand ersetzen") } },
        dismissButton = { TextButton(onClick = { confirmation = false }, modifier = Modifier.testTag("offline_restore_replace_cancel")) { Text("Abbrechen") } })
}
