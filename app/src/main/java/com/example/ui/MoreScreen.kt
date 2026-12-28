package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** „Mehr“ mit seinen Unterseiten. */
@Composable
fun MoreScreen(viewModel: ReceiptViewModel) {
    // Geöffnete Unterseiten in Reihenfolge; Zurück führt zur vorherigen, zuletzt ins Menü.
    var trail by rememberSaveable { mutableStateOf(listOf<String>()) }
    val pageStates = rememberSaveableStateHolder()
    // Bleibt auch hinter einer Unterseite bestehen, damit das Menü an derselben Stelle wieder aufgeht.
    val menuListState = rememberLazyListState()
    val open = { target: String -> if (target !in trail) trail = trail + target }
    val back = {
        trail.lastOrNull()?.let(pageStates::removeState)
        trail = trail.dropLast(1)
    }
    when (val page = trail.lastOrNull()) {
        null -> MoreMenu(viewModel, menuListState, open)
        "help" -> pageStates.SaveableStateProvider(page) {
            HelpFaqScreen(back, onOpenBackup = { open("backup") }, onOpenAbout = { open("about") })
        }
        "about" -> pageStates.SaveableStateProvider(page) {
            AboutImmoPilotScreen(back, onOpenSettings = { open("settings") }, onOpenBackup = { open("backup") })
        }
        // Behält die geöffnete Einstellungsseite, während die Sicherung davor liegt.
        "settings" -> pageStates.SaveableStateProvider(page) {
            AppSettingsScreen(viewModel, back, onOpenBackup = { open("backup") })
        }
        "afa" -> AfaPortfolioScreen(viewModel, onBack = back)
        "monitor" -> RenovationPortfolioScreen(viewModel, back)
        "rules" -> {
            val rules by viewModel.bankLearningRules.collectAsStateWithLifecycle()
            val accounts by viewModel.bankAccounts.collectAsStateWithLifecycle()
            val properties by viewModel.properties.collectAsStateWithLifecycle()
            var learned by rememberSaveable { mutableStateOf(false) }
            if (learned) LearnedKnowledgePage(viewModel) { learned = false }
            else BankRulesPage(viewModel, rules, accounts, properties, onLearnedKnowledge = { learned = true }, onBack = back)
        }
        "backup" -> BackupPage(viewModel, when (trail.getOrNull(trail.size - 2)) {
            "help" -> "Zurück zur Hilfe"
            "about" -> "Zurück zu Über ImmoPilot"
            "settings" -> "Zurück zu den Einstellungen"
            else -> "Zurück zu Mehr"
        }, back)
    }
}

