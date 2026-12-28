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
import com.example.app.darstellung.Farbschema
import com.example.app.darstellung.Vorschaugroesse
import com.example.data.PropertyMetadata
import kotlin.math.roundToInt

internal enum class SettingsProvider(val title: String, val subtitle: String) {
    OPENAI("OpenAI", "Beleganalyse und Dokumentenprüfung"),
    GEMINI("Gemini", "Dokumenten- und Beleganalyse"),
    ROUTES("Google Routes", "Automatische Entfernungsberechnung");

    fun configured(state: AiProviderState) = when (this) {
        OPENAI -> state.hasOpenAiKey
        GEMINI -> state.hasGeminiKey
        ROUTES -> state.hasGoogleRoutesKey
    }
    val icon: ImageVector get() = if (this == ROUTES) Icons.Outlined.Route else Icons.Outlined.AutoAwesome
    val tone: Ui2Tone get() = when (this) {
        OPENAI -> Ui2Tone.Success
        GEMINI -> Ui2Tone.Ai
        ROUTES -> Ui2Tone.Info
    }
    val description: String get() = when (this) {
        OPENAI, GEMINI -> "Analysiert Dokumente und erstellt Vorschläge, z. B. für Belege, Kosten und Kategorien."
        ROUTES -> "Berechnet Straßenentfernungen für dein Fahrtenbuch."
    }
    val analysisProvider: ReceiptAnalysisProvider? get() = when (this) {
        OPENAI -> ReceiptAnalysisProvider.OPENAI
        GEMINI -> ReceiptAnalysisProvider.GEMINI
        ROUTES -> null
    }
}

/** Lives inside the existing global scaffold; only local settings navigation is owned here. */
@Composable
internal fun AppSettingsScreen(viewModel: ReceiptViewModel, onBack: () -> Unit, onOpenBackup: () -> Unit) {
    val state by viewModel.aiProviderState.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("overview") }
    var providerName by rememberSaveable { mutableStateOf(SettingsProvider.OPENAI.name) }
    var providerReturn by rememberSaveable { mutableStateOf("overview") }
    var selectionReturn by rememberSaveable { mutableStateOf("overview") }
    val display by viewModel.darstellung.collectAsStateWithLifecycle()
    val provider = SettingsProvider.valueOf(providerName)
    val back = {
        when (page) {
            "overview" -> onBack()
            "provider" -> page = providerReturn
            "selection" -> page = selectionReturn
            "key", "model" -> page = "provider"
            "recycle" -> page = "management"
            else -> page = "overview"
        }
    }
    BackHandler(onBack = back)
    fun openProvider(value: SettingsProvider, origin: String) {
        providerName = value.name
        providerReturn = origin
        page = "provider"
    }
    // Form input is deliberately not saveable and is disposed on navigation/reset.
    key(page, providerName) {
        when (page) {
            "overview" -> SettingsOverview(state, display.farbschema, onBack = back, onAiEnabled = viewModel::setAiEnabled, onProvider = { openProvider(it, "overview") }, onPage = { if (it == "selection") selectionReturn = "overview"; page = it })
            "keys" -> SettingsPage("API-Schlüssel", "Konfigurierte Anbieter auf diesem Gerät", back, "keys", left = {
                Ui2Section("Anbieter") { ProviderRows(state) { openProvider(it, "keys") } }
            })
            "provider" -> ProviderSettingsPage(viewModel, state, provider, back, onEditKey = { page = "key" }, onEditModel = { page = "model" }, onSelect = { selectionReturn = "provider"; page = "selection" })
            "key" -> ProviderKeyEditor(viewModel, state, provider, back)
            "model" -> OpenAiModelEditor(viewModel, state, back)
            "selection" -> AnalysisProviderSelection(viewModel, state, back)
            "addresses" -> SettingsAddresses(viewModel, back)
            "colors" -> ColorSchemePage(viewModel, back)
            "display" -> DisplaySettingsPage(viewModel, back)
            "management" -> DataCareScreen(viewModel, onRecycleBin = { page = "recycle" }, onBack = back)
            "recycle" -> RecycleBinScreen(viewModel, back)
            "reset" -> AppResetPage(viewModel, onOpenBackup, back)
            "privacy" -> SettingsPage("Datenschutz", "Lokale Datenhaltung und sichere Speicherung", back, "privacy", left = {
                SettingsInfo("Lokale Daten", "Belege, Immobilien und weitere App-Daten werden lokal auf diesem Gerät gespeichert. Die App ist auch ohne Cloud-Konto nutzbar.")
                SettingsInfo("KI und Routen", "Wenn du KI-Analyse oder Routenberechnung nutzt, werden die dafür benötigten Inhalte an den jeweiligen Anbieter übertragen. Prüfe vor der Nutzung, welche Daten du übermitteln möchtest.")
            }, right = {
                SettingsInfo("Sicherung", "Google Drive ist eine optionale Sicherung. API-Schlüssel werden nicht in die App-Sicherung oder Exporte aufgenommen. Die Android-System-Sicherung ist für diese App deaktiviert.")
            })
        }
    }
}

