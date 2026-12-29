package com.example.ki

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
import com.example.ui.*

private val kiAnbieter = SettingsProvider.entries.filter { it.analysisProvider != null }

internal fun kiKurzstand(state: AiProviderState) = when {
    !state.aiEnabled -> "Ausgeschaltet"
    !state.ready -> "Noch keine KI eingerichtet"
    state.provider == ReceiptAnalysisProvider.OPENAI -> "Aktiv: OpenAI · ${state.openAiModel}"
    else -> "Aktiv: Gemini"
}

/** „KI-Einstellungen“ nach Vorlage: alles zur KI an einem Ort. Gezeigt wird nur, was es schon gibt. */
@Composable
internal fun KiSettingsScreen(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val state by viewModel.aiProviderState.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("ki") }
    var providerName by rememberSaveable { mutableStateOf(SettingsProvider.OPENAI.name) }
    var providerReturn by rememberSaveable { mutableStateOf("keys") }
    var selectionReturn by rememberSaveable { mutableStateOf("ki") }
    val provider = SettingsProvider.valueOf(providerName)
    val back = {
        when (page) {
            "ki" -> onBack()
            "provider" -> page = providerReturn
            "selection" -> page = selectionReturn
            "key", "model" -> page = "provider"
            else -> page = "ki"
        }
    }
    BackHandler(onBack = back)
    fun openProvider(value: SettingsProvider, origin: String) { providerName = value.name; providerReturn = origin; page = "provider" }
    // Eingaben werden absichtlich nicht gemerkt und beim Verlassen der Seite verworfen.
    key(page, providerName) {
        when (page) {
            "ki" -> KiOverview(state, back, viewModel::setAiEnabled) { if (it == "selection") selectionReturn = "ki"; page = it }
            "keys" -> SettingsPage("API-Schlüssel", "Werden verschlüsselt auf diesem Gerät gespeichert", back, "keys", left = {
                Ui2Section("KI-Anbieter") {
                    kiAnbieter.forEachIndexed { index, it ->
                        if (index > 0) Ui2RowDivider()
                        SettingsRow(it.title, if (it == SettingsProvider.OPENAI) "Beleganalyse · Modell ${state.openAiModel}" else it.subtitle,
                            it.icon, it.tone, it.name, configured = it.configured(state)) { openProvider(it, "keys") }
                    }
                }
            })
            "provider" -> ProviderSettingsPage(viewModel, state, provider, back, onEditKey = { page = "key" },
                usage = "Beleganalyse · Dokumenten-Analyse\nAktiver Anbieter: ${if (state.provider == ReceiptAnalysisProvider.OPENAI) "OpenAI" else "Gemini"}",
                inCard = {
                    if (provider == SettingsProvider.OPENAI) {
                        Ui2RowDivider()
                        SettingsRow("Aktives Modell", state.openAiModel, Icons.Outlined.Tune, Ui2Tone.Info, "model") { page = "model" }
                    }
                },
                belowCard = {
                    Ui2Notice("Aktive KI wählen", Ui2Tone.Success, Icons.Outlined.CheckCircle, "open_provider_selection") {
                        // Aus der Auswahl geöffnet: zurück dorthin statt im Kreis.
                        if (providerReturn == "selection") page = "selection" else { selectionReturn = "provider"; page = "selection" }
                    }
                }, right = { ProcessingSteps() })
            "key" -> ProviderKeyEditor(viewModel, state, provider, back)
            "model" -> OpenAiModelEditor(viewModel, state, back)
            "selection" -> AnalysisProviderSelection(viewModel, state, { openProvider(it, "selection") }, back)
        }
    }
}

@Composable
private fun KiOverview(state: AiProviderState, onBack: () -> Unit, onEnabled: (Boolean) -> Unit, onPage: (String) -> Unit) =
    SettingsPage("KI-Einstellungen", "Alles zur KI an einem Ort", onBack, "ki", left = {
        Ui2Card {
            Ui2ListRow("KI verwenden", Modifier.testTag("ai_enabled").toggleable(state.aiEnabled, role = Role.Switch, onValueChange = onEnabled),
                if (state.aiEnabled) "Für KI-Funktionen und neue Dokumente in der Dokumentenakte" else "Aus: Die App läuft vollständig ohne KI weiter",
                Icons.Outlined.AutoAwesome, Ui2Tone.Ai, trailing = { Switch(state.aiEnabled, null) })
        }
        Ui2Section("Welche KI") {
            SettingsRow("KI auswählen und hinzufügen", kiKurzstand(state), Icons.Outlined.Tune, Ui2Tone.Success, "selection") { onPage("selection") }
            Ui2RowDivider()
            SettingsRow("API-Schlüssel", kiAnbieter.filter { it.configured(state) }.joinToString { it.title }.ifBlank { "Keiner" } + " hinterlegt",
                Icons.Outlined.Key, Ui2Tone.Warning, "keys") { onPage("keys") }
        }
    }, right = {
        SettingsInfo("Datenschutz der KI", "Bei einer KI-Funktion werden die dafür nötigen Inhalte an den gewählten Anbieter übertragen, zum Beispiel das Belegbild und gelernte Aussteller. Neue Dokumente in der Dokumentenakte werden beim Import automatisch analysiert; sonst wird nur gesendet, wenn du eine KI-Funktion antippst. Ist die KI aus, wird nichts gesendet.")
        Ui2Notice("Das Gehirn gehört der App und hat eine eigene Seite. Es arbeitet auch ohne KI.", Ui2Tone.Ai, Icons.Outlined.Psychology, "ki_brain_hint")
    })

