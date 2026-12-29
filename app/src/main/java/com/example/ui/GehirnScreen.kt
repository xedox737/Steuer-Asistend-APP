package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.belege.BelegText
import com.example.app.gehirn.GehirnEintrag
import com.example.app.gehirn.GehirnStand
import com.example.app.gehirn.Vorwissen
import com.example.app.gehirn.Wissen
import com.example.data.BankLearningRule
import com.example.data.BankRuleSource
import com.example.data.BankRuleState
import com.example.data.Receipt
import com.example.data.RenovationReviewCalculator
import com.example.util.DateFormatUtils

private const val NEW_RULE = "\u0000neu"
private const val PAGE_ROWS = 20

private fun GehirnEintrag.category() = unterkategorie.ifBlank { hauptkategorie }
private fun GehirnEintrag.isIncome() = hauptkategorie == "Miete, Nebenkosten & Kaution" || hauptkategorie == "Sonstige Einnahmen"
private fun times(count: Int) = "$count-mal"

/**
 * Das Gehirn (in der App „Gedächtnis“ genannt) meldet hier Menüeintrag und Seite an; Regeln und Vorwissen stehen in `app/gehirn`. Es kennt das KI-Modul nicht:
 * Ohne KI arbeitet es unverändert weiter, und eine KI bekommt daraus nur, was die App ihr mitgibt.
 */
internal object GehirnModul {
    val menue = Menueeintrag("Gedächtnis", "Gelerntes, eigene Regeln, Vorwissen", Icons.Outlined.Psychology, Ui2Tone.Ai)

    fun kurzstand(entries: List<GehirnEintrag>): String {
        val open = entries.count { it.stand == GehirnStand.PRUEFEN }
        return if (entries.isEmpty()) menue.untertitel else "${entries.size} ${if (entries.size == 1) "Eintrag" else "Einträge"}" + if (open > 0) " · $open zum Prüfen" else ""
    }

