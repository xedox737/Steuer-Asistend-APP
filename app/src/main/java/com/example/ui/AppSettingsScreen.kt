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
import com.example.app.darstellung.Darstellung
import com.example.app.darstellung.Farbschema
import com.example.app.darstellung.Vorschaugroesse
import com.example.data.PropertyMetadata
import kotlin.math.roundToInt

/** Lives inside the existing global scaffold; only local settings navigation is owned here. */
@Composable
internal fun AppSettingsScreen(viewModel: ReceiptViewModel, onBack: () -> Unit, onOpenBackup: () -> Unit) {
    val state by viewModel.aiProviderState.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("overview") }
    val requested by viewModel.settingsPageRequested.collectAsStateWithLifecycle()
    LaunchedEffect(requested) { requested?.let { page = it; viewModel.settingsPageShown() } }
    val learned by viewModel.learnedRules.collectAsStateWithLifecycle()
    val display by viewModel.darstellung.collectAsStateWithLifecycle()
    val back = {
        when (page) {
            "overview" -> onBack()
            "routes_key" -> page = "routes"
            "recycle" -> page = "management"
            else -> page = "overview"
        }
    }
    BackHandler(onBack = back)
    // Form input is deliberately not saveable and is disposed on navigation/reset.
    key(page) {
        when (page) {
            "overview" -> SettingsOverview(state, GehirnModul.kurzstand(learned), display, {
                // Beim Wiedereinschalten soll nur der Knopf erscheinen, nicht gleich das alte Gespräch.
                viewModel.assistentSitzung?.schliessen(); viewModel.setDarstellung(display.copy(assistent = it))
            }, back) { page = it }
            "gehirn" -> GehirnModul.Seite(viewModel, back)
            "ki" -> KiAnschluss.modul?.Einstellungen(viewModel, back) ?: LaunchedEffect(Unit) { page = "overview" }
            "routes" -> ProviderSettingsPage(viewModel, state, SettingsProvider.ROUTES, back, onEditKey = { page = "routes_key" },
                usage = "Fahrtenbuch · automatische Berechnung von Straßenkilometern")
            "routes_key" -> ProviderKeyEditor(viewModel, state, SettingsProvider.ROUTES, back)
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
private fun SettingsOverview(state: AiProviderState, gehirn: String, display: Darstellung, onAssistant: (Boolean) -> Unit, onBack: () -> Unit, onPage: (String) -> Unit) =
    SettingsPage("App-Einstellungen", "Alles passend zu deiner Nutzung", onBack, "overview", left = {
        Ui2Section(GehirnModul.menue.titel + if (KiAnschluss.vorhanden) " & KI" else "") {
            SettingsRow(GehirnModul.menue.titel, gehirn, GehirnModul.menue.icon, GehirnModul.menue.tone, "gehirn") { onPage("gehirn") }
            KiAnschluss.modul?.let { ki ->
                Ui2RowDivider()
                SettingsRow("KI-Einstellungen", ki.kurzstand(state), Icons.Outlined.AutoAwesome, Ui2Tone.Ai, "ki") { onPage("ki") }
            }
        }
        Ui2Section("Darstellung") {
            SettingsRow("Hell oder dunkel", display.farbschema.label, Icons.Outlined.DarkMode, Ui2Tone.Info, "colors") { onPage("colors") }
            Ui2RowDivider()
            SettingsRow("Bilder & Vorschauen", "Ansicht und Größe anpassen", Icons.Outlined.Image, Ui2Tone.Success, "display") { onPage("display") }
            if (AssistentAnschluss.vorhanden) {
                Ui2RowDivider()
                DisplaySwitch("Assistent anzeigen", "Violetter Knopf oben rechts", Icons.Outlined.QuestionAnswer, display.assistent, "display_assistant", onAssistant)
            }
        }
    }, right = {
        Ui2Section("Sicherheit") {
            SettingsRow("Datenschutz", "Lokale Datenhaltung und sichere Speicherung", Icons.Outlined.Shield, Ui2Tone.Warning, "privacy") { onPage("privacy") }
        }
        Ui2Section("Allgemein") {
            SettingsRow("Google Routes", SettingsProvider.ROUTES.subtitle, SettingsProvider.ROUTES.icon, SettingsProvider.ROUTES.tone, SettingsProvider.ROUTES.name,
                configured = state.hasGoogleRoutesKey) { onPage("routes") }
            Ui2RowDivider()
            SettingsRow("Fahrtenbuch-Adressen", "Startadresse und Adresse des aktuellen Objekts", Icons.Outlined.DirectionsCar, Ui2Tone.Info, "addresses") { onPage("addresses") }
            Ui2RowDivider()
            SettingsRow("Dokumente & Datenpflege", "Originaldateien, Mieter, Papierkorb", Icons.Outlined.Folder, Ui2Tone.Info, "management") { onPage("management") }
            Ui2RowDivider()
            SettingsRow("App zurücksetzen", "Alle Daten auf diesem Gerät löschen", Icons.Outlined.DeleteForever, Ui2Tone.Danger, "app_reset") { onPage("reset") }
        }
    })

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
