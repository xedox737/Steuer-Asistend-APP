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
import androidx.compose.ui.platform.LocalContext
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
import com.example.api.LokaleKiAnschluss
import com.example.api.LokaleKiStand
import com.example.api.ReceiptAnalysisProvider
import com.example.ui.*

private val kiAnbieter = SettingsProvider.entries.filter { it.analysisProvider != null }

internal fun kiKurzstand(state: AiProviderState) = when {
    !state.aiEnabled -> "Ausgeschaltet"
    !state.ready -> "Noch keine KI eingerichtet"
    state.provider == ReceiptAnalysisProvider.OPENAI -> "Aktiv: OpenAI · ${state.openAiModel}"
    else -> "Aktiv: ${state.provider.titel}"
}

/** „KI-Einstellungen“ nach Vorlage: alles zur KI an einem Ort. Gezeigt wird nur, was es schon gibt. */
@Composable
internal fun KiSettingsScreen(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val state by viewModel.aiProviderState.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("ki") }
    var providerName by rememberSaveable { mutableStateOf(SettingsProvider.OPENAI.name) }
    var providerReturn by rememberSaveable { mutableStateOf("keys") }
    var selectionReturn by rememberSaveable { mutableStateOf("ki") }
    var localReturn by rememberSaveable { mutableStateOf("ki") }
    // Bleibt aufgeklappt, wenn man vom Einrichten zurückkommt; dort steht auch der Fortschritt des Downloads.
    var adding by rememberSaveable { mutableStateOf(false) }
    val provider = SettingsProvider.valueOf(providerName)
    val back = {
        when (page) {
            "ki" -> onBack()
            "provider" -> page = providerReturn
            "local" -> page = localReturn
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
            "ki" -> KiOverview(state, back, viewModel::setAiEnabled) {
                if (it == "selection") { selectionReturn = "ki"; adding = false }
                if (it == "local") localReturn = "ki"
                page = it
            }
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
                usage = "Beleganalyse · Dokumenten-Analyse\nAktiver Anbieter: ${state.provider.titel}",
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
            "selection" -> AnalysisProviderSelection(viewModel, state, adding, { adding = !adding }, { openProvider(it, "selection") }, { localReturn = "selection"; page = "local" }, back)
            "protocol" -> SettingsPage("Protokoll", "Was der Assistent geändert hat", back, "protocol", left = { AssistentAnschluss.modul?.Protokoll(viewModel) })
            "autonomy" -> SettingsPage("Selbstständigkeit", "KI-Einstellungen · was der Assistent allein darf", back, "autonomy",
                left = { AssistentAnschluss.modul?.Selbststaendigkeit(viewModel) }, right = { AssistentAnschluss.modul?.SelbststaendigkeitGrenzen(viewModel) })
            "local" -> LokaleKiSeite(viewModel, state, back)
        }
    }
}

