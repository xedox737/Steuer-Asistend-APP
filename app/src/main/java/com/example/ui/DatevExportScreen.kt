@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DatevProfile
import com.example.data.Receipt
import com.example.util.AdvisorPackageStructure
import com.example.util.DateFormatUtils
import com.example.util.DatevReceiptEligibility
import kotlinx.coroutines.launch

/** „DATEV Export“ nach Vorlage: Auswahl, Prüfung und Paket. Kontierung und Export liegen unverändert im ViewModel. */
@Composable
fun DatevExportScreen(viewModel: ReceiptViewModel, receipts: List<Receipt>, onDismiss: () -> Unit) {
    val step by viewModel.wizardStep.collectAsStateWithLifecycle()
    val runs by viewModel.allAuditRuns.collectAsStateWithLifecycle()
    var showHistory by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.recalculateWizardStepData() }
    val back: () -> Unit = {
        when {
            showHistory -> showHistory = false
            step == 1 || step == 6 -> onDismiss()
            // Kanzleiprofil und Vorprüfung öffnen sich beide direkt aus der Auswahl.
            else -> viewModel.setWizardStep(if (step <= 3) 1 else step - 1)
        }
    }
    BackHandler(onBack = back)
    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal = margin)) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(Ui2.spacing)) {
            if (showHistory) {
                Ui2PageHeader("Exporthistorie", "Bisherige DATEV-Exporte und Ergebnisse", back, "datev_back")
                DatevAuditHistory(runs)
                return@Column
            }
            Ui2PageHeader("DATEV Export", when (step) {
                1 -> "Buchungsdaten für deine Steuerkanzlei"
                2 -> "Schritt 2 von 6 · Kanzleiprofil & Mapping"
                3 -> "Schritt 3 von 6 · Vorprüfung & Plausibilität"
                4 -> "Schritt 4 von 6 · DATEV-Vorschau (125 Spalten)"
                5 -> "Schritt 5 von 6 · Paketerzeugung"
                else -> "Schritt 6 von 6 · Ergebnis & Exporthistorie"
            }, back, "datev_back")
            StepProgress(listOf("Auswahl", "Prüfung", "Paket"), (step - 1) / 2)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Jeder Schritt beginnt oben.
                key(step) {
                    when (step) {
                        1 -> DatevStart(viewModel, receipts, twoColumns) { showHistory = true }
                        2 -> DatevProfileStep(viewModel, twoColumns)
                        3 -> DatevCheckStep(viewModel, twoColumns)
                        4 -> DatevPreviewStep(viewModel)
                        5 -> DatevPackageStep(viewModel)
                        else -> DatevResultStep(viewModel, twoColumns) { showHistory = true }
                    }
                }
            }
            if (step > 1) {
                Ui2RowDivider()
                Row(Modifier.fillMaxWidth().padding(bottom = Ui2.spacing), Arrangement.spacedBy(Ui2.spacing, Alignment.End)) {
                    if (step < 6) Ui2SecondaryButton("Zurück", back, Modifier.testTag("datev_previous"))
                    if (step < 5) Ui2PrimaryButton("Weiter", { viewModel.setWizardStep(step + 1) }, Modifier.testTag("datev_next"))
                    if (step == 6) Ui2PrimaryButton("Fertigstellen", onDismiss)
                }
            }
        }
    }
}

@Composable
private fun DatevScroll(twoColumns: Boolean, left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit = {}) =
    Column(Modifier.fillMaxSize().testTag("datev_step").verticalScroll(rememberScrollState()).padding(bottom = Ui2.screenPadding),
        verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        if (twoColumns) Ui2Columns(left, right) else { left(); right() }
    }

/** Belege, die nicht in den Export gehen, nach dem Grund der Prüfung sortiert. */
internal class DatevExcluded(receipts: List<Receipt>, private val reasons: Map<String, List<String>>) {
    private fun text(receipt: Receipt) = reasons[DatevReceiptEligibility.key(receipt)].orEmpty().joinToString(" ")
    private fun matching(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).let { regex -> { receipt: Receipt -> regex.containsMatchIn(text(receipt)) } }
    val private = receipts.count(matching("privat|ignor"))
    val transfers = receipts.count(matching("umbuch"))
    val noReceipt = receipts.count(matching("kein beleg erforderlich"))
    val open = receipts.filterNot(matching("privat|ignor|umbuch|kein beleg erforderlich")).map { it to text(it) }
}