    /** Was das Vorwissen zur Kategorie des Belegs sagt; ohne passenden Eintrag bleibt der Platz leer. */
    @Composable
    fun Belegwissen(viewModel: ReceiptViewModel, receipt: Receipt) {
        val recurring by viewModel.wiederkehrend.collectAsStateWithLifecycle()
        val notes by viewModel.notizen.collectAsStateWithLifecycle()
        UnusualAmountNotice(recurring, receipt)
        ReceiptNotes(notes, receipt)
        val summaries by viewModel.renovationSummaries.collectAsStateWithLifecycle()
        val hint = Vorwissen.zumBeleg(receipt.hauptkategorie, receipt.unterkategorie,
            summaries[receipt.propertyId]?.basis?.let { RenovationReviewCalculator.inPeriod(receipt, it) }) ?: return
        Ui2Card(Modifier.testTag("receipt_knowledge")) {
            Ui2ListRow("Gut zu wissen", subtitle = "Aus dem Vorwissen im ${menue.titel}", icon = menue.icon, tone = menue.tone)
            Text(hint.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("${hint.quelle} · Stand ${DateFormatUtils.safeFormat(Vorwissen.STAND)} · Kein Ersatz für eine Steuer- oder Rechtsberatung",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    fun Seite(viewModel: ReceiptViewModel, onBack: () -> Unit) = GehirnPage(viewModel, onBack)
}

/** „Gehirn“ nach Vorlage: Gelerntes, eigene Regeln und Vorwissen. Auf breiten Fenstern steht der Eintrag daneben. */
@Composable
private fun GehirnPage(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val entries by viewModel.learnedRules.collectAsStateWithLifecycle()
    val bankRules by viewModel.bankLearningRules.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    // Aussteller des geöffneten Eintrags oder [NEW_RULE].
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var bank by rememberSaveable { mutableStateOf(false) }
    var recurring by rememberSaveable { mutableStateOf(false) }
    val states = rememberSaveableStateHolder()
    // null: geschlossen, leer: Liste, sonst die ID einer gesuchten Notiz.
    var notes by rememberSaveable { mutableStateOf<String?>(null) }
    notes?.let { start -> return NotizenPage(viewModel, start) { notes = null } }
    if (recurring) return WiederkehrendPage(viewModel) { recurring = false }
    if (bank) {
        val accounts by viewModel.bankAccounts.collectAsStateWithLifecycle()
        BankRulesPage(viewModel, bankRules, accounts, properties) { bank = false }
        return
    }
    val entry = entries.firstOrNull { it.aussteller == selected }
    val open = selected == NEW_RULE || entry != null
    val detail: @Composable ColumnScope.() -> Unit = {
        key(selected, entry?.eigene) { GehirnDetail(viewModel, entry, properties.filter { it.status != "Archiviert" }.map { it.propertyId to it.name.ifBlank { it.adresse } }) { saved ->
            selected = saved?.aussteller
            if (saved != null) tab = if (saved.eigene) 1 else 0
        } }
    }
    BackHandler { if (open) selected = null else onBack() }
    BoxWithConstraints {
        val wide = usesTwoColumns(maxWidth.value - 2 * Ui2.screenPaddingTablet.value, LocalDensity.current.fontScale)
        if (open && !wide) {
            Ui2Page(if (entry == null) "Neue Regel" else if (entry.eigene) "Feste Regel" else "Gelerntes", "Ansehen, ändern oder vergessen",
                { selected = null }, "gehirn_detail") { detail() }
            return@BoxWithConstraints
        }
        states.SaveableStateProvider("list") {
            Ui2Page(GehirnModul.menue.titel, "Hier schaut die App immer zuerst nach", onBack, "gehirn") {
                val list: @Composable ColumnScope.() -> Unit = {
                    GehirnList(viewModel, entries, bankRules, tab, { tab = it; selected = null }, query, { query = it }, selected, { selected = it }, { recurring = true }, { notes = it }) { bank = true }
                }
                if (wide) Ui2Columns(list) {
                    if (open) detail() else Ui2Notice("Tippe links auf einen Eintrag, um ihn anzusehen oder zu ändern.", Ui2Tone.Info, Icons.Outlined.MenuBook, "gehirn_pick")
                } else list()
            }
        }
    }
}

@Composable
private fun ColumnScope.GehirnList(viewModel: ReceiptViewModel, entries: List<GehirnEintrag>, bankRules: List<BankLearningRule>, tab: Int, onTab: (Int) -> Unit,
    query: String, onQuery: (String) -> Unit, selected: String?, onSelect: (String) -> Unit, onRecurring: () -> Unit, onNotes: (String) -> Unit, onBankRules: () -> Unit) {
    fun ownBankRule(rule: BankLearningRule) = rule.source != BankRuleSource.LEARNED_FROM_CONFIRMATIONS
    val notes by viewModel.notizen.collectAsStateWithLifecycle()
    val (rules, learned) = entries.partition { it.eigene }
    val (ownBank, learnedBank) = bankRules.filter { it.state != BankRuleState.REJECTED }.partition(::ownBankRule)
    Ui2SegmentedControl(listOf("Gelernt ${learned.size + learnedBank.size}", "Regeln ${rules.size + ownBank.size}", "${if (LocalDensity.current.fontScale > 1.3f) "Wissen" else "Vorwissen"} ${Vorwissen.belege.size}"), tab, onTab,
        Modifier.testTag("gehirn_tabs"))
    OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().testTag("gehirn_search"), placeholder = { Text("Im Gedächtnis suchen") },
        leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, shape = Ui2.controlShape)
    val wanted = BelegText.norm(query)
    fun hit(vararg texts: String) = wanted.isEmpty() || texts.any { wanted in BelegText.norm(it) }
    if (tab == 2) return KnowledgeList(Vorwissen.belege.filter { hit(it.titel, it.hauptkategorie, *it.beispiele.toTypedArray()) })

    val shown = (if (tab == 0) learned else rules).filter { hit(it.aussteller, it.hauptkategorie, it.unterkategorie) }.sortedBy { it.aussteller.lowercase() }
    val bank = (if (tab == 0) learnedBank else ownBank).filter { hit(it.displayName) }
    val (income, vendors) = shown.partition { it.isIncome() }
    if (tab == 0 && wanted.isEmpty()) Box(Modifier.testTag("gehirn_hint")) {
        SettingsInfo("Was es kann", "Es merkt sich, wie du Belege und Zahlungen einordnest, und schlägt es beim nächsten Mal vor. " +
            "Deine festen Regeln gehen immer vor. Es erkennt auch, was regelmäßig kommt, und erinnert, wenn etwas fehlt. Eigene Notizen kannst du dazuschreiben. Du kannst alles ansehen, ändern oder vergessen. Es arbeitet auch ohne KI.")
    }
    if (tab == 0) CheckCard(shown.filter { it.stand == GehirnStand.PRUEFEN }, viewModel::gehirnEntscheiden)
    if (tab == 0 && wanted.isEmpty()) {
        val recurring by viewModel.wiederkehrend.collectAsStateWithLifecycle()
        val missing = recurring.count { it.fehlt }
        Ui2Card { Ui2ListRow("Regelmäßige Ausgaben", Modifier.testTag("gehirn_recurring"),
            if (missing > 0) "${recurring.size} erkannt · $missing vermutlich offen" else if (recurring.isEmpty()) "Noch nichts erkannt" else "${recurring.size} erkannt",
            Icons.Outlined.EventRepeat, if (missing > 0) Ui2Tone.Warning else Ui2Tone.Ai, onClick = onRecurring)
            Ui2RowDivider()
            Ui2ListRow("Eigene Notizen", Modifier.testTag("gehirn_notes"), if (notes.isEmpty()) "Halte fest, was du dir merken willst" else if (notes.size == 1) "1 Notiz" else "${notes.size} Notizen",
                Icons.Outlined.EditNote, Ui2Tone.Ai, onClick = { onNotes("") }) }
    }
    if (tab == 0 && wanted.isNotEmpty()) notes.filter { hit(it.text, it.haendler) }.takeIf { it.isNotEmpty() }?.let { found ->
        GroupCard("Eigene Notizen", found.size, "gehirn_found_notes") { Rows(found) { NoteRow(it, "") { onNotes(it.id) } } }
    }
    if (tab == 1) {
        Ui2Notice("Feste Regeln gehen immer vor. Die App ändert sie nicht selbst.", Ui2Tone.Info, Icons.Outlined.Lock, "gehirn_rules_hint")
        Ui2SecondaryButton("Regel hinzufügen", { onSelect(NEW_RULE) }, Modifier.fillMaxWidth().testTag("gehirn_add"), icon = Icons.Default.Add)
    }
    GroupCard("Händler und Belege", vendors.size, "gehirn_vendors") {
        if (vendors.isEmpty()) Ui2ListRow(if (wanted.isNotEmpty()) "Nichts gefunden" else if (tab == 0) "Noch nichts gelernt" else "Noch keine feste Regel",
            subtitle = if (wanted.isNotEmpty()) "" else if (tab == 0) "Die App lernt, wenn du Belege speicherst oder korrigierst." else "Lege fest, wie Belege eines Händlers eingeordnet werden.",
            icon = Icons.Outlined.Storefront, tone = Ui2Tone.Neutral)
        Rows(vendors) { EntryRow(it, it.aussteller == selected) { onSelect(it.aussteller) } }
    }
    GroupCard("Bank und Mieter", income.size + bank.size, "gehirn_bank") {
        Rows(income) { EntryRow(it, it.aussteller == selected) { onSelect(it.aussteller) } }
        if (income.isNotEmpty() && bank.isNotEmpty()) Ui2RowDivider()
        Rows(bank) { rule ->
            val (text, tone) = when { rule.state == BankRuleState.PROPOSED -> "prüfen" to Ui2Tone.Warning; rule.enabled -> "aktiv" to Ui2Tone.Success; else -> "aus" to Ui2Tone.Neutral }
            Ui2ListRow(rule.displayName, Modifier.testTag("gehirn_bank_${rule.ruleId}"), "Bankregel · ${times(rule.evidenceCount)} belegt",
                Icons.Outlined.AccountBalance, Ui2Tone.Success, onClick = onBankRules) { Ui2Badge(text, tone) }
        }
        if (income.isNotEmpty() || bank.isNotEmpty()) Ui2RowDivider()
        Ui2ListRow("Bankregeln verwalten", Modifier.testTag("gehirn_bank_rules"), "Prüfen, aktivieren und selbst anlegen", Icons.Outlined.AccountBalance, Ui2Tone.Neutral, onClick = onBankRules)
    }
    if (shown.isNotEmpty() && wanted.isEmpty()) ForgetButton(if (tab == 0) "Alles Gelernte vergessen" else "Alle festen Regeln löschen", "gehirn_clear",
        "${if (shown.size == 1) "Ein Eintrag wird" else "${shown.size} Einträge werden"} gelöscht. Belege und Bankregeln bleiben unverändert.") {
        viewModel.gehirnVergessen(shown.map { it.aussteller }.toSet())
    }
}

/** Einmal Gesehenes; der erste Eintrag wird gleich hier entschieden, danach rückt der nächste nach. */
@Composable
private fun CheckCard(open: List<GehirnEintrag>, onDecide: (String, Boolean) -> Unit) {
    val entry = open.firstOrNull() ?: return
    Ui2Card(Modifier.testTag("gehirn_check")) {
        GroupTitle("Bitte prüfen") { Ui2Badge("${open.size}", Ui2Tone.Warning) }
        Ui2ListRow("${entry.aussteller} = ${entry.category()}?", subtitle = "${times(entry.count)} so gespeichert", icon = Icons.Outlined.HelpOutline, tone = Ui2Tone.Warning)
        Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            Ui2PrimaryButton("Stimmt", { onDecide(entry.aussteller, true) }, Modifier.weight(1f).testTag("gehirn_yes"), icon = Icons.Default.Check)
            Ui2SecondaryButton("Nein", { onDecide(entry.aussteller, false) }, Modifier.weight(1f).testTag("gehirn_no"), icon = Icons.Outlined.Close)
        }
    }
}

@Composable
private fun GroupTitle(title: String, end: @Composable () -> Unit) = Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); end()
}