@Composable
private fun KiOverview(state: AiProviderState, onBack: () -> Unit, onEnabled: (Boolean) -> Unit, onPage: (String) -> Unit) =
    SettingsPage("KI-Einstellungen", "Alles zur KI an einem Ort", onBack, "ki", left = {
        Ui2Card {
            Ui2ListRow("KI verwenden", Modifier.testTag("ai_enabled").toggleable(state.aiEnabled, role = Role.Switch, onValueChange = onEnabled),
                if (state.aiEnabled) "Nur wenn du „Mit KI prüfen“ oder eine KI-Funktion antippst" + (if (KiAnschluss.hilftBeiFragen(state)) " und bei Fragen im Assistenten" else "") else "Aus: Die App läuft vollständig ohne KI weiter",
                Icons.Outlined.AutoAwesome, Ui2Tone.Ai, trailing = { Switch(state.aiEnabled, null) })
        }
        Ui2Section("Welche KI") {
            SettingsRow("KI auswählen und hinzufügen", kiKurzstand(state), Icons.Outlined.Tune, Ui2Tone.Success, "selection") { onPage("selection") }
            Ui2RowDivider()
            SettingsRow("API-Schlüssel", kiAnbieter.filter { it.configured(state) }.joinToString { it.title }.ifBlank { "Keiner" } + " hinterlegt",
                Icons.Outlined.Key, Ui2Tone.Warning, "keys") { onPage("keys") }
            if (state.localReady) {
                Ui2RowDivider()
                SettingsRow("Lokale KI", "Modell geladen · arbeitet ohne Internet", Icons.Outlined.PhoneAndroid, Ui2Tone.Success, "local") { onPage("local") }
            }
        }
        if (AssistentAnschluss.vorhanden) Ui2Section("Kontrolle") {
            SettingsRow("Selbstständigkeit", "Je Aufgabe: aus, vorschlagen oder selbst erledigen", Icons.Outlined.Tune, Ui2Tone.Ai, "autonomy") { onPage("autonomy") }
            Ui2RowDivider()
            SettingsRow("Protokoll", "Änderungen des Assistenten ansehen und zurücknehmen", Icons.Outlined.History, Ui2Tone.Info, "protocol") { onPage("protocol") }
        }
    }, right = {
        SettingsInfo("Datenschutz der KI", "Bei einer KI-Funktion werden die dafür nötigen Inhalte an den gewählten Anbieter übertragen, zum Beispiel das Belegbild und gelernte Aussteller. Ohne Antippen wird nichts gesendet." +
            (if (AssistentAnschluss.vorhanden) " Fragen aus dem Assistenten siehst du vorher genau so, wie sie gesendet werden; bekannte Namen, Adressen und Kontonummern sind durch Platzhalter ersetzt." else "") +
            if (state.localReady) " Die lokale KI sendet nichts, sie rechnet nur auf diesem Gerät." else "")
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
private fun AnalysisProviderSelection(viewModel: ReceiptViewModel, state: AiProviderState, adding: Boolean, onAdding: () -> Unit, onSetUp: (SettingsProvider) -> Unit, onLocal: () -> Unit, onBack: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    val (ready, missing) = kiAnbieter.partition { it.configured(state) }
    val lokal = LokaleKiAnschluss.modul
    SettingsPage("KI auswählen", "Es erscheinen nur eingerichtete KIs", onBack, "selection", left = {
        Ui2Section("Aktive KI") {
            if (ready.isEmpty() && !state.localReady) SettingsNote("Noch keine KI eingerichtet.")
            else Column(Modifier.selectableGroup()) {
                ready.forEachIndexed { index, provider ->
                    if (index > 0) Ui2RowDivider()
                    val selected = state.provider == provider.analysisProvider
                    Ui2ListRow(provider.title, Modifier.testTag("select_${provider.name}").selectable(selected, role = Role.RadioButton) {
                        error = viewModel.saveAiProviderSettings(provider.analysisProvider!!, state.openAiModel, "", "")
                    }, if (provider == SettingsProvider.OPENAI) "Cloud · Modell ${state.openAiModel}" else "Cloud · Schlüssel hinterlegt",
                        provider.icon, provider.tone, trailing = { RadioButton(selected, null) })
                }
                if (state.localReady) {
                    if (ready.isNotEmpty()) Ui2RowDivider()
                    val selected = state.provider == ReceiptAnalysisProvider.LOKAL
                    Ui2ListRow("Lokale KI", Modifier.testTag("select_LOKAL").selectable(selected, role = Role.RadioButton) {
                        error = viewModel.saveAiProviderSettings(ReceiptAnalysisProvider.LOKAL, state.openAiModel, "", "")
                    }, "Auf diesem Gerät · ohne Internet", Icons.Outlined.PhoneAndroid, Ui2Tone.Success, trailing = { RadioButton(selected, null) })
                }
            }
            error?.let { SettingsError(it) }
        }
        val lokalFehlt = lokal != null && !state.localReady
        if (missing.isNotEmpty() || lokalFehlt) Ui2Card {
            Ui2ListRow("KI hinzufügen", Modifier.testTag("add_ki").semantics { stateDescription = if (adding) "aufgeklappt" else "zugeklappt" },
                (listOfNotNull("Lokale KI".takeIf { lokalFehlt }) + missing.map { it.title }).joinToString(), Icons.Outlined.Add, Ui2Tone.Info, onClick = onAdding,
                trailing = { Icon(if (adding) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null) })
            if (adding && lokal != null && lokalFehlt) {
                val stand by lokal.stand(LocalContext.current).collectAsStateWithLifecycle()
                Ui2RowDivider()
                SettingsRow("Lokale KI", when (val s = stand) {
                    is LokaleKiStand.Laedt -> "Wird geladen · ${s.geladen * 100 / s.gesamt} %"
                    is LokaleKiStand.WartetAufWlan -> "Wartet auf WLAN"
                    LokaleKiStand.WirdGeprueft -> "Wird geprüft"
                    is LokaleKiStand.NichtMoeglich -> "Auf diesem Gerät nicht möglich"
                    else -> "Ohne Schlüssel · ${gigabyte(lokal.downloadGroesse)} Download"
                }, Icons.Outlined.PhoneAndroid, Ui2Tone.Success, "add_LOKAL", onClick = onLocal)
            }
            if (adding) missing.forEach { provider ->
                Ui2RowDivider()
                SettingsRow(provider.title, "API-Schlüssel nötig", provider.icon, provider.tone, "add_${provider.name}") { onSetUp(provider) }
            }
        }
        Ui2Notice("Das Gedächtnis gehört der App. Beim Wechsel der KI bleibt alles Gelernte erhalten.", Ui2Tone.Ai, Icons.Outlined.Psychology, "ki_brain_hint")
    })
}

private fun gigabyte(bytes: Long) = String.format(java.util.Locale.GERMANY, "%.1f GB", bytes / 1e9)

/** Modell der lokalen KI laden, Fortschritt sehen und wieder löschen. */
@Composable
private fun LokaleKiSeite(viewModel: ReceiptViewModel, state: AiProviderState, onBack: () -> Unit) {
    val modul = LokaleKiAnschluss.modul ?: return LaunchedEffect(Unit) { onBack() }
    val context = LocalContext.current
    val stand by modul.stand(context).collectAsStateWithLifecycle()
    val groesse = gigabyte(modul.downloadGroesse)
    var loeschen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (loeschen) AlertDialog(
        onDismissRequest = { loeschen = false }, shape = Ui2.shape,
        title = { Text("Lokale KI löschen?") },
        text = { Text("Das gibt $groesse Speicher frei. Belege, Dokumente und Gelerntes bleiben erhalten. Du kannst das Modell jederzeit wieder laden.") },
        dismissButton = { TextButton({ loeschen = false }) { Text("Abbrechen") } },
        confirmButton = { TextButton({ loeschen = false; modul.entfernen(context) }, Modifier.testTag("confirm_local_delete"),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Löschen") } }
    )
    SettingsPage("Lokale KI", "Arbeitet nur auf diesem Gerät", onBack, "local", left = {
        Ui2Card {
            Ui2ListRow("Gemma 4 E2B", Modifier.testTag("local_state").semantics(mergeDescendants = true) {}, when (val s = stand) {
                LokaleKiStand.Bereit -> "Geladen und einsatzbereit"
                is LokaleKiStand.Laedt -> "${gigabyte(s.geladen)} von $groesse geladen"
                is LokaleKiStand.WartetAufWlan -> "Wartet auf WLAN" + if (s.geladen > 0) " · ${gigabyte(s.geladen)} geladen" else ""
                LokaleKiStand.WirdGeprueft -> "Fast fertig, die Datei wird geprüft"
                is LokaleKiStand.NichtGeladen -> if (s.geladen > 0) "${gigabyte(s.geladen)} von $groesse geladen" else "Noch nicht geladen"
                is LokaleKiStand.NichtMoeglich -> s.grund
            }, Icons.Outlined.PhoneAndroid, Ui2Tone.Success)
            when (val s = stand) {
                is LokaleKiStand.Laedt -> LinearProgressIndicator({ s.geladen.toFloat() / s.gesamt }, Modifier.fillMaxWidth().testTag("local_progress"))
                LokaleKiStand.WirdGeprueft -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is LokaleKiStand.NichtGeladen -> {
                    s.fehler?.let { SettingsError(it) }
                    Ui2PrimaryButton(if (s.geladen > 0) "Weiter laden" else "Modell laden ($groesse)", {
                        // Ist noch keine andere KI eingerichtet, gilt gleich die lokale. Sonst wählst du sie selbst.
                        if (!state.configured(state.provider)) error = viewModel.saveAiProviderSettings(ReceiptAnalysisProvider.LOKAL, state.openAiModel, "", "")
                        modul.laden(context)
                    }, Modifier.fillMaxWidth().testTag("local_load"), icon = Icons.Outlined.Download)
                }
                else -> {}
            }
            if (stand is LokaleKiStand.Laedt || stand is LokaleKiStand.WartetAufWlan)
                Ui2SecondaryButton("Download abbrechen", { modul.entfernen(context) }, Modifier.fillMaxWidth().testTag("local_cancel"))
            if (stand == LokaleKiStand.Bereit) TextButton({ loeschen = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("local_delete"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Modell löschen", style = MaterialTheme.typography.labelLarge) }
            error?.let { SettingsError(it) }
        }
        if (stand is LokaleKiStand.Laedt || stand is LokaleKiStand.WartetAufWlan)
            Ui2Notice("Du kannst die App verlassen. Der Download läuft im WLAN weiter.", Ui2Tone.Info, Icons.Outlined.Info, "local_background_hint")
        if (stand == LokaleKiStand.Bereit && state.provider != ReceiptAnalysisProvider.LOKAL)
            Ui2SecondaryButton("Lokale KI verwenden", { error = viewModel.saveAiProviderSettings(ReceiptAnalysisProvider.LOKAL, state.openAiModel, "", "") },
                Modifier.fillMaxWidth().testTag("local_use"))
    }, right = {
        SettingsInfo("Was sie kann", "Sie liest den erkannten Text von Belegen und Dokumenten und schlägt Aussteller, Betrag, Kategorie und Positionen vor. Du prüfst jeden Vorschlag vor dem Speichern." +
            if (AssistentAnschluss.vorhanden) " Im Assistenten hilft sie, frei formulierte Fragen zu verstehen; gesucht und gerechnet wird in der App." else "")
        SettingsInfo("Gut zu wissen", "Der Download läuft nur über WLAN. Beim ersten Start braucht sie etwa 1 GB zusätzlichen Speicher. Ein Beleg kann bis zu einer Minute dauern. Bei langen Verträgen und undeutlichen Fotos sind Cloud-KIs genauer.")
        SettingsInfo("Datenschutz", "Belege und Dokumente bleiben auf dem Gerät. Nur für den Download wird eine Verbindung zu Hugging Face aufgebaut, dabei werden keine Daten aus der App gesendet.")
    })
}