@Composable
private fun DatevStart(viewModel: ReceiptViewModel, receipts: List<Receipt>, twoColumns: Boolean, onHistory: () -> Unit) {
    val profile by viewModel.activeDatevProfile.collectAsStateWithLifecycle()
    val records by viewModel.wizardMappedRecords.collectAsStateWithLifecycle()
    val excludedReceipts by viewModel.wizardExcludedReceipts.collectAsStateWithLifecycle()
    val reasons by viewModel.wizardExclusionReasons.collectAsStateWithLifecycle()
    val runs by viewModel.allAuditRuns.collectAsStateWithLifecycle()
    val excluded = remember(excludedReceipts, reasons) { DatevExcluded(excludedReceipts, reasons) }
    var showOpen by rememberSaveable { mutableStateOf(false) }
    var showAccounts by rememberSaveable { mutableStateOf(false) }
    DatevScroll(twoColumns, left = {
        DatevScope(viewModel, receipts)
        Ui2Card {
            Ui2ListRow("Kanzleiprofil", Modifier.testTag("datev_profile"),
                if (profile.beraterNummer.isBlank() || profile.mandantenNummer.isBlank()) "Berater- und Mandanten-Nr. fehlen"
                else listOf(profile.mandantenName, "Berater ${profile.beraterNummer}", "Mandant ${profile.mandantenNummer}").filter(String::isNotBlank).joinToString(" · "),
                Icons.Outlined.Group, Ui2Tone.Success, onClick = { viewModel.setWizardStep(2) })
            Ui2RowDivider()
            DatevChartChoice(viewModel, profile)
            TextButton({ showAccounts = !showAccounts }, Modifier.testTag("datev_accounts")) {
                Icon(if (showAccounts) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null); Text("Kontonummern für DATEV")
            }
            if (showAccounts) DatevAccounts(profile)
        }
        if (twoColumns) AccountingSupportPanel(viewModel)
    }, right = {
        Ui2Grid(listOf(true, false)) { ready, modifier ->
            if (ready) DatevTile(if (records.size == 1) "1 Datensatz bereit" else "${records.size} Datensätze bereit", "Buchungen für den Export",
                if (records.isEmpty()) Ui2Tone.Neutral else Ui2Tone.Success, Icons.Outlined.CheckCircle, modifier.testTag("datev_ready"))
            else DatevTile(if (excluded.open.size == 1) "1 Buchung prüfen" else "${excluded.open.size} Buchungen prüfen",
                if (excluded.open.isEmpty()) "Keine offenen Buchungen" else if (showOpen) "Tippen zum Ausblenden" else "Tippen für die Gründe",
                if (excluded.open.isEmpty()) Ui2Tone.Neutral else Ui2Tone.Warning, Icons.Outlined.ErrorOutline, modifier.testTag("datev_open"),
                { showOpen = !showOpen }.takeIf { excluded.open.isNotEmpty() })
        }
        if (showOpen && excluded.open.isNotEmpty()) Ui2Section("Offene Buchungen") {
            excluded.open.forEach { (receipt, reason) ->
                Ui2ListRow(receipt.aussteller.ifBlank { receipt.getEffectiveDisplayId() }, subtitle = listOf(receipt.getEffectiveDisplayId(), reason).joinToString(" · "), onClick = {
                    viewModel.openReceiptDetail(receipt.id, AppScreen.DATEV_EXPORT)
                })
            }
        }
        Ui2Section("Nicht im Export") {
            Ui2FactRow("Privat oder ignoriert", excluded.private.toString())
            Ui2FactRow("Umbuchungen", excluded.transfers.toString())
            Ui2FactRow("Kein Beleg erforderlich", excluded.noReceipt.toString())
            Text("Nur geprüfte und vollständig zugeordnete Buchungen werden exportiert.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Ui2Section("Export-Paket") {
            Text(AdvisorPackageStructure.formatDescription, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Ui2PrimaryButton("Vorprüfung öffnen", { viewModel.setWizardStep(3) }, Modifier.fillMaxWidth().testTag("datev_precheck"))
        Ui2SecondaryButton("Vorschau der Buchungszeilen", { viewModel.setWizardStep(4) }, Modifier.fillMaxWidth().testTag("datev_preview"), enabled = records.isNotEmpty())
        if (runs.isNotEmpty()) TextButton(onHistory, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("datev_audit_open")) {
            Text("Exporthistorie ansehen (${runs.size})", style = MaterialTheme.typography.labelLarge)
        }
        if (!twoColumns) AccountingSupportPanel(viewModel)
    })
}

/** Exportumfang: Geschäftsjahr, Belegart und Einheit. */
@Composable
private fun DatevScope(viewModel: ReceiptViewModel, receipts: List<Receipt>) {
    val unit by viewModel.wizardUnitFilter.collectAsStateWithLifecycle()
    val year by viewModel.wizardYearFilter.collectAsStateWithLifecycle()
    val type by viewModel.wizardCategoryTypeFilter.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val years = remember(receipts) { (viewModel.wizardYearOptions(receipts) + "ALLE").distinct() }
    val units = remember(receipts, properties) { viewModel.wizardUnitOptions() }
    var open by rememberSaveable { mutableStateOf(false) }
    val types = listOf("ALLE" to "Alle Belege", "AUSGABEN" to "Ausgaben", "EINNAHMEN" to "Einnahmen")
    Ui2Card {
        Ui2ListRow(units.firstOrNull { it.first == unit }?.second ?: "Alle Immobilien und Einheiten", Modifier.testTag("datev_scope"),
            "${if (year == "ALLE") "Alle Geschäftsjahre" else "Geschäftsjahr $year"} · ${types.firstOrNull { it.first == type }?.second ?: type}",
            Icons.Outlined.Apartment, onClick = { open = !open },
            trailing = { Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "Auswahl schließen" else "Auswahl ändern") })
        if (open) {
            DatevChoices("Geschäftsjahr", years.map { it to if (it == "ALLE") "Alle" else it }, year) { viewModel.setWizardFilters(year = it) }
            DatevChoices("Belege", types, type) { viewModel.setWizardFilters(categoryType = it) }
            DatevChoices("Einheit", listOf("ALLE" to "Alle") + units, unit) { viewModel.setWizardFilters(unit = it) }
        }
    }
}

@Composable
private fun DatevChoices(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        options.forEach { (id, label) -> Ui2Choice(label, id == selected, horizontalPadding = 14.dp) { onSelect(id) } }
    }
}

/** Der Wechsel setzt die Konten auf den Standard des Rahmens. Die Angaben der Kanzlei bleiben erhalten. */
@Composable
private fun DatevChartChoice(viewModel: ReceiptViewModel, profile: DatevProfile) {
    Text("Kontenrahmen", style = MaterialTheme.typography.titleSmall)
    Ui2SegmentedControl(listOf("SKR 03", "SKR 04"), listOf("SKR03", "SKR04").indexOf(profile.kontenrahmen), { index ->
        val chosen = if (index == 0) DatevProfile.createDefaultSkr03() else DatevProfile.createDefaultSkr04()
        if (chosen.kontenrahmen != profile.kontenrahmen) viewModel.updateActiveDatevProfile(chosen.keepingOffice(profile))
    }, Modifier.fillMaxWidth().testTag("datev_chart"))
}

internal fun DatevProfile.keepingOffice(previous: DatevProfile) = copy(beraterNummer = previous.beraterNummer, mandantenNummer = previous.mandantenNummer,
    mandantenName = previous.mandantenName, wirtschaftsjahrBeginn = previous.wirtschaftsjahrBeginn, sachkontenLaenge = previous.sachkontenLaenge,
    festschreibungskennzeichen = previous.festschreibungskennzeichen)

@Composable
private fun DatevAccounts(profile: DatevProfile) {
    Ui2FactRow("Einnahmenkonto", profile.defaultEinnahmenKonto)
    Ui2FactRow("Ausgabenkonto", profile.defaultAusgabenKonto)
    Ui2FactRow("Gegenkonto Einnahmen (Debitor/Kasse)", profile.standardGegenkontoEinnahmen)
    Ui2FactRow("Gegenkonto Ausgaben (Kreditor/Bank)", profile.standardGegenkontoAusgaben)
}

@Composable
private fun DatevTile(title: String, text: String, tone: Ui2Tone, icon: ImageVector, modifier: Modifier, onClick: (() -> Unit)? = null) {
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(12.dp), Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(24.dp)); Text(title, style = MaterialTheme.typography.titleSmall)
            }
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
    val colors = tone.colors
    if (onClick == null) Surface(modifier, shape = Ui2.shape, color = colors.container, contentColor = colors.content, content = content)
    else Surface(onClick, modifier, shape = Ui2.shape, color = colors.container, contentColor = colors.content, content = content)
}