@Composable
private fun SettingsOverview(state: AiProviderState, colorScheme: Farbschema, onBack: () -> Unit, onAiEnabled: (Boolean) -> Unit, onProvider: (SettingsProvider) -> Unit, onPage: (String) -> Unit) =
    SettingsPage("App-Einstellungen", "Alles passend zu deiner Nutzung", onBack, "overview", left = {
        Ui2Section("KI & Anbieter") {
            DisplaySwitch("KI verwenden", if (state.aiEnabled) "Nur wenn du „Mit KI prüfen“ oder eine KI-Funktion antippst" else "Aus: Belege werden nur auf diesem Gerät gelesen",
                Icons.Outlined.AutoAwesome, state.aiEnabled, "ai_enabled", onAiEnabled)
            Ui2RowDivider()
            ProviderRows(state, onProvider)
            Ui2RowDivider()
            SettingsRow("Aktiver KI-Anbieter", if (state.provider == ReceiptAnalysisProvider.OPENAI) "OpenAI · ${state.openAiModel}" else "Gemini", Icons.Outlined.Tune, Ui2Tone.Info, "selection") { onPage("selection") }
        }
    }, right = {
        Ui2Section("Darstellung") {
            SettingsRow("Hell oder dunkel", colorScheme.label, Icons.Outlined.DarkMode, Ui2Tone.Info, "colors") { onPage("colors") }
            Ui2RowDivider()
            SettingsRow("Bilder & Vorschauen", "Ansicht und Größe anpassen", Icons.Outlined.Image, Ui2Tone.Success, "display") { onPage("display") }
        }
        Ui2Section("Sicherheit") {
            SettingsRow("API-Schlüssel", "Werden verschlüsselt auf diesem Gerät gespeichert", Icons.Outlined.Key, Ui2Tone.Warning, "keys") { onPage("keys") }
            Ui2RowDivider()
            SettingsRow("Datenschutz", "Lokale Datenhaltung und sichere Speicherung", Icons.Outlined.Shield, Ui2Tone.Warning, "privacy") { onPage("privacy") }
        }
        Ui2Section("Allgemein") {
            SettingsRow("Fahrtenbuch-Adressen", "Startadresse und Adresse des aktuellen Objekts", Icons.Outlined.DirectionsCar, Ui2Tone.Info, "addresses") { onPage("addresses") }
            Ui2RowDivider()
            SettingsRow("Dokumente & Datenpflege", "Originaldateien, Mieter, Papierkorb", Icons.Outlined.Folder, Ui2Tone.Info, "management") { onPage("management") }
            Ui2RowDivider()
            SettingsRow("App zurücksetzen", "Alle Daten auf diesem Gerät löschen", Icons.Outlined.DeleteForever, Ui2Tone.Danger, "app_reset") { onPage("reset") }
        }
    })

@Composable
private fun ProviderRows(state: AiProviderState, onClick: (SettingsProvider) -> Unit) =
    SettingsProvider.entries.forEachIndexed { index, provider ->
        if (index > 0) Ui2RowDivider()
        SettingsRow(provider.title,
            if (provider == SettingsProvider.OPENAI) "Beleganalyse · Modell ${state.openAiModel}" else provider.subtitle,
            provider.icon, provider.tone, provider.name, configured = provider.configured(state)) { onClick(provider) }
    }

