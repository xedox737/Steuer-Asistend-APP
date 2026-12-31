package com.example.assistent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.*
import com.example.api.ReceiptAnalysisProvider
import com.example.assistent.regeln.Antwort
import com.example.assistent.regeln.Aufgabe
import com.example.assistent.regeln.Freiheit
import com.example.assistent.regeln.Bereich
import com.example.assistent.regeln.Vorschau
import com.example.assistent.regeln.Zeile
import com.example.assistent.regeln.Zeilenart
import com.example.assistent.regeln.Ziel

/** Alles, was die App vom Assistenten zeigt. Er antwortet ohne KI und ändert nur, was der Nutzer als Vorschlag bestätigt. */
internal object AssistentModul : AssistentVertrag {
    override fun starten(zugang: AssistentZugang): AssistentSitzung = Sitzung(zugang)

    /** Violetter Knopf im Kopfbereich jeder Seite. */
    @Composable
    override fun Knopf(viewModel: ReceiptViewModel, tablet: Boolean) {
        if (!LocalDarstellung.current.assistent) return
        val open = viewModel.assistent.stand.collectAsStateWithLifecycle().value.offen
        val colors = Ui2Tone.Ai.colors
        val done = selfDone(viewModel)
        Surface({ viewModel.assistent.oeffnen(!open) }, Modifier.padding(end = (if (tablet) Ui2.screenPaddingTablet else Ui2.screenPadding) - 4.dp).size(48.dp).testTag("assistant_button"),
            shape = RoundedCornerShape(14.dp), color = colors.content, contentColor = colors.container) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.AutoAwesome, if (open) "Assistent schließen" else if (done > 0) "Assistent öffnen, ${doneText(done)}" else "Assistent öffnen", Modifier.size(24.dp))
                // Damit nichts unbemerkt geändert wird.
                if (done > 0 && !open) Badge(Modifier.align(Alignment.TopEnd).padding(4.dp).testTag("assistant_button_done"), containerColor = colors.container, contentColor = colors.content) { Text(if (done > 99) "99+" else "$done") }
            }
        }
    }

    @Composable
    override fun Selbststaendigkeit(viewModel: ReceiptViewModel) = AutonomyChoices(viewModel)
    @Composable
    override fun SelbststaendigkeitGrenzen(viewModel: ReceiptViewModel) = AutonomyLimits()

    /** Dieselbe Liste wie im Assistenten, für die KI-Einstellungen. */
    @Composable
    override fun Protokoll(viewModel: ReceiptViewModel) {
        val talk = viewModel.assistent
        ChangeLog(talk.aenderungen?.eintraege?.collectAsStateWithLifecycle()?.value.orEmpty(), talk.stand.collectAsStateWithLifecycle().value, talk, viewModel.assistentSelbst::angesehen) { openTarget(viewModel, it) }
    }

    /** Auf breiten Fenstern eine Leiste neben der Seite, sonst ein Blatt darüber. Die Seite dahinter bleibt, wie sie ist. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Bereich(viewModel: ReceiptViewModel, screenWidthDp: Int, rail: Boolean) {
        val state by viewModel.assistent.stand.collectAsStateWithLifecycle()
        if (!state.offen || !LocalDarstellung.current.assistent) return
        val close = { viewModel.assistent.oeffnen(false) }
        if (rail && assistantBeside(screenWidthDp)) Row(Modifier.width((screenWidthDp * .31f).coerceIn(340f, 460f).dp).fillMaxHeight()) {
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Surface(Modifier.weight(1f).fillMaxHeight(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
                AssistantContent(viewModel, state, close, onLeave = {}, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)).padding(top = 12.dp))
            }
        } else ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), sheetMaxWidth = 640.dp,
            // Ab Android 16 finge das Blatt „Zurück“ sonst ab, bevor Menü, Protokoll oder Vorschau es sehen.
            properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
            containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
            BackHandler(onBack = close)
            AssistantContent(viewModel, state, close, onLeave = close, Modifier.fillMaxHeight(.94f).imePadding())
        }
    }
}

/** Darunter bliebe der Seite neben der Leiste zu wenig Platz. */
internal fun assistantBeside(screenWidthDp: Int) = screenWidthDp >= 840

