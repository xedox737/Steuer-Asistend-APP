package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import com.example.R
import androidx.compose.foundation.layout.fillMaxWidth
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
    if (!confirmation) Column(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("offline_restore_preview"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackupHero(if (preview.missing.isEmpty()) "Sicherung geprüft" else "Unvollständige Rettungssicherung",
            R.drawable.backup_preview, created, positive = preview.missing.isEmpty())
        BackupHeading("Enthaltene Daten")
        BackupGroup {
            listOf(
                Triple(Icons.Default.Apartment, "Immobilien", preview.rowCounts["property_metadata"] ?: 0L),
                Triple(Icons.Default.Receipt, "Belege", preview.rowCounts["receipts"] ?: 0L),
                Triple(Icons.Default.Description, "Dateiversionen", preview.fileVersions)
            ).forEachIndexed { index, (icon, label, count) ->
                if (index > 0) HorizontalDivider(color = BorderColor)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(icon, null, tint = AccentBlue)
                    Text(label, Modifier.weight(1f), color = DarkNavy)
                    Text(count.toString(), color = DarkNavy)
                }
            }
        }
        if (preview.missing.isNotEmpty()) {
            BackupBadge("Fehlende Originale können nicht wiederhergestellt werden.", warning = true)
        }
        Text(if (preview.credentialProviders.isEmpty()) "Keine persönlichen API-Schlüssel enthalten."
            else "Persönliche API-Schlüssel enthalten: ${preview.credentialProviders.joinToString { it.name }}", color = SlateGray)
        var technical by remember(preview.backupId) { mutableStateOf(false) }
        TextButton(onClick = { technical = !technical }) { Text("Technische Details") }
        if (technical) {
            Text("App-Version ${preview.archiveInfo.appVersionName} · ${preview.rowCounts.values.sum()} Datensätze")
            Text("${android.text.format.Formatter.formatFileSize(context, preview.originalBytes)} Originaldaten")
            preview.missing.forEach { Text(it) }
        }
        BackupBadge("Deine aktuellen Daten werden ersetzt. Vorher sichert ImmoPilot den jetzigen Stand.", warning = true)
        Text("Die Prüfung hat noch keine Daten verändert.", color = SlateGray)
        Button(onClick = { includeCredentials = false; confirmation = true }, modifier = Modifier.fillMaxWidth().testTag("offline_restore_replace")) {
            Text("Weiter zur Bestätigung")
        }
        TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth().testTag("offline_restore_preview_close")) { Text("Abbrechen") }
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