@Composable
private fun moreMargin() = with(LocalConfiguration.current) {
    if (usesNavigationRail(screenWidthDp, screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
}

@Composable
private fun BackupPage(viewModel: ReceiptViewModel, backLabel: String, back: () -> Unit) {
    BackHandler(onBack = back)
    val margin = moreMargin()
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize().testTag("more_menu"), state,
        contentPadding = PaddingValues(start = margin, end = margin, bottom = 10.dp)) {
        item {
            OfflineBackupCard(viewModel, onExit = back, exitLabel = backLabel,
                onPageChanged = { scope.launch { state.scrollToItem(0) } })
        }
    }
}

/** Das Menü nach Vorlage. Test-Tags `more_item_…` sind feste Kennungen und unabhängig von der Beschriftung. */
@Composable
private fun MoreMenu(viewModel: ReceiptViewModel, state: LazyListState, open: (String) -> Unit) {
    val margin = moreMargin()
    val finance = @Composable {
        MoreGroup("Finanzen") {
            with(BankModul.menue) { MoreRow(titel, untertitel, icon, tone) { viewModel.setScreen(BankModul.bereich) } }
            Ui2RowDivider()
            MoreRow("Einnahmen & Ausgaben", "Buchungen und Ergebnis", Icons.Outlined.Payments, Ui2Tone.Success) { viewModel.setScreen(AppScreen.LEDGER) }
            Ui2RowDivider()
            MoreRow("Mieteingänge", "Mieten, Zahlungen und Überblick", Icons.Outlined.HomeWork, Ui2Tone.Success) { viewModel.setScreen(AppScreen.RENT_OVERVIEW) }
        }
    }
    val tax = @Composable {
        MoreGroup("Steuern") {
            MoreRow("Steuerliche Übersicht", "Werte für die Anlage V", Icons.Outlined.Assessment, Ui2Tone.Warning) { viewModel.setScreen(AppScreen.TAX_CALCULATOR) }
            Ui2RowDivider()
            MoreRow("AfA Gebäude", "Abschreibung verwalten", Icons.Outlined.Description, Ui2Tone.Success) { open("afa") }
            Ui2RowDivider()
            MoreRow("Sanierungs-Monitor", "Maßnahmen und 15-%-Grenze", Icons.Outlined.Build, Ui2Tone.Warning) { open("monitor") }
            Ui2RowDivider()
            MoreRow("DATEV Export", "Export für den Steuerberater", Icons.Outlined.Checklist, Ui2Tone.Success) { viewModel.openDatevExport() }
        }
    }
    val administration = @Composable {
        MoreGroup("Verwaltung") {
            MoreRow("Dokumentenakte", "Verträge, Schriftverkehr, Nachweise", Icons.Outlined.Folder, Ui2Tone.Info) { viewModel.setScreen(AppScreen.DOCUMENTS) }
            Ui2RowDivider()
            MoreRow("Fahrtenbuch", "Dienstfahrten erfassen", Icons.Outlined.DirectionsCar, Ui2Tone.Info) { viewModel.setScreen(AppScreen.LOGBOOK) }
        }
    }
    val app = @Composable {
        Ui2Card(Modifier.testTag("more_group_App")) {
            MoreRow("KI & Regeln", "Gelernte Regeln und Vorschläge", Icons.Outlined.AutoAwesome, Ui2Tone.Ai, "Gelernte Regeln") { open("rules") }
            Ui2RowDivider()
            MoreRow("Daten & Sicherung", "Sicherung, Wiederherstellung, Zeitplan", Icons.Outlined.Shield, Ui2Tone.Warning, "Backup & Cloud") { open("backup") }
            Ui2RowDivider()
            MoreRow("Hilfe", "Anleitungen und häufige Fragen", Icons.Outlined.HelpOutline, Ui2Tone.Info, "Hilfe & FAQ") { open("help") }
            Ui2RowDivider()
            MoreRow("Über ImmoPilot", "Version und wichtige Hinweise", Icons.Outlined.Info, Ui2Tone.Neutral) { open("about") }
            Ui2RowDivider()
            MoreRow("Einstellungen", "KI-Anbieter, Anzeige, Datenpflege", Icons.Outlined.Settings, Ui2Tone.Neutral, "App-Einstellungen") { open("settings") }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        LazyColumn(Modifier.fillMaxSize().testTag("more_menu"), state,
            contentPadding = PaddingValues(start = margin, end = margin, bottom = Ui2.screenPadding),
            verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            item {
                Text("Mehr", Modifier.padding(vertical = 10.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground)
                if (twoColumns) Ui2Columns(left = { finance(); tax() }, right = { administration(); app() }) else finance()
            }
            if (!twoColumns) {
                item { tax() }
                item { administration() }
                item { app() }
            }
        }
    }
}

@Composable
private fun MoreGroup(title: String, content: @Composable ColumnScope.() -> Unit) =
    Ui2Section(title, Modifier.testTag("more_group_$title"), content)

@Composable
private fun MoreRow(title: String, subtitle: String, icon: ImageVector, tone: Ui2Tone, id: String = title, onClick: () -> Unit) =
    Ui2ListRow(title, Modifier.testTag("more_item_$id"), subtitle, icon, tone, onClick = onClick)