@Composable
private fun DatevProfileStep(viewModel: ReceiptViewModel, twoColumns: Boolean) {
    val profile by viewModel.activeDatevProfile.collectAsStateWithLifecycle()
    var advisor by remember(profile.profileId) { mutableStateOf(profile.beraterNummer) }
    var client by remember(profile.profileId) { mutableStateOf(profile.mandantenNummer) }
    var clientName by remember(profile.profileId) { mutableStateOf(profile.mandantenName) }
    var length by remember(profile.profileId) { mutableStateOf(profile.sachkontenLaenge.toString()) }
    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
    DatevScroll(twoColumns, left = {
        Ui2Section("Kanzleiprofil") {
            OutlinedTextField(advisor, { advisor = it; viewModel.updateActiveDatevProfile(profile.copy(beraterNummer = it)) },
                Modifier.fillMaxWidth().testTag("datev_advisor"), label = { Text("Berater-Nr.") }, singleLine = true, shape = Ui2.controlShape, keyboardOptions = numbers)
            OutlinedTextField(client, { client = it; viewModel.updateActiveDatevProfile(profile.copy(mandantenNummer = it)) },
                Modifier.fillMaxWidth().testTag("datev_client"), label = { Text("Mandanten-Nr.") }, singleLine = true, shape = Ui2.controlShape, keyboardOptions = numbers)
            OutlinedTextField(clientName, { clientName = it; viewModel.updateActiveDatevProfile(profile.copy(mandantenName = it)) },
                Modifier.fillMaxWidth(), label = { Text("Mandantenname") }, singleLine = true, shape = Ui2.controlShape)
            Text("Eingaben werden sofort gespeichert.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, right = {
        Ui2Section("Konten") {
            DatevChartChoice(viewModel, profile)
            OutlinedTextField(length, {
                length = it
                viewModel.updateActiveDatevProfile(profile.copy(sachkontenLaenge = (it.toIntOrNull() ?: 4).coerceIn(4, 8)))
            }, Modifier.fillMaxWidth(), label = { Text("Sachkontenlänge (4-8)") }, singleLine = true, shape = Ui2.controlShape, keyboardOptions = numbers)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(profile.festschreibungskennzeichen, role = Role.Checkbox) {
                viewModel.updateActiveDatevProfile(profile.copy(festschreibungskennzeichen = it))
            }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Checkbox(profile.festschreibungskennzeichen, null); Text("Festschreibung", style = MaterialTheme.typography.bodyMedium)
            }
            Ui2RowDivider()
            DatevAccounts(profile)
        }
    })
}

@Composable
private fun DatevMessage(title: String, text: String, tone: Ui2Tone, icon: ImageVector, modifier: Modifier = Modifier) =
    Surface(modifier.fillMaxWidth(), shape = Ui2.shape, color = tone.colors.container, contentColor = tone.colors.content) {
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, Modifier.size(24.dp))
            Column { Text(title, style = MaterialTheme.typography.titleSmall); if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium) }
        }
    }

