package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.einstellungen.AppZuruecksetzen
import com.example.app.einstellungen.ZuruecksetzenErgebnis
import kotlinx.coroutines.launch

/** „App zurücksetzen“: erst zeigen, was verloren geht und was bleibt, dann das Bestätigungswort verlangen. */
@Composable
internal fun AppResetPage(viewModel: ReceiptViewModel, onOpenBackup: () -> Unit, onBack: () -> Unit) {
    val backup by remember(viewModel) { viewModel.offlineBackupControllerForUi() }.state.collectAsStateWithLifecycle()
    // Bewusst nicht gespeichert: Nach dem Verlassen der Seite muss neu bestätigt werden.
    var input by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    BackHandler(enabled = running) {}
    SettingsPage("App zurücksetzen", "Zurück auf den Stand nach der Installation", { if (!running) onBack() }, "reset", left = {
        Ui2Section("Das wird gelöscht") {
            ResetText("Belege und Dokumente mit ihren Bildern, Immobilien, Mieter, Bankbuchungen, Darlehen, Fahrten, Aufgaben und das Gedächtnis mit Regeln und Notizen – auch Beispieldaten.")
            Ui2RowDivider()
            ResetText("Alle Einstellungen, API-Schlüssel und die Verbindung zu Google Drive.")
        }
        Ui2Section("Das bleibt erhalten") {
            ResetText("Dateien in deinem Sicherungsordner und in Google Drive. Zum Wiederherstellen einer Vollsicherung brauchst du ihr Passwort.")
        }
    }, right = {
        Ui2Section("Vorher sichern") {
            val success = backup.history?.lastFullSuccess
            when {
                !backup.loaded -> ResetText("Sicherungsstand wird geprüft …")
                success == null -> Ui2Notice("Noch keine Vollsicherung vorhanden", Ui2Tone.Warning, Icons.Outlined.Info, "reset_backup_state")
                else -> Ui2Notice("Letzte Vollsicherung: ${backupMoment(success.timeMillis)}", Ui2Tone.Success, Icons.Outlined.CheckCircle, "reset_backup_state")
            }
            Ui2SecondaryButton("Zur Sicherung", onOpenBackup, Modifier.fillMaxWidth().testTag("reset_open_backup"), enabled = !running, icon = Icons.Outlined.Backup)
        }
        Ui2Section("Zurücksetzen bestätigen") {
            ResetText("Das lässt sich nicht rückgängig machen. Die App schließt sich danach und ist beim nächsten Öffnen leer.")
            OutlinedTextField(input, { input = it; error = null }, Modifier.fillMaxWidth().testTag("reset_confirm_input"), enabled = !running,
                label = { Text("„${AppZuruecksetzen.BESTAETIGUNG}“ eintippen") }, singleLine = true, shape = Ui2.controlShape,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
            error?.let { Text(it, Modifier.testTag("reset_error"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            Button({
                running = true; error = null
                scope.launch {
                    error = when (viewModel.appZuruecksetzen(input)) {
                        ZuruecksetzenErgebnis.GESTARTET -> return@launch // Android beendet die App.
                        ZuruecksetzenErgebnis.NICHT_BESTAETIGT -> "Bitte „${AppZuruecksetzen.BESTAETIGUNG}“ eintippen."
                        ZuruecksetzenErgebnis.BESCHAEFTIGT -> "Es wird gerade gespeichert oder gesichert. Bitte kurz warten und erneut versuchen."
                        ZuruecksetzenErgebnis.FEHLGESCHLAGEN -> "Android hat das Zurücksetzen abgelehnt. Es wurde nichts gelöscht."
                    }
                    running = false
                }
            }, Modifier.fillMaxWidth().heightIn(min = Ui2.buttonHeight).testTag("reset_confirm"),
                enabled = !running && AppZuruecksetzen.bestaetigt(input), shape = Ui2.controlShape,
                colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) {
                Icon(Icons.Outlined.DeleteForever, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (running) "Wird zurückgesetzt …" else "App zurücksetzen", style = MaterialTheme.typography.labelLarge)
            }
        }
    })
}

@Composable
private fun ResetText(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
