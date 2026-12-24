@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.BankAccount
import com.example.data.BankLearningRule
import com.example.data.BankRuleDirection
import com.example.data.BankRuleSource
import com.example.data.BankRuleState
import com.example.data.BankRuleType
import com.example.data.PropertyMetadata
import java.time.Instant

internal enum class BankRuleTab(val label: String, val empty: String) {
    PROPOSED("Vorschläge", "Noch keine Vorschläge. Nach mehreren bestätigten ähnlichen Zuordnungen kann die App eine Regel vorschlagen."),
    ACTIVE("Aktiv", "Keine aktive Regel."),
    INACTIVE("Inaktiv", "Keine deaktivierte Regel.");

    fun matches(rule: BankLearningRule): Boolean = when (this) {
        PROPOSED -> rule.state == BankRuleState.PROPOSED
        ACTIVE -> rule.state == BankRuleState.ACTIVE && rule.enabled
        INACTIVE -> rule.state == BankRuleState.ACTIVE && !rule.enabled
    }
}

/** Namen statt interner IDs; unbekannte IDs bleiben sichtbar. */
internal class BankRuleNames(private val accounts: List<BankAccount>, private val properties: List<PropertyMetadata>, private val units: (PropertyMetadata) -> List<WohneinheitStatus>) {
    fun account(id: String) = if (id.isBlank()) "Alle Konten" else accountOptions().firstOrNull { it.first == id }?.second ?: id
    fun property(id: String) = if (id.isBlank()) "Alle Immobilien" else propertyOptions().firstOrNull { it.first == id }?.second ?: id
    fun unit(propertyId: String, id: String) = if (id.isBlank()) "Alle Einheiten" else unitOptions(propertyId).firstOrNull { it.first == id }?.second ?: id
    fun accountOptions() = accounts.map { it.accountId to it.displayName.ifBlank { "Bankkonto" } }
    fun propertyOptions() = properties.map { it.propertyId to it.name.ifBlank { it.adresse.ifBlank { "Immobilie" } } }
    fun unitOptions(propertyId: String) = properties.firstOrNull { it.propertyId == propertyId }?.let { property ->
        units(property).map { PropertyUnitScopedData.stableUnitId(property.propertyId, it) to it.label.ifBlank { it.name } }
    }.orEmpty()
}