@Composable
private fun DatevCheckStep(viewModel: ReceiptViewModel, twoColumns: Boolean) {
    val current by viewModel.wizardValidationReport.collectAsStateWithLifecycle()
    val report = current ?: return
    DatevScroll(twoColumns, left = {
        if (report.isValidForExport && report.totalRecords == 0) DatevMessage("Keine Buchungen in der Auswahl", "Es gibt nichts zu prüfen. Ändere die Auswahl oder gib Belege frei.",
            Ui2Tone.Warning, Icons.Outlined.WarningAmber, Modifier.testTag("datev_check"))
        else if (report.isValidForExport) DatevMessage("Vorprüfung erfolgreich!", "Alle ${report.totalRecords} Buchungssätze sind DATEV-konform und freigegeben.",
            Ui2Tone.Success, Icons.Outlined.CheckCircle, Modifier.testTag("datev_check"))
        else DatevMessage("Vorprüfung mit ${report.errors.size} ${if (report.errors.size == 1) "Blocker" else "Blockern"}",
            "Bitte prüfe und bestätige die betroffenen Belege vor dem Export.", Ui2Tone.Danger, Icons.Outlined.WarningAmber, Modifier.testTag("datev_check"))
        Text("Ungeprüfte KI-Vorschläge können nicht als DATEV-Paket exportiert werden.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }, right = {
        Ui2Section("Prüfprotokoll") {
            if (report.errors.isEmpty() && report.warnings.isEmpty()) Text("Keine Hinweise.", style = MaterialTheme.typography.bodyMedium)
            (report.errors.map { it.message to true } + report.warnings.map { it.message to false }).forEachIndexed { index, (message, blocker) ->
                if (index > 0) Ui2RowDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Ui2Badge(if (blocker) "Blocker" else "Warnung", if (blocker) Ui2Tone.Danger else Ui2Tone.Warning)
                    Text(message, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    })
}

@Composable
private fun DatevPreviewStep(viewModel: ReceiptViewModel) {
    val records by viewModel.wizardMappedRecords.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().testTag("datev_records"), contentPadding = PaddingValues(bottom = Ui2.screenPadding), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        item { Text("DATEV EXTF Buchungszeilen (${records.size} ${if (records.size == 1) "Satz" else "Sätze"})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground) }
        if (records.isEmpty()) item { Ui2Card { Text("In der Auswahl ist keine exportierbare Buchung.", style = MaterialTheme.typography.bodyMedium) } }
        items(records) { record ->
            Ui2Card {
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text("${DateFormatUtils.safeFormat(record.belegdatum)} · ${record.belegfeld1}", Modifier.padding(end = 10.dp), style = MaterialTheme.typography.titleSmall)
                    Text("${unitMoney(record.bruttobetrag)} (${record.sollHaben})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        color = if (record.sollHaben == "H") Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurface)
                }
                Text(record.beschreibung, style = MaterialTheme.typography.bodyMedium)
                Text("Konto ${record.sachkonto} → Gegenkonto ${record.gegenkonto} · KOST1: ${record.kost1} · KOST2: ${record.kost2}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DatevPackageStep(viewModel: ReceiptViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val format by viewModel.wizardTargetFormat.collectAsStateWithLifecycle()
    val records by viewModel.wizardMappedRecords.collectAsStateWithLifecycle()
    val report by viewModel.wizardValidationReport.collectAsStateWithLifecycle()
    val possible = report?.isValidForExport == true && records.isNotEmpty()
    DatevScroll(false, left = {
        Ui2Section("Übergabeformat") {
            listOf(Triple("FULL_ZIP", "Vollständiges Steuerberater-Übergabepaket (.zip)", AdvisorPackageStructure.formatDescription),
                Triple("EXTF_CSV", "Reiner EXTF Buchungsstapel (.csv)", "125 Spalten, DATEV-Formatversion 13, ohne digitale Belege.")).forEach { (id, title, text) ->
                Row(Modifier.fillMaxWidth().selectable(format == id, role = Role.RadioButton) { viewModel.setWizardFilters(targetFormat = id) }.padding(vertical = 8.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    RadioButton(format == id, null)
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (!possible) DatevMessage("Export noch nicht möglich", if (records.isEmpty()) "In der Auswahl ist keine exportierbare Buchung." else "Die Vorprüfung enthält noch Blocker.",
            Ui2Tone.Warning, Icons.Outlined.WarningAmber)
        Ui2PrimaryButton(if (format == "EXTF_CSV") "Buchungsstapel jetzt erzeugen" else "DATEV-Exportpaket jetzt erzeugen",
            { scope.launch { viewModel.executeWizardExport(context) } }, Modifier.fillMaxWidth().testTag("datev_create"), enabled = possible)
    })
}

@Composable
private fun DatevResultStep(viewModel: ReceiptViewModel, twoColumns: Boolean, onHistory: () -> Unit) {
    val context = LocalContext.current
    val runs by viewModel.allAuditRuns.collectAsStateWithLifecycle()
    val last by viewModel.lastExportResult.collectAsStateWithLifecycle()
    DatevScroll(twoColumns, left = {
        last?.let { result ->
            val csv = result.mimeType == "text/csv"
            val ready = csv || result.advisorStatus == "BEREIT FÜR STEUERBERATER"
            DatevMessage(if (csv) "Buchungsstapel erfolgreich erstellt!" else if (ready) "Exportpaket erfolgreich erstellt!" else "Paket technisch erstellt – fachlich noch nicht bereit",
                if (ready) "" else "Paketstatus: ${result.advisorStatus}. Die Belege werden erst bei fachlicher Freigabe als exportiert markiert.",
                if (ready) Ui2Tone.Success else Ui2Tone.Warning, if (ready) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber)
            Ui2Section("Details") {
                Ui2FactRow("Export-ID", result.exportId)
                Ui2FactRow("Datei", result.outputFile.name)
                Ui2FactRow("Datensätze", result.totalRecords.toString())
                Ui2FactRow("Summe", unitMoney(result.totalAmountEur))
                Ui2FactRow("SHA-256", result.sha256Checksum)
            }
            Ui2PrimaryButton(if (csv) "CSV Teilen / Speichern" else "DATEV Paket Teilen / Speichern", {
                val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".provider", result.outputFile)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = result.mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, if (csv) "DATEV Buchungsstapel teilen" else "DATEV Exportpaket teilen"))
            }, Modifier.fillMaxWidth().testTag("datev_share_output"), enabled = ready, icon = Icons.Outlined.Share)
        }
    }, right = { DatevAuditPreview(runs, onHistory) })
}
