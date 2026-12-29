package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.api.AiProviderState
import com.example.api.ReceiptAnalysisProvider

// Bausteine der Einstellungen und die Schlüsselseiten. Der Schlüsselspeicher gehört zur App, weil auch Google Routes und die Sicherung ihn brauchen.

internal enum class SettingsProvider(val title: String, val subtitle: String) {
    OPENAI("OpenAI", "Beleganalyse und Dokumentenprüfung"),
    GEMINI("Gemini", "Dokumenten- und Beleganalyse"),
    CLAUDE("Claude", "Beleganalyse und Dokumentenprüfung"),
    GROK("Grok", "Beleganalyse und Dokumentenprüfung"),
    ROUTES("Google Routes", "Automatische Entfernungsberechnung");

    fun configured(state: AiProviderState) = when (this) {
        OPENAI -> state.hasOpenAiKey
        GEMINI -> state.hasGeminiKey
        CLAUDE -> state.hasClaudeKey
        GROK -> state.hasGrokKey
        ROUTES -> state.hasGoogleRoutesKey
    }
    val icon: ImageVector get() = if (this == ROUTES) Icons.Outlined.Route else Icons.Outlined.AutoAwesome
    val tone: Ui2Tone get() = when (this) {
        OPENAI -> Ui2Tone.Success
        GEMINI -> Ui2Tone.Ai
        CLAUDE -> Ui2Tone.Warning
        GROK -> Ui2Tone.Neutral
        ROUTES -> Ui2Tone.Info
    }
    val description: String get() = when (this) {
        OPENAI, GEMINI, CLAUDE, GROK -> "Analysiert Dokumente und erstellt Vorschläge, z. B. für Belege, Kosten und Kategorien."
        ROUTES -> "Berechnet Straßenentfernungen für dein Fahrtenbuch."
    }
    val analysisProvider: ReceiptAnalysisProvider? get() = when (this) {
        OPENAI -> ReceiptAnalysisProvider.OPENAI
        GEMINI -> ReceiptAnalysisProvider.GEMINI
        CLAUDE -> ReceiptAnalysisProvider.CLAUDE
        GROK -> ReceiptAnalysisProvider.GROK
        ROUTES -> null
    }
}

@Composable
internal fun SettingsRow(title: String, subtitle: String, icon: ImageVector, tone: Ui2Tone, tag: String, configured: Boolean? = null, onClick: () -> Unit) {
    // Bei großer Schrift nähme das Etikett dem Titel den Platz; der Stand steht dann in der Zeile darunter.
    val narrow = configured != null && LocalConfiguration.current.screenWidthDp < 320 * LocalDensity.current.fontScale
    Ui2ListRow(title, Modifier.testTag("settings_row_$tag"), if (narrow) "$subtitle · ${keyStatusText(configured == true)}" else subtitle,
        icon, tone, onClick = onClick, trailing = if (configured == null || narrow) null else ({ KeyStatus(configured) }))
}

private fun keyStatusText(configured: Boolean) = if (configured) "Eingerichtet" else "Nicht eingerichtet"

@Composable internal fun KeyStatus(configured: Boolean) =
    Ui2Badge(keyStatusText(configured), if (configured) Ui2Tone.Success else Ui2Tone.Neutral)

@Composable internal fun SettingsInfo(title: String, text: String) = Ui2Section(title) { SettingsNote(text) }