/**
 * Unterseite der Einstellungen. Bleibt eine Liste, damit jede Zeile auch mit eingeblendeter Tastatur
 * erreichbar ist; auf dem Tablet stehen [left] und [right] nebeneinander.
 */
@Composable
internal fun SettingsPage(
    title: String, subtitle: String, onBack: () -> Unit, tag: String,
    left: @Composable ColumnScope.() -> Unit, right: (@Composable ColumnScope.() -> Unit)? = null
) {
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        LazyColumn(Modifier.fillMaxSize().testTag("settings_$tag"),
            contentPadding = PaddingValues(start = margin, end = margin, bottom = Ui2.screenPadding),
            verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            item { Ui2PageHeader(title, subtitle, onBack, "settings_${tag}_back") }
            if (twoColumns) item { Ui2Columns(left, right ?: {}) }
            else {
                item { Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing), content = left) }
                if (right != null) item { Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing), content = right) }
            }
        }
    }
}

@Composable
private fun SettingsRow(title: String, subtitle: String, icon: ImageVector, tone: Ui2Tone, tag: String, configured: Boolean? = null, onClick: () -> Unit) {
    // Bei großer Schrift nähme das Etikett dem Titel den Platz; der Stand steht dann in der Zeile darunter.
    val narrow = configured != null && LocalConfiguration.current.screenWidthDp < 320 * LocalDensity.current.fontScale
    Ui2ListRow(title, Modifier.testTag("settings_row_$tag"), if (narrow) "$subtitle · ${keyStatusText(configured == true)}" else subtitle,
        icon, tone, onClick = onClick, trailing = if (configured == null || narrow) null else ({ KeyStatus(configured) }))
}

private fun keyStatusText(configured: Boolean) = if (configured) "Eingerichtet" else "Nicht eingerichtet"

@Composable private fun KeyStatus(configured: Boolean) =
    Ui2Badge(keyStatusText(configured), if (configured) Ui2Tone.Success else Ui2Tone.Neutral)

@Composable private fun SettingsInfo(title: String, text: String) = Ui2Section(title) { SettingsNote(text) }

@Composable private fun SettingsNote(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable private fun SettingsError(text: String, tag: String = "settings_error") =
    Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

@Composable
private fun ProviderSettingsPage(viewModel: ReceiptViewModel, state: AiProviderState, provider: SettingsProvider, onBack: () -> Unit, onEditKey: () -> Unit, onEditModel: () -> Unit, onSelect: () -> Unit) {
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
                    SettingsProvider.ROUTES -> viewModel.deleteGoogleRoutesKey()
                }
            } catch (_: Exception) { error = "Der Schlüssel konnte auf diesem Gerät nicht entfernt werden." }
            confirmRemove = false
        }, modifier = Modifier.testTag("confirm_remove_key"), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Entfernen") } }
    )
    val analysis = provider.analysisProvider != null
    SettingsPage(provider.title, provider.subtitle, onBack, "provider", left = {
        Ui2Card {
            Ui2ListRow(provider.title, subtitle = provider.description, icon = provider.icon, tone = provider.tone)
            KeyStatus(configured)
            if (provider == SettingsProvider.OPENAI) {
                Ui2RowDivider()
                SettingsRow("Aktives Modell", state.openAiModel, Icons.Outlined.Tune, Ui2Tone.Info, "model", onClick = onEditModel)
            }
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
        if (analysis) Ui2Notice("Aktiven Anbieter wählen", Ui2Tone.Success, Icons.Outlined.CheckCircle, "open_provider_selection", onSelect)
        error?.let { SettingsError(it) }
    }, right = {
        if (analysis) ProcessingSteps()
        SettingsInfo("Sicherheitshinweis", "API-Schlüssel werden lokal mit Android Keystore verschlüsselt gespeichert und nicht im App-Backup oder in Exporten abgelegt.")
        SettingsInfo("Verwendung", if (provider == SettingsProvider.ROUTES) "Fahrtenbuch · automatische Berechnung von Straßenkilometern" else "Beleganalyse · Dokumenten-Analyse\nAktiver Anbieter: ${if (state.provider == ReceiptAnalysisProvider.OPENAI) "OpenAI" else "Gemini"}")
    })
}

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
private fun ProviderKeyEditor(viewModel: ReceiptViewModel, state: AiProviderState, provider: SettingsProvider, onBack: () -> Unit) {
    var input by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { input = "" } }
    var privateDeviceConfirmed by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val activeConfigured = when (state.provider) {
        ReceiptAnalysisProvider.OPENAI -> state.hasOpenAiKey
        ReceiptAnalysisProvider.GEMINI -> state.hasGeminiKey
    }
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
                    if (provider == SettingsProvider.ROUTES) input else "")
                if (result == null) { input = ""; onBack() } else error = result
            }, enabled = privateDeviceConfirmed && input.isNotBlank(), modifier = Modifier.fillMaxWidth().testTag("save_provider_key"))
            TextButton(onClick = { input = ""; onBack() }, modifier = Modifier.fillMaxWidth()) { Text("Abbrechen") }
        }
    })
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