/** Ablauf einer Analyse nach Vorlage; bei schmaler Breite oder großer Schrift untereinander. */
@Composable
private fun ProcessingSteps() = Ui2Section("So läuft die Verarbeitung ab", Modifier.testTag("provider_steps")) {
    val steps = listOf(Triple("Dokument", Icons.Outlined.Description, Ui2Tone.Success),
        Triple("Gewählter Anbieter", Icons.Outlined.AutoAwesome, Ui2Tone.Ai), Triple("Prüfvorschlag", Icons.Outlined.Checklist, Ui2Tone.Success))
    BoxWithConstraints {
        if (maxWidth.value >= 280f * LocalDensity.current.fontScale) Row(verticalAlignment = Alignment.Top) {
            steps.forEachIndexed { index, (label, icon, tone) ->
                if (index > 0) Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.padding(top = 10.dp).size(20.dp), tint = Ui2Tone.Success.colors.content)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(Modifier.size(40.dp), shape = Ui2.iconShape, color = tone.colors.container, contentColor = tone.colors.content) {
                        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(20.dp)) }
                    }
                    Text(label, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
            }
        } else Column { steps.forEach { (label, icon, tone) -> Ui2ListRow(label, icon = icon, tone = tone) } }
    }
    Ui2Notice("Angaben vor Übernahme prüfen.", Ui2Tone.Success, Icons.Outlined.Info, "provider_check_hint")
}

@Composable
private fun OpenAiModelEditor(viewModel: ReceiptViewModel, state: AiProviderState, onBack: () -> Unit) {
    var model by remember { mutableStateOf(state.openAiModel) }
    var error by remember { mutableStateOf<String?>(null) }
    SettingsPage("OpenAI-Modell", "Vorhandene Modellkonfiguration", onBack, "model", left = {
        Ui2Section("Aktives Modell") {
            OutlinedTextField(model, { model = it.trim() }, label = { Text("OpenAI-Modell") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("openai_model_input"), shape = Ui2.controlShape)
            SettingsNote("Ein leeres Feld verwendet das bisherige Standardmodell. Die Verfügbarkeit hängt von deinem OpenAI-Konto ab.")
            error?.let { SettingsError(it) }
            Ui2PrimaryButton("Speichern", onClick = {
                val result = viewModel.saveAiProviderSettings(state.provider, model, "", "")
                if (result == null) onBack() else error = result
            }, modifier = Modifier.fillMaxWidth().testTag("save_openai_model"))
        }
    })
}

/** „KI auswählen“ nach Vorlage: oben die eingerichteten KIs, weitere klappen darunter auf. */
@Composable
private fun AnalysisProviderSelection(viewModel: ReceiptViewModel, state: AiProviderState, onSetUp: (SettingsProvider) -> Unit, onBack: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val (ready, missing) = kiAnbieter.partition { it.configured(state) }
    SettingsPage("KI auswählen", "Es erscheinen nur eingerichtete KIs", onBack, "selection", left = {
        Ui2Section("Aktive KI") {
            if (ready.isEmpty()) SettingsNote("Noch keine KI eingerichtet.")
            else Column(Modifier.selectableGroup()) {
                ready.forEachIndexed { index, provider ->
                    if (index > 0) Ui2RowDivider()
                    val selected = state.provider == provider.analysisProvider
                    Ui2ListRow(provider.title, Modifier.testTag("select_${provider.name}").selectable(selected, role = Role.RadioButton) {
                        error = viewModel.saveAiProviderSettings(provider.analysisProvider!!, state.openAiModel, "", "")
                    }, if (provider == SettingsProvider.OPENAI) "Cloud · Modell ${state.openAiModel}" else "Cloud · Schlüssel hinterlegt",
                        provider.icon, provider.tone, trailing = { RadioButton(selected, null) })
                }
            }
            error?.let { SettingsError(it) }
        }
        if (missing.isNotEmpty()) Ui2Card {
            Ui2ListRow("KI hinzufügen", Modifier.testTag("add_ki").semantics { stateDescription = if (adding) "aufgeklappt" else "zugeklappt" },
                missing.joinToString { it.title }, Icons.Outlined.Add, Ui2Tone.Info, onClick = { adding = !adding },
                trailing = { Icon(if (adding) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null) })
            if (adding) missing.forEach { provider ->
                Ui2RowDivider()
                SettingsRow(provider.title, "API-Schlüssel nötig", provider.icon, provider.tone, "add_${provider.name}") { onSetUp(provider) }
            }
        }
        Ui2Notice("Das Gehirn gehört der App. Beim Wechsel der KI bleibt alles Gelernte erhalten.", Ui2Tone.Ai, Icons.Outlined.Psychology, "ki_brain_hint")
    })
}