@Composable
private fun GroupCard(title: String, count: Int, tag: String, content: @Composable ColumnScope.() -> Unit) = Ui2Card(Modifier.testTag(tag)) {
    GroupTitle(title) { Text("$count", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    content()
}

/** Lange Listen zeigen erst einen Teil, damit die Seite flüssig bleibt. */
@Composable
internal fun <T> Rows(items: List<T>, row: @Composable (T) -> Unit) {
    var limit by rememberSaveable { mutableStateOf(PAGE_ROWS) }
    items.take(limit).forEachIndexed { index, item -> if (index > 0) Ui2RowDivider(); row(item) }
    if (items.size > limit) TextButton({ limit += PAGE_ROWS }) { Text("Weitere anzeigen (${items.size - limit})") }
}

private fun badge(stand: GehirnStand) = when (stand) {
    GehirnStand.REGEL -> "fest" to Ui2Tone.Info
    GehirnStand.SICHER -> "sicher" to Ui2Tone.Success
    GehirnStand.PRUEFEN -> "prüfen" to Ui2Tone.Warning
    GehirnStand.KEIN_VORSCHLAG -> "abgelehnt" to Ui2Tone.Neutral
}

@Composable
private fun EntryRow(entry: GehirnEintrag, active: Boolean, onClick: () -> Unit) {
    val (text, tone) = badge(entry.stand)
    Ui2ListRow(entry.aussteller, Modifier.testTag("gehirn_entry_${entry.aussteller}").semantics { if (active) stateDescription = "Geöffnet" },
        entry.category() + if (entry.eigene) "" else " · ${times(entry.count)}", if (entry.eigene) Icons.Outlined.Lock else Icons.Outlined.Description,
        if (active || entry.eigene) Ui2Tone.Info else Ui2Tone.Ai, onClick = onClick) { Ui2Badge(text, tone) }
}

@Composable
private fun KnowledgeList(items: List<Wissen>) {
    Ui2Notice("Mit der App geliefert. Paragrafen im amtlichen Gesetzestext nachgelesen am ${DateFormatUtils.safeFormat(Vorwissen.STAND)}. Kein Ersatz für eine Steuer- oder Rechtsberatung.",
        Ui2Tone.Success, Icons.Default.Check, "gehirn_knowledge_hint")
    if (items.isEmpty()) Text("Nichts gefunden", color = MaterialTheme.colorScheme.onSurfaceVariant)
    items.groupBy { it.hauptkategorie }.forEach { (group, entries) ->
        GroupCard(group, entries.size, "gehirn_knowledge_$group") {
            entries.forEachIndexed { index, item -> if (index > 0) Ui2RowDivider(); KnowledgeRow(item) }
        }
    }
    Ui2Notice("Steuern bei Vermietung, Mietrecht, Verwaltung und Finanzierung folgen in späteren Schritten.", Ui2Tone.Neutral, Icons.Outlined.MenuBook, "gehirn_knowledge_later")
}

@Composable
private fun KnowledgeRow(item: Wissen) {
    var open by rememberSaveable(item.id) { mutableStateOf(false) }
    Ui2ListRow(item.titel, Modifier.testTag("gehirn_knowledge_${item.id}").semantics { stateDescription = if (open) "Aufgeklappt" else "Zugeklappt" },
        item.quelle.ifBlank { item.beispiele.joinToString(", ") }, Icons.Outlined.MenuBook, Ui2Tone.Info, onClick = { open = !open }) {
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
    }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Erkannt an Wörtern wie: ${item.beispiele.joinToString(", ")}", style = MaterialTheme.typography.bodyMedium)
        if (item.hinweis.isNotBlank()) Text(item.hinweis, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Ein Eintrag zum Ansehen und Ändern; ohne [entry] eine neue feste Regel. [onDone] erhält den gespeicherten Eintrag oder null nach dem Vergessen. */
@Composable
private fun ColumnScope.GehirnDetail(viewModel: ReceiptViewModel, entry: GehirnEintrag?, properties: List<Pair<String, String>>, onDone: (GehirnEintrag?) -> Unit) {
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    var vendor by rememberSaveable { mutableStateOf(entry?.aussteller.orEmpty()) }
    var main by rememberSaveable { mutableStateOf(entry?.hauptkategorie.orEmpty()) }
    var sub by rememberSaveable { mutableStateOf(entry?.unterkategorie.orEmpty()) }
    var account by rememberSaveable { mutableStateOf(entry?.kontoNr.orEmpty()) }
    var property by rememberSaveable { mutableStateOf(entry?.propertyId.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val category = rememberUi2Menu()
    fun save(own: Boolean) {
        val wish = GehirnEintrag(vendor.trim(), main, sub, account.trim(), eigene = own, propertyId = property)
        viewModel.gehirnSpeichern(wish, neu = entry == null) { message -> error = message; if (message == null) onDone(wish) }
    }
    Ui2Card(Modifier.testTag("gehirn_form")) {
        if (entry == null) OutlinedTextField(vendor, { vendor = it; error = null }, Modifier.fillMaxWidth().testTag("gehirn_vendor"), label = { Text("Händler") },
            placeholder = { Text("z. B. Bauhaus") }, singleLine = true, shape = Ui2.controlShape)
        else {
            val (text, tone) = badge(entry.stand)
            Ui2ListRow(entry.aussteller, subtitle = if (entry.isIncome()) "Bank und Mieter" else "Händler und Belege", icon = Icons.Outlined.Description, tone = Ui2Tone.Ai) { Ui2Badge(text, tone) }
        }
        Text("Kategorie", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Ui2ChoiceCard(category.open) {
            Ui2ChoiceHeader(Ui2MenuIcons.category, sub.ifBlank { main }.ifBlank { "Bitte wählen" }, "gehirn_category", "Kategorie wählen", category.open,
                if (sub.isBlank()) "" else main, onToggle = category::toggle)
            if (category.open) {
                Ui2RowDivider()
                ReceiptCategoryChoices { newMain, newSub ->
                    main = newMain; sub = newSub; account = ReceiptCategories.getSuggestedKonto(newMain, newSub); error = null; category.close()
                }
            }
        }
        // Eine gelöschte oder archivierte Immobilie bleibt gespeichert, bis der Nutzer neu wählt.
        Ui2Dropdown("Immobilie", property, listOf("") + properties.map { it.first }, { id -> if (id.isEmpty()) "Nicht festgelegt" else properties.firstOrNull { it.first == id }?.second ?: "Nicht mehr aktiv" },
            "gehirn_property", Ui2MenuIcons.property) { property = it }
        OutlinedTextField(account, { account = it }, Modifier.fillMaxWidth().testTag("gehirn_account"), label = { Text("Konto-Nr.") }, singleLine = true, shape = Ui2.controlShape)
    }
    if (entry != null) Ui2Card(Modifier.testTag("gehirn_origin")) {
        Text("Woher weiß die App das?", style = MaterialTheme.typography.titleMedium)
        val date = DateFormatUtils.safeFormat(entry.zuletzt)
        when (entry.stand) {
            GehirnStand.REGEL -> Ui2ListRow("Von dir festgelegt", subtitle = if (date.isBlank()) "" else "Am $date", icon = Icons.Outlined.Lock, tone = Ui2Tone.Info)
            GehirnStand.KEIN_VORSCHLAG -> Ui2ListRow("Von dir abgelehnt", subtitle = "Diese Kategorie wird nicht mehr aus früheren Belegen vorgeschlagen.", icon = Icons.Outlined.Block, tone = Ui2Tone.Neutral)
            else -> Ui2ListRow("${times(entry.count)} so gespeichert oder bestätigt", subtitle = if (date.isBlank()) "" else "Zuletzt am $date", icon = Icons.Outlined.CheckCircle, tone = Ui2Tone.Success)
        }
        val own = receipts.filter { it.aussteller.trim().equals(entry.aussteller, ignoreCase = true) }.sortedByDescending { it.datum }
        if (own.isNotEmpty()) {
            Ui2RowDivider()
            Text(if (own.size == 1) "1 Beleg" else "${own.size} Belege", style = MaterialTheme.typography.titleSmall)
            own.take(3).forEach { Ui2FactRow("${DateFormatUtils.safeFormat(it.datum)} · ${it.unterkategorie.ifBlank { it.hauptkategorie }.ifBlank { "Ohne Kategorie" }}", NumberFormatter.format(it.bruttobetrag)) }
        }
    }
    error?.let { Text(it, Modifier.testTag("gehirn_error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    val ready = vendor.isNotBlank() && main.isNotBlank()
    Ui2PrimaryButton(if (entry == null) "Regel speichern" else "Speichern", { save(entry?.eigene ?: true) }, Modifier.fillMaxWidth().testTag("gehirn_save"), enabled = ready, icon = Icons.Default.Check)
    if (entry?.eigene == false) Ui2SecondaryButton("Als feste Regel übernehmen", { save(true) }, Modifier.fillMaxWidth().testTag("gehirn_as_rule"), enabled = ready, icon = Icons.Outlined.Lock)
    if (entry != null) ForgetButton(if (entry.eigene) "Regel löschen" else "Vergessen", "gehirn_forget",
        "„${entry.aussteller}“ wird aus dem Gedächtnis gelöscht. Deine Belege bleiben unverändert; die App kann daraus weiter Vorschläge machen und markiert sie mit „bitte prüfen“.") {
        viewModel.gehirnVergessen(setOf(entry.aussteller)); onDone(null)
    }
}

@Composable
internal fun ForgetButton(label: String, tag: String, text: String, onConfirm: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton({ asking = true }, Modifier.fillMaxWidth().testTag(tag)) {
        Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
        Text(label, color = MaterialTheme.colorScheme.error)
    }
    if (asking) AlertDialog({ asking = false }, title = { Text("$label?") }, text = { Text(text) },
        confirmButton = { Button({ asking = false; onConfirm() }, Modifier.testTag("${tag}_confirm"),
            colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text("Löschen") } },
        dismissButton = { TextButton({ asking = false }) { Text("Abbrechen") } })
}