private const val SHOWN = 20

@Composable
private fun AssistantContent(viewModel: ReceiptViewModel, state: AssistentStand, onClose: () -> Unit, onLeave: () -> Unit, modifier: Modifier) {
    val talk = viewModel.assistent
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val ai by viewModel.aiProviderState.collectAsStateWithLifecycle()
    val helps = KiAnschluss.hilftBeiFragen(ai)
    val cloud = KiAnschluss.cloudFuerFragen(ai)
    var input by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val ask = { text: String -> if (text.isNotBlank()) { focus.clearFocus(); input = ""; talk.fragen(text) } }
    val history = talk.aenderungen?.eintraege?.collectAsStateWithLifecycle()?.value.orEmpty()
    val screen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val transactionId by viewModel.shownBankTransactionId.collectAsStateWithLifecycle()
    val documentId by viewModel.shownDocumentId.collectAsStateWithLifecycle()
    val receiptId by viewModel.selectedReceiptDetailId.collectAsStateWithLifecycle()
    val open = { target: Ziel -> onLeave(); openTarget(viewModel, target) }
    val freedom = viewModel.assistentSelbst.stand.collectAsStateWithLifecycle().value.freiheiten
    fun may(task: Aufgabe) = freedom[task] != Freiheit.AUS
    val scroll = rememberScrollState()
    BackHandler(state.vorschau != null, talk::nichtSenden)
    BackHandler(state.protokollOffen) { talk.protokoll(false) }
    // Nach „Ändern“ soll die Karte stehen bleiben, wo sie ist.
    LaunchedEffect(state.frage, state.antwort?.text, state.antwort != null, state.vorschau != null, state.protokollOffen) { scroll.scrollTo(0) }

    Column(modifier.testTag("assistant").padding(horizontal = Ui2.screenPadding).padding(bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Ui2IconTile(Icons.Outlined.AutoAwesome, Ui2Tone.Ai.colors)
            Column(Modifier.weight(1f)) {
                Text("Assistent", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                if (helps || cloud != null) Ui2Badge(ai.provider.titel, Ui2Tone.Ai, Modifier.testTag("assistant_ai")) else Text("Fragen, finden, zuordnen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.frage != null || state.protokollOffen) IconButton(talk::zumAnfang, Modifier.testTag("assistant_start")) { Icon(Icons.AutoMirrored.Outlined.List, "Neue Frage und letzte Fragen") }
            IconButton(onClose, Modifier.testTag("assistant_close")) { Icon(Icons.Outlined.Close, "Assistent schließen") }
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).testTag("assistant_scroll"), Arrangement.spacedBy(10.dp)) {
            if (properties.size > 1 && !state.protokollOffen) {
                val names = listOf("" to "Alle Immobilien") + properties.map { it.propertyId to it.name.ifBlank { it.adresse } }
                Ui2PropertyPicker(names.firstOrNull { it.first == state.propertyId }?.second ?: "Alle Immobilien", "Dafür gelten die Antworten", names, state.propertyId, "assistant_property", talk::immobilie)
            }
            val question = state.frage
            if (state.protokollOffen) ChangeLog(history, state, talk, viewModel.assistentSelbst::angesehen, open)
            else if (question == null) {
                val done = selfDone(viewModel)
                if (done > 0) Suggestion(Icons.Outlined.TaskAlt, "${doneText(done)} – ansehen", "assistant_self_done") { talk.protokoll(true) }
                Bubble { Text("Ich suche in deinen Daten und im Gedächtnis und rechne Summen aus. Belege und Bankbuchungen ordne ich auf Wunsch zu, Fristen aus Dokumenten trage ich als Aufgabe ein; ${if (Freiheit.SELBST in freedom.values) "ohne Nachfrage nur, was du unter „Selbstständigkeit“ erlaubt hast" else "geändert wird erst, wenn du es übernimmst"}. " +
                    if (helps) "Verstehe ich dich nicht, hilft die lokale KI. Rechnen macht immer die App, und nichts verlässt das Gerät."
                    else if (cloud != null) "Verstehe ich dich nicht, kannst du ${cloud.titel} dazuholen. Vorher siehst du genau, was gesendet wird. Rechnen macht immer die App." else "Dafür brauche ich keine KI, und nichts verlässt das Gerät.", style = MaterialTheme.typography.bodyMedium) }
                if (may(Aufgabe.BELEGE) && screen == AppScreen.RECEIPT_DETAIL && receiptId != null) Suggestion(Icons.Outlined.Sell, "Diesen Beleg zuordnen") { ask("Diesen Beleg zuordnen") }
                if (may(Aufgabe.BUCHUNGEN) && screen == AppScreen.BANK) (if (transactionId != null) "Diese Buchung zuordnen" else "Vorschläge für offene Buchungen").let { text -> Suggestion(Icons.Outlined.AccountBalance, text, "assistant_suggestion_bank") { ask(text) } }
                if (may(Aufgabe.FRISTEN) && (documentId != null || screen == AppScreen.DOCUMENTS)) (if (documentId != null) "Fristen in diesem Dokument" else "Fristen aus Dokumenten vorschlagen").let { text -> Suggestion(Icons.Outlined.CalendarMonth, text, "assistant_suggestion_document") { ask(text) } }
                val year = remember { java.time.LocalDate.now().year }
                listOf(Icons.Outlined.Payments to "Welche Mieten sind offen?", Icons.Outlined.CalendarMonth to "Was steht als Nächstes an?", Icons.Outlined.ReceiptLong to "Welche Rechnungen fehlen?",
                    Icons.Outlined.Calculate to "Was habe ich $year ausgegeben?", Icons.Outlined.Description to "Belege ohne Zuordnung").forEach { (icon, text) -> Suggestion(icon, text) { ask(text) } }
                Suggestion(Icons.Outlined.Psychology, "Im Gedächtnis nachsehen") { open(Ziel.Seite(com.example.assistent.regeln.Bereich.GEDAECHTNIS)) }
                if (history.isNotEmpty()) Suggestion(Icons.Outlined.History, "Was geändert wurde", "assistant_history") { talk.protokoll(true) }
                if (state.zuletzt.isNotEmpty()) {
                    Text("Zuletzt gefragt", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.zuletzt.forEachIndexed { index, text -> Suggestion(Icons.Outlined.Search, text, "assistant_recent_$index") { ask(text) } }
                }
                if (KiAnschluss.vorhanden && !ai.ready) Ui2Card {
                    Ui2ListRow("KI einrichten", Modifier.testTag("assistant_ai_setup"), "Öffnet die KI-Einstellungen", Icons.Outlined.Tune, Ui2Tone.Info, onClick = { onLeave(); viewModel.openSettingsPage("ki") })
                }
            } else {
                Surface(Modifier.align(Alignment.End).padding(start = 40.dp).testTag("assistant_question"), shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp), color = MaterialTheme.colorScheme.primary) {
                    Text(question, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
                }
                val answer = state.antwort
                val preview = state.vorschau
                if (answer != null && preview != null && cloud != null && state.angebot == cloud) SendPreview(preview, cloud.titel, talk)
                else if (answer == null) Bubble {
                    val waiting = state.wartetAuf != null
                    val local = state.wartetAuf == ReceiptAnalysisProvider.LOKAL
                    Text(if (waiting) "${if (local) "Die lokale KI" else state.wartetAuf?.titel} überlegt, was du meinst …" else "Ich sehe nach …", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                    if (waiting) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().testTag("assistant_ai_waiting"), color = Ui2Tone.Ai.colors.content, trackColor = Ui2Tone.Ai.colors.container)
                        if (local) Text("Beim ersten Mal lädt sie noch, das dauert etwas länger.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(talk::ohneKi, Modifier.testTag("assistant_skip")) { Text("Ohne KI antworten") }
                    }
                } else {
                    AnswerCards(answer, open)
                    ProposalCards(viewModel, answer, state, talk, open)
                    if (answer.weiter.isNotEmpty()) Suggestion(Icons.Outlined.Sell, answer.weiter, "assistant_next") { ask(answer.weiter) }
                    if (cloud != null && state.angebot == cloud) Ui2Card {
                        Ui2ListRow("Mit ${cloud.titel} verstehen", Modifier.testTag("assistant_ask_cloud"), "Du siehst vorher, was gesendet wird", Icons.Outlined.AutoAwesome, Ui2Tone.Ai, onClick = { talk.vorschauen() })
                    }
                }
            }
        }
        if (state.vorschau != null && cloud != null && state.angebot == cloud) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Ui2PrimaryButton("An ${cloud.titel} senden", talk::senden, Modifier.fillMaxWidth().testTag("assistant_send_cloud"), icon = Icons.AutoMirrored.Outlined.Send)
            Ui2SecondaryButton("Nicht senden", talk::nichtSenden, Modifier.fillMaxWidth().testTag("assistant_send_cancel"))
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f).testTag("assistant_input"), placeholder = { Text("Frage oder Auftrag …") }, shape = CircleShape, maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { ask(input) }))
            FilledIconButton({ ask(input) }, Modifier.size(52.dp).testTag("assistant_send"), enabled = input.isNotBlank()) { Icon(Icons.AutoMirrored.Outlined.Send, "Fragen") }
        }
    }
}