@Composable
private fun AnalysisProviderSelection(viewModel: ReceiptViewModel, state: AiProviderState, onBack: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    SettingsPage("KI-Anbieter", "Anbieter für neue Beleg- und Dokumentanalysen", onBack, "selection", left = {
        Ui2Section("Aktiver Anbieter") {
            listOf(SettingsProvider.OPENAI, SettingsProvider.GEMINI).forEach { provider ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = state.provider == provider.analysisProvider, enabled = provider.configured(state), onClick = {
                        error = viewModel.saveAiProviderSettings(provider.analysisProvider!!, state.openAiModel, "", "")
                    }, modifier = Modifier.testTag("select_${provider.name}"))
                    Column { Text(provider.title); KeyStatus(provider.configured(state)) }
                }
            }
            SettingsNote("Für einen Wechsel muss der jeweilige Schlüssel eingerichtet sein. Google Routes arbeitet unabhängig vom KI-Anbieter.")
            error?.let { SettingsError(it) }
        }
    })
}

@Composable
private fun SettingsAddresses(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val current by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val metadata = current ?: PropertyMetadata()
    var home by remember(metadata) { mutableStateOf(metadata.wohnort) }
    var address by remember(metadata) { mutableStateOf(metadata.adresse) }
    var saved by remember { mutableStateOf(false) }
    SettingsPage("Fahrtenbuch-Adressen", "Adressen für das aktuell ausgewählte Objekt", onBack, "addresses", left = {
        Ui2Section("Adressen") {
            OutlinedTextField(home, { home = it; saved = false }, label = { Text("Meine Adresse / Wohnort (Startadresse)") }, modifier = Modifier.fillMaxWidth().testTag("menu_user_address_input"), singleLine = true, shape = Ui2.controlShape)
            OutlinedTextField(address, { address = it; saved = false }, label = { Text("Immobilien-Adresse (Zielobjekt)") }, modifier = Modifier.fillMaxWidth().testTag("menu_property_address_input"), singleLine = true, shape = Ui2.controlShape)
            Ui2PrimaryButton("Adressen speichern", onClick = { viewModel.updatePropertyMetadata(metadata.copy(wohnort = home, adresse = address)); saved = true }, modifier = Modifier.fillMaxWidth().testTag("save_menu_addresses_button"))
            if (saved && current?.wohnort == home && current?.adresse == address) Text("Adressen gespeichert", style = MaterialTheme.typography.bodySmall, color = Ui2Tone.Success.colors.content)
        }
    })
}