/** „Gelernte Regeln“ nach Vorlage. Regeln verbessern nur Vorschläge, sie buchen nie von selbst. */
@Composable
internal fun BankRulesPage(viewModel: ReceiptViewModel, rules: List<BankLearningRule>, accounts: List<BankAccount>, properties: List<PropertyMetadata>,
    onLearnedKnowledge: (() -> Unit)? = null, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val names = remember(accounts, properties) { BankRuleNames(accounts, properties, viewModel::getWohneinheitenForProperty) }
    var tab by rememberSaveable { mutableStateOf(BankRuleTab.PROPOSED) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var checkingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val shown = rules.filter(tab::matches)
    Ui2Page("Gelernte Regeln", "Buchungsvorschläge aus deinen Umsätzen", onBack, "bank_rules") { twoColumns ->
        val list: @Composable ColumnScope.() -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BankRuleTab.entries.forEach { item ->
                    Ui2Choice("${item.label} (${rules.count(item::matches)})", item == tab, Modifier.testTag("bank_rules_${item.name}"), 14.dp) { tab = item }
                }
            }
            if (shown.isEmpty()) Text(tab.empty, Modifier.testTag("bank_rules_empty"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            shown.forEach { rule ->
                BankRuleCard(rule, names, onCheck = { checkingId = rule.ruleId }, onEdit = { editingId = rule.ruleId },
                    onToggle = { viewModel.setBankRuleEnabled(rule.ruleId, !rule.enabled) },
                    onDelete = { if (rule.state == BankRuleState.PROPOSED) viewModel.rejectBankRule(rule.ruleId) else deletingId = rule.ruleId })
            }
        }
        val actions: @Composable ColumnScope.() -> Unit = {
            Surface(Modifier.fillMaxWidth(), shape = Ui2.controlShape, color = Ui2Tone.Success.colors.container, contentColor = Ui2Tone.Success.colors.content) {
                Row(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Info, null, Modifier.size(20.dp)); Text("Nur Vorschläge, keine automatische Buchung.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Ui2SecondaryButton("Neue Bankregel", { creating = true }, Modifier.fillMaxWidth().testTag("bank_rule_new"), icon = Icons.Default.Add)
            onLearnedKnowledge?.let { Ui2Card { Ui2ListRow("Gelerntes KI-Wissen", subtitle = "Händler-Zuordnungen verwalten", icon = Icons.Outlined.AutoAwesome, tone = Ui2Tone.Ai, onClick = it) } }
        }
        if (twoColumns) Ui2Columns(list, actions) else { list(); actions() }
    }
    fun rule(id: String?) = id?.let { wanted -> rules.firstOrNull { it.ruleId == wanted } }
    rule(checkingId)?.let { rule ->
        AlertDialog({ checkingId = null }, title = { Text("Regel prüfen") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text("Wenn: ${conditionSummary(rule, names)}"); Text("Dann bevorzugen: ${targetSummary(rule)}"); Text(evidence(rule), style = MaterialTheme.typography.bodySmall)
                Text("Die Regel ordnet passende Vorschläge höher ein. Sie bucht nichts selbst.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { Button({ checkingId = null; viewModel.acceptBankRule(rule.ruleId) }) { Text("Regel übernehmen") } },
            dismissButton = { TextButton({ checkingId = null }) { Text("Abbrechen") } })
    }
    rule(deletingId)?.let { rule ->
        AlertDialog({ deletingId = null }, title = { Text("Bankregel löschen?") }, text = { Text("„${rule.displayName}“ wird gelöscht. Buchungen und Zuordnungen bleiben unverändert.") },
            confirmButton = { Button({ deletingId = null; viewModel.deleteBankRule(rule.ruleId) }) { Text("Löschen") } },
            dismissButton = { TextButton({ deletingId = null }) { Text("Abbrechen") } })
    }
    if (creating) BankRuleEditor(null, names, { creating = false }) { if (viewModel.saveBankRule(it)) creating = false }
    rule(editingId)?.let { current ->
        BankRuleEditor(current, names, { editingId = null }) { if (viewModel.saveBankRule(it.copy(source = BankRuleSource.USER_EDITED))) editingId = null }
    }
}

@Composable
private fun BankRuleCard(rule: BankLearningRule, names: BankRuleNames, onCheck: () -> Unit, onEdit: () -> Unit, onToggle: () -> Unit, onDelete: () -> Unit) {
    val proposal = rule.state == BankRuleState.PROPOSED
    Ui2Card(Modifier.testTag("bank_rule_${rule.ruleId}")) {
        Ui2ListRow(rule.displayName, subtitle = "Wenn: ${conditionSummary(rule, names)}", icon = Icons.Outlined.Rule,
            tone = if (rule.enabled || proposal) Ui2Tone.Success else Ui2Tone.Neutral)
        Ui2FactRow("Konto", names.account(rule.accountId))
        Ui2FactRow("Immobilie", names.property(rule.propertyId))
        Ui2FactRow("Einheit", names.unit(rule.propertyId, rule.unitId))
        Ui2FactRow("Bevorzugt", targetSummary(rule))
        Text(evidence(rule), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (rule.rejectionCount > 0) Ui2Badge("${rule.rejectionCount} Ablehnung(en) – Regel prüfen", Ui2Tone.Warning)
        if (proposal) Ui2PrimaryButton("Regel prüfen", onCheck, Modifier.fillMaxWidth())
        else Ui2SecondaryButton(if (rule.enabled) "Deaktivieren" else "Aktivieren", onToggle, Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onEdit) { Text("Bearbeiten") }
            TextButton(onDelete) { Text(if (proposal) "Ablehnen" else "Löschen") }
        }
    }
}

private fun evidence(rule: BankLearningRule) = listOfNotNull("Sicherheit ${rule.confidence} %", "${rule.evidenceCount}× belegt", sourceLabel(rule.source),
    rule.lastMatchedAt.takeIf { it.isNotBlank() }?.let { "letzter Treffer ${com.example.util.DateFormatUtils.safeFormat(it.take(10))}" }).joinToString(" · ")

internal fun conditionSummary(r: BankLearningRule, names: BankRuleNames) = listOfNotNull(
    r.counterpartyPattern.takeIf { it.isNotBlank() }?.let { "Gegenpartei enthält „$it“" },
    r.counterpartyIbanPattern.takeIf { it.isNotBlank() }?.let { "IBAN enthält „$it“" },
    r.purposeTerms.takeIf { it.isNotBlank() }?.let { "Zweck: ${it.replace('|', ',')}" },
    r.amountMin?.let { "ab ${NumberFormatter.format(it)}" }, r.amountMax?.let { "bis ${NumberFormatter.format(it)}" },
    r.accountId.takeIf { it.isNotBlank() }?.let { "Konto ${names.account(it)}" },
    r.propertyId.takeIf { it.isNotBlank() }?.let { "Objekt ${names.property(it)}" },
    r.unitId.takeIf { it.isNotBlank() }?.let { "Einheit ${names.unit(r.propertyId, it)}" },
    when (r.transactionDirection) { BankRuleDirection.EXPENSE -> "nur Ausgaben"; BankRuleDirection.INCOME -> "nur Einnahmen"; else -> null }
).joinToString(" • ").ifBlank { "allgemeine Bankbuchung" }

private fun targetSummary(r: BankLearningRule) = listOfNotNull(
    r.receiptVendorTarget.takeIf { it.isNotBlank() }?.let { "Händler $it" }, r.receiptCategoryTarget.takeIf { it.isNotBlank() }?.let { "Kategorie $it" },
    r.receiptSubcategoryTarget.takeIf { it.isNotBlank() }?.let { "Unterkategorie $it" }, r.paymentMethodTarget.takeIf { it.isNotBlank() }?.let { "Zahlungsart $it" }
).joinToString(" • ").ifBlank { "passende Belege" }

private fun sourceLabel(v: String) = when (v) {
    BankRuleSource.LEARNED_FROM_CONFIRMATIONS -> "Aus Bestätigungen gelernt"
    BankRuleSource.USER_CREATED -> "Vom Nutzer erstellt"
    BankRuleSource.USER_EDITED -> "Vom Nutzer bearbeitet"
    BankRuleSource.IMPORTED -> "Importiert"
    else -> v
}

@Composable
private fun BankRuleEditor(existing: BankLearningRule?, names: BankRuleNames, onDismiss: () -> Unit, onSave: (BankLearningRule) -> Unit) {
    @Composable fun field(initial: String) = rememberSaveable(existing?.ruleId) { mutableStateOf(initial) }
    var name by field(existing?.displayName.orEmpty())
    var counterparty by field(existing?.counterpartyPattern.orEmpty())
    var iban by field(existing?.counterpartyIbanPattern.orEmpty())
    var purpose by field(existing?.purposeTerms.orEmpty())
    var min by field(existing?.amountMin?.let(NumberFieldInput::prefill).orEmpty())
    var max by field(existing?.amountMax?.let(NumberFieldInput::prefill).orEmpty())
    var account by field(existing?.accountId.orEmpty())
    var property by field(existing?.propertyId.orEmpty())
    var unit by field(existing?.unitId.orEmpty())
    var vendor by field(existing?.receiptVendorTarget.orEmpty())
    var category by field(existing?.receiptCategoryTarget.orEmpty())
    var subcategory by field(existing?.receiptSubcategoryTarget.orEmpty())
    var payment by field(existing?.paymentMethodTarget.orEmpty())
    var direction by field(existing?.transactionDirection ?: BankRuleDirection.ANY)
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun save() {
        val low = NumberFieldInput.nonNegative(min, optional = true)
        val high = NumberFieldInput.nonNegative(max, optional = true)
        error = low.error ?: high.error
        if (error != null) return
        if (low.value != null && high.value != null && low.value > high.value) { error = "Die untere Betragsgrenze darf nicht über der oberen liegen."; return }
        val now = Instant.now().toString()
        val title = name.ifBlank { "Bankregel" }
        onSave((existing ?: BankLearningRule("user-rule-${java.util.UUID.randomUUID()}", title)).copy(
            displayName = title, enabled = existing?.enabled ?: true, state = BankRuleState.ACTIVE, ruleType = BankRuleType.COMBINED, transactionDirection = direction,
            counterpartyPattern = counterparty, counterpartyIbanPattern = iban, purposeTerms = purpose.replace(',', '|'), amountMin = low.value, amountMax = high.value,
            accountId = account, propertyId = property, unitId = unit, receiptVendorTarget = vendor, receiptCategoryTarget = category, receiptSubcategoryTarget = subcategory,
            paymentMethodTarget = payment, source = existing?.source ?: BankRuleSource.USER_CREATED, createdAt = existing?.createdAt?.ifBlank { now } ?: now, updatedAt = now))
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (existing == null) "Neue Bankregel" else "Bankregel bearbeiten") }, text = {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).testTag("bank_rule_editor"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            @Composable fun input(value: String, label: String, onValue: (String) -> Unit) =
                OutlinedTextField(value, onValue, Modifier.fillMaxWidth(), label = { Text(label) }, shape = Ui2.controlShape)
            input(name, "Regelname") { name = it }
            input(counterparty, "Gegenpartei enthält") { counterparty = it }
            input(iban, "Gegenpartei-IBAN enthält (optional)") { iban = it }
            input(purpose, "Verwendungszweck enthält") { purpose = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(BankRuleDirection.ANY to "Alle", BankRuleDirection.EXPENSE to "Ausgabe", BankRuleDirection.INCOME to "Einnahme").forEach { (value, label) ->
                    Ui2Choice(label, direction == value, horizontalPadding = 14.dp) { direction = value }
                }
            }
            input(min, "Betrag von") { min = it }
            input(max, "Betrag bis") { max = it }
            Text("Gültigkeitsbereich", style = MaterialTheme.typography.titleSmall)
            BankRuleScope("Konto", names.account(account), "Alle Konten", names.accountOptions()) { account = it }
            BankRuleScope("Immobilie", names.property(property), "Alle Immobilien", names.propertyOptions()) { if (it != property) unit = ""; property = it }
            BankRuleScope("Einheit", names.unit(property, unit), "Alle Einheiten", names.unitOptions(property)) { unit = it }
            Text("Vorschlagsziel", style = MaterialTheme.typography.titleSmall)
            input(vendor, "Händler bevorzugen") { vendor = it }
            input(category, "Kategorie bevorzugen") { category = it }
            input(subcategory, "Unterkategorie bevorzugen") { subcategory = it }
            input(payment, "Zahlungsart vorschlagen") { payment = it }
            Text("Wenn ${counterparty.ifBlank { "Buchung" }} passt, werden passende Belege nur höher priorisiert; es erfolgt keine automatische Buchung oder steuerliche Zuordnung.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = { Button(::save) { Text("Speichern") } }, dismissButton = { OutlinedButton(onDismiss) { Text("Abbrechen") } })
}

@Composable
private fun BankRuleScope(label: String, value: String, all: String, options: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = Ui2.controlShape) {
            Text("$label: $value", Modifier.weight(1f)); Icon(Icons.Default.ExpandMore, null, Modifier.size(20.dp))
        }
        DropdownMenu(open, { open = false }) {
            (listOf("" to all) + options).forEach { (id, name) -> DropdownMenuItem({ Text(name) }, { open = false; onSelect(id) }) }
        }
    }
}