/** „An … senden?“ nach Vorlage: der genaue Text, was auf dem Gerät bleibt und Wörter, die sich noch verdecken lassen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SendPreview(preview: Vorschau, name: String, talk: AssistentGespraech) {
    var all by rememberSaveable { mutableStateOf(false) }
    val violet = SpanStyle(color = Ui2Tone.Ai.colors.content, fontWeight = FontWeight.Bold)
    fun marked(text: String) = buildAnnotatedString { append(text); Regex("\\[[^\\[\\]]+ \\d+]").findAll(text).forEach { addStyle(violet, it.range.first, it.range.last + 1) } }
    Ui2Card(Modifier.testTag("assistant_preview")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("An $name senden?", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Ui2Badge("Cloud", Ui2Tone.Warning)
        }
        Text(if (all) "Genau das wird gesendet:" else "Dein Text, dazu eine feste Anleitung und die Namen der Standardkategorien:", style = MaterialTheme.typography.bodyMedium)
        Surface(Modifier.fillMaxWidth(), shape = Ui2.controlShape, color = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface) {
            Text(marked(if (all) preview.auftrag else "„${preview.frage}“"), Modifier.padding(12.dp).testTag("assistant_preview_text"), style = if (all) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
        }
        TextButton({ all = !all }, Modifier.testTag("assistant_preview_all")) { Text(if (all) "Nur die Frage zeigen" else "Ganzen Text zeigen") }
    }
    if (preview.woerter.isNotEmpty()) Ui2Card {
        Text("Ist noch ein Name dabei?", style = MaterialTheme.typography.titleSmall)
        Text("Antippen ersetzt das Wort durch einen Platzhalter.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            preview.woerter.forEach { (word, hidden) ->
                FilterChip(hidden, { talk.vorschauen(preview.woerter.filter { it.value != (it.key == word) }.keys) }, { Text(word) }, Modifier.testTag("assistant_hide_$word"),
                    leadingIcon = if (hidden) { { Icon(Icons.Outlined.VisibilityOff, "Verdeckt", Modifier.size(18.dp)) } } else null)
            }
        }
    }
    Ui2Card {
        Text("Bleibt auf dem Gerät", style = MaterialTheme.typography.titleSmall)
        Ui2ListRow("Namen, Adressen, Kontonummern", subtitle = if (preview.ersetzt) "Bekannte sind durch Platzhalter ersetzt" else "In deinem Text habe ich keine erkannt", icon = Icons.Outlined.Lock, tone = Ui2Tone.Success)
        Ui2RowDivider()
        Ui2ListRow("Belege, Buchungen, Dokumente und Notizen", subtitle = "Werden nicht gesendet, gerechnet wird in der App", icon = Icons.Outlined.Description, tone = Ui2Tone.Success)
    }
    Ui2Notice("Prüfe den Text kurz: Einzelne Namen können übersehen werden.", Ui2Tone.Warning, Icons.Outlined.Warning, "assistant_preview_hint")
}

internal fun openTarget(viewModel: ReceiptViewModel, target: Ziel) = when (target) {
    is Ziel.Beleg -> viewModel.openReceiptDetail(target.id)
    is Ziel.Buchung -> viewModel.openBankTransactionDetails(target.id)
    is Ziel.Dokument -> viewModel.openManagedDocument(target.id)
    is Ziel.Seite -> when (target.bereich) {
        Bereich.MIETEN -> viewModel.setScreen(AppScreen.RENT_OVERVIEW)
        Bereich.BELEGE -> viewModel.setScreen(AppScreen.RECEIPTS_LIST)
        Bereich.BANK -> viewModel.setScreen(BankModul.bereich)
        Bereich.IMMOBILIEN -> viewModel.setScreen(AppScreen.PROPERTIES)
        Bereich.DOKUMENTE -> viewModel.setScreen(AppScreen.DOCUMENTS)
        Bereich.GEDAECHTNIS -> viewModel.openSettingsPage("gehirn")
    }
}

@Composable
private fun Bubble(content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp),
    color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Suggestion(icon: ImageVector, text: String, tag: String = "assistant_suggestion_$text", onClick: () -> Unit) = Surface(onClick, Modifier.fillMaxWidth().testTag(tag), shape = Ui2.controlShape,
    color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface, border = BorderStroke(1.dp, Ui2Tone.Ai.colors.content.copy(alpha = .3f))) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = Ui2Tone.Ai.colors.content)
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun AnswerCards(answer: Antwort, open: (Ziel) -> Unit) {
    var all by rememberSaveable(answer) { mutableStateOf(false) }
    Bubble {
        // Bei Vorschlägen stehen hier nur die Belege, zu denen keiner passt.
        Column(Modifier.testTag("assistant_answer").semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
            if (answer.verstanden.isNotBlank()) Text(answer.verstanden, Modifier.testTag("assistant_understood"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            answer.zahl?.let { Text(LedgerPresentation.money(it), Modifier.testTag("assistant_sum"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold) }
            Text(answer.text, style = MaterialTheme.typography.bodyMedium)
        }
        (if (all) answer.zeilen else answer.zeilen.take(SHOWN)).forEachIndexed { index, row ->
            if (index > 0) Ui2RowDivider()
            AnswerRow(row, "assistant_row_$index", open)
        }
        if (!all && answer.zeilen.size > SHOWN) TextButton({ all = true }, Modifier.testTag("assistant_all")) { Text("Alle ${answer.zeilen.size} anzeigen") }
        val foot = listOf(answer.fuss, if (answer.mitKi.isNotEmpty()) "${if (answer.mitKi == ReceiptAnalysisProvider.LOKAL.titel) "Die lokale KI" else answer.mitKi} hat nur beim Verstehen geholfen." else "").filter(String::isNotEmpty).joinToString(" ")
        if (foot.isNotEmpty()) Text(foot, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    answer.hinweise.forEachIndexed { index, row -> Ui2Card { AnswerRow(row, "assistant_hint_$index", open, Ui2Tone.Warning) } }
}

@Composable
private fun AnswerRow(row: Zeile, tag: String, open: (Ziel) -> Unit, tone: Ui2Tone = Ui2Tone.Neutral) {
    val target = row.ziel
    Ui2ListRow(row.titel, Modifier.testTag(tag), row.untertitel, if (row.art == Zeilenart.HINWEIS && target == null) null else icon(row.art), tone, onClick = target?.let { { open(it) } },
        trailing = row.betrag?.let { { Text(LedgerPresentation.money(it), style = MaterialTheme.typography.titleSmall) } })
}

private fun icon(kind: Zeilenart): ImageVector = when (kind) {
    Zeilenart.BELEG -> Icons.Outlined.Description
    Zeilenart.BUCHUNG -> Icons.Outlined.AccountBalance
    Zeilenart.MIETE -> Icons.Outlined.Payments
    Zeilenart.REGELMAESSIG -> Icons.Outlined.EventRepeat
    Zeilenart.AUFGABE -> Icons.Outlined.Checklist
    Zeilenart.DOKUMENT -> Icons.Outlined.Folder
    Zeilenart.NOTIZ -> Icons.Outlined.EditNote
    Zeilenart.GELERNTES -> Icons.Outlined.Psychology
    Zeilenart.VORWISSEN -> Icons.Outlined.MenuBook
    Zeilenart.IMMOBILIE -> Icons.Outlined.HomeWork
    Zeilenart.HINWEIS -> Icons.Outlined.Warning
}