/** Farbschema der App. Wirkt sofort und gilt nur auf diesem Gerät. */
@Composable
private fun ColorSchemePage(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val current by viewModel.darstellung.collectAsStateWithLifecycle()
    SettingsPage("Hell oder dunkel", "Gilt auf diesem Gerät", onBack, "colors", left = {
        Ui2Card {
            Column(Modifier.selectableGroup()) {
                Farbschema.entries.forEachIndexed { index, scheme ->
                    if (index > 0) Ui2RowDivider()
                    val selected = scheme == current.farbschema
                    Ui2ListRow(scheme.label, Modifier.testTag("color_scheme_${scheme.name}").selectable(selected, role = Role.RadioButton) {
                        viewModel.setDarstellung(current.copy(farbschema = scheme))
                    }, scheme.beschreibung, when (scheme) {
                        Farbschema.SYSTEM -> Icons.Outlined.Smartphone
                        Farbschema.HELL -> Icons.Outlined.LightMode
                        Farbschema.DUNKEL -> Icons.Outlined.DarkMode
                    }, Ui2Tone.Info, trailing = { RadioButton(selected, null) })
                }
            }
        }
    })
}

/** „Bilder & Vorschauen“ nach Vorlage. Gilt nur auf diesem Gerät und ändert keine Datei. */
@Composable
private fun DisplaySettingsPage(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val current by viewModel.darstellung.collectAsStateWithLifecycle()
    val sizes = Vorschaugroesse.entries
    SettingsPage("Bilder & Vorschauen", "Gilt auf diesem Gerät", onBack, "display", left = {
        Ui2Card {
            DisplaySwitch("Immobilienbilder", "Fotos in Übersichten anzeigen", Icons.Outlined.Image, current.immobilienbilder, "display_property_images") {
                viewModel.setDarstellung(current.copy(immobilienbilder = it))
            }
            Ui2RowDivider()
            DisplaySwitch("Belegvorschauen", "Vorschaubilder in der Belegliste anzeigen", Icons.Outlined.Description, current.belegvorschauen, "display_receipt_previews") {
                viewModel.setDarstellung(current.copy(belegvorschauen = it))
            }
        }
        Ui2Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Vorschaugröße", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Ui2Badge(current.groesse.label, Ui2Tone.Success)
            }
            Slider(current.groesse.ordinal.toFloat(), { value ->
                val next = sizes[value.roundToInt().coerceIn(sizes.indices)]
                if (next != current.groesse) viewModel.setDarstellung(current.copy(groesse = next))
            }, Modifier.testTag("display_size_slider").semantics { contentDescription = "Vorschaugröße"; stateDescription = current.groesse.label },
                enabled = current.belegvorschauen, valueRange = 0f..2f, steps = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                sizes.forEach { size ->
                    Ui2Choice(size.label, size == current.groesse, Modifier.weight(1f).testTag("display_size_${size.name}"), enabled = current.belegvorschauen) {
                        viewModel.setDarstellung(current.copy(groesse = size))
                    }
                }
            }
        }
    }, right = {
        Ui2Section("So sieht es aus", Modifier.testTag("display_example")) {
            SettingsNote("Beispieldaten")
            if (current.immobilienbilder) ExampleImage(Icons.Outlined.HomeWork, Ui2Tone.Info, Modifier.fillMaxWidth().height(96.dp).testTag("display_example_property"))
            Ui2ListRow("Mehrfamilienhaus A", subtitle = "8 Einheiten")
            Ui2RowDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (current.belegvorschauen) ExampleImage(Icons.Outlined.Description, Ui2Tone.Neutral,
                    Modifier.size(56.dp * current.groesse.faktor, 72.dp * current.groesse.faktor).testTag("display_example_receipt"))
                Column(Modifier.weight(1f)) {
                    Text("Handwerkerrechnung", style = MaterialTheme.typography.titleSmall)
                    Text("245,00 €", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Ui2Notice("Originaldateien bleiben erhalten.", Ui2Tone.Success, Icons.Outlined.Check, "display_hint")
        }
    })
}

@Composable
private fun DisplaySwitch(title: String, subtitle: String, icon: ImageVector, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) =
    Ui2ListRow(title, Modifier.testTag(tag).toggleable(checked, role = Role.Switch, onValueChange = onChange), subtitle, icon, Ui2Tone.Success,
        trailing = { Switch(checked, null) })

@Composable
private fun ExampleImage(icon: ImageVector, tone: Ui2Tone, modifier: Modifier) =
    Surface(modifier, shape = Ui2.controlShape, color = tone.colors.container, contentColor = tone.colors.content) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(28.dp)) }
    }