@Composable internal fun SettingsNote(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable internal fun SettingsError(text: String, tag: String = "settings_error") =
    Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

/** Ein Dienst mit seinem Schlüssel. Was nur für die KI gilt, ergänzt das KI-Modul über [inCard], [belowCard] und [right]. */
@Composable
internal fun ProviderSettingsPage(viewModel: ReceiptViewModel, state: AiProviderState, provider: SettingsProvider, onBack: () -> Unit, onEditKey: () -> Unit,
    usage: String, inCard: @Composable ColumnScope.() -> Unit = {}, belowCard: @Composable ColumnScope.() -> Unit = {}, right: @Composable ColumnScope.() -> Unit = {}) {
    var confirmRemove by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val configured = provider.configured(state)
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false }, shape = Ui2.shape,
        title = { Text("${provider.title}-Schlüssel entfernen?") },
        text = { Text("Der gespeicherte Schlüssel wird von diesem Gerät entfernt.") },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Abbrechen") } },
        confirmButton = { TextButton(onClick = {
            try {
                when (provider) {
                    SettingsProvider.OPENAI -> viewModel.deleteOpenAiKey()
                    SettingsProvider.GEMINI -> viewModel.deleteGeminiKey()
                    SettingsProvider.CLAUDE -> viewModel.deleteClaudeKey()
                    SettingsProvider.GROK -> viewModel.deleteGrokKey()
                    SettingsProvider.ROUTES -> viewModel.deleteGoogleRoutesKey()
                }
            } catch (_: Exception) { error = "Der Schlüssel konnte auf diesem Gerät nicht entfernt werden." }
            confirmRemove = false
        }, modifier = Modifier.testTag("confirm_remove_key"), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Entfernen") } }
    )
    SettingsPage(provider.title, provider.subtitle, onBack, "provider", left = {
        Ui2Card {
            Ui2ListRow(provider.title, subtitle = provider.description, icon = provider.icon, tone = provider.tone)
            KeyStatus(configured)
            inCard()
            Ui2RowDivider()
            Text("API-Schlüssel", style = MaterialTheme.typography.titleSmall)
            Text(if (configured) "••••••••••••••••" else "Nicht eingerichtet", Modifier.testTag("provider_key_mask"), style = MaterialTheme.typography.bodyLarge)
            SettingsNote(if (configured) "Verschlüsselt auf diesem Gerät gespeichert" else "Du kannst einen Schlüssel auf diesem Gerät hinterlegen.")
            if (configured) Ui2SecondaryButton("Schlüssel ändern", onEditKey, Modifier.fillMaxWidth().testTag("edit_provider_key"), icon = Icons.Outlined.Edit)
            else Ui2PrimaryButton("Jetzt einrichten", onEditKey, Modifier.fillMaxWidth().testTag("edit_provider_key"), icon = Icons.Outlined.Key)
            if (configured) TextButton({ confirmRemove = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("remove_provider_key"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text("Schlüssel entfernen", style = MaterialTheme.typography.labelLarge)
            }
        }
        belowCard()
        error?.let { SettingsError(it) }
    }, right = {
        right()
        SettingsInfo("Sicherheitshinweis", "API-Schlüssel werden lokal mit Android Keystore verschlüsselt gespeichert und nicht im App-Backup oder in Exporten abgelegt.")
        SettingsInfo("Verwendung", usage)
    })
}

@Composable
internal fun ProviderKeyEditor(viewModel: ReceiptViewModel, state: AiProviderState, provider: SettingsProvider, onBack: () -> Unit) {
    var input by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { input = "" } }
    var privateDeviceConfirmed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val activeConfigured = state.configured(state.provider)
    val saveProvider = if (activeConfigured) state.provider else provider.analysisProvider ?: state.provider
    SettingsPage("${provider.title}-Schlüssel", "Sicher auf diesem Gerät hinterlegen", onBack, "key", left = {
        Ui2Section("API-Schlüssel") {
            OutlinedTextField(input, { input = it.trim() }, label = { Text("Neuer API-Schlüssel") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("provider_api_key_input"), shape = Ui2.controlShape)
            SettingsNote("Der vorhandene Schlüssel wird nicht angezeigt. Ein neuer Schlüssel ersetzt ihn erst nach dem Speichern.")
            if (provider.analysisProvider != null) {
                SettingsNote(if (activeConfigured) "Der aktive KI-Anbieter und das OpenAI-Modell bleiben erhalten. Den Anbieter wechselst du in der Anbieterauswahl." else "Beim ersten Einrichten wird ${provider.title} für neue KI-Analysen ausgewählt. Das OpenAI-Modell bleibt erhalten.")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(privateDeviceConfirmed, { privateDeviceConfirmed = it }, modifier = Modifier.testTag("private_device_confirmation"))
                Text("Ich verwende diese APK nur privat und veröffentliche den Schlüssel nicht.", style = MaterialTheme.typography.bodyMedium)
            }
            error?.let { SettingsError(it, "settings_save_error") }
            Ui2PrimaryButton("Speichern", onClick = {
                val result = viewModel.saveAiProviderSettings(saveProvider, state.openAiModel,
                    if (provider == SettingsProvider.OPENAI) input else "",
                    if (provider == SettingsProvider.GEMINI) input else "",
                    if (provider == SettingsProvider.ROUTES) input else "",
                    if (provider == SettingsProvider.CLAUDE) input else "",
                    if (provider == SettingsProvider.GROK) input else "")
                if (result == null) { input = ""; onBack() } else error = result
            }, enabled = privateDeviceConfirmed && input.isNotBlank(), modifier = Modifier.fillMaxWidth().testTag("save_provider_key"))
            TextButton(onClick = { input = ""; onBack() }, modifier = Modifier.fillMaxWidth()) { Text("Abbrechen") }
        }
    })
}
