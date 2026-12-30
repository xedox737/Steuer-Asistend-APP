package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.app.immobilien.AnlegeSchritt
import com.example.app.immobilien.EinheitEntwurf
import com.example.app.immobilien.ImmobilieAnlegen
import com.example.app.immobilien.ImmobilienEntwurf
import com.example.app.immobilien.ImmobilienFeld
import com.example.data.Loan
import com.example.data.PropertyMetadata

private const val UNIT_SEPARATOR = "\u001E"
private const val PART_SEPARATOR = "\u001F"

/** Einheiten stehen in einem einzigen Text, damit auch sehr viele in den gesicherten Gerätezustand passen. */
internal fun ImmobilienEntwurf.toSaved(): List<String> = listOf(
    propertyId, schritt.name, name, objektart, strasse, plz, ort, kaufdatum, kaufpreis, baujahr, wohnflaeche,
    grundstuecksflaeche, einheitenzahl, darlehen, bank, darlehensbetrag, gebaeudeanteil, bodenanteil,
    einheiten.joinToString(UNIT_SEPARATOR) { listOf(it.name, it.lage, it.flaeche).joinToString(PART_SEPARATOR) }
)

internal fun savedPropertyDraft(v: List<String>) = ImmobilienEntwurf(
    v[0], AnlegeSchritt.valueOf(v[1]), v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12], v[13], v[14],
    v[15], v[16], v[17], v[18].split(UNIT_SEPARATOR).map { unit ->
        val parts = unit.split(PART_SEPARATOR)
        EinheitEntwurf(parts[0], parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" })
    }
)

/** Entwurf der neuen Immobilie; übersteht Drehen und das Beenden der App im Hintergrund. */
@Composable
internal fun rememberPropertyDraft(): MutableState<ImmobilienEntwurf> = rememberSaveable(
    stateSaver = listSaver(save = { it.toSaved() }, restore = { savedPropertyDraft(it) })
) { mutableStateOf(ImmobilienEntwurf.neu()) }

/** Seite „Neue Immobilie“ in fünf Schritten. Prüfung und Zusammenbau der Daten liegen in [ImmobilieAnlegen]. */
@Composable
internal fun PropertyCreationWizard(
    onDismiss: () -> Unit,
    onSave: (PropertyMetadata, List<WohneinheitStatus>, Loan?) -> Unit,
    draftState: MutableState<ImmobilienEntwurf> = rememberPropertyDraft()
) {
    var draft by draftState
    val dateFields = rememberDateFieldValidation()
    var errors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // Feld, zu dem nach einer fehlgeschlagenen Prüfung einmalig gescrollt wird.
    var jumpTo by remember { mutableStateOf<String?>(null) }
    var discardRequested by rememberSaveable { mutableStateOf(false) }
    val listState = key(draft.schritt) { rememberLazyListState() }

    fun show(found: Map<String, String>) { errors = found; jumpTo = found.keys.firstOrNull() }
    fun edit(field: String, changed: ImmobilienEntwurf) { errors = errors - field; draft = changed }
    fun close() { if (draft.geaendert || !dateFields.isValid) discardRequested = true else onDismiss() }
    fun back() {
        if (draft.schritt == AnlegeSchritt.OBJEKT) close() else { errors = emptyMap(); draft = draft.zurueck() }
    }
    fun next() {
        // Das Datumsfeld meldet eine unvollständige Eingabe selbst; der Entwurf kennt nur gültige Daten.
        val found = draft.fehler()
        if (draft.schritt == AnlegeSchritt.OBJEKT && !dateFields.isValid) { show(found.ifEmpty { mapOf(ImmobilienFeld.KAUFDATUM to "") }); return }
        if (found.isNotEmpty()) { show(found); return }
        errors = emptyMap()
        if (draft.schritt != AnlegeSchritt.STEUERWERTE) { draft = draft.weiter(); return }
        when (val result = ImmobilieAnlegen(onSave)(draft)) {
            is ImmobilieAnlegen.Ergebnis.Ungueltig -> { draft = draft.copy(schritt = result.schritt); show(result.fehler) }
            is ImmobilieAnlegen.Ergebnis.Uebergeben -> draft = ImmobilienEntwurf.neu()
        }
    }

    BackHandler { back() }
    if (discardRequested) AlertDialog(
        onDismissRequest = { discardRequested = false },
        shape = Ui2.shape,
        title = { Text("Entwurf verwerfen?") },
        text = { Text("Deine ungespeicherten Angaben werden verworfen.") },
        confirmButton = { TextButton(onClick = {
            discardRequested = false
            draft = ImmobilienEntwurf.neu()
            onDismiss()
        }) { Text("Verwerfen") } },
        dismissButton = { TextButton(onClick = { discardRequested = false }) { Text("Weiter bearbeiten") } }
    )

    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        // Kopf und Knöpfe bleiben stehen, solange daneben genug Platz für die Eingaben ist.
        val pinned = maxHeight.value / LocalDensity.current.fontScale >= 360f
        val header: @Composable () -> Unit = {
            WizardHeader(draft.schritt, ::back, ::close)
        }
        val buttons: @Composable () -> Unit = {
            WizardButtons(if (draft.schritt == AnlegeSchritt.STEUERWERTE) "Immobilie speichern" else "Weiter", ::back, ::next)
        }
        val unitOffset = if (pinned) 0 else 1
        LaunchedEffect(jumpTo) {
            jumpTo?.let(ImmobilienFeld::einheitIndex)?.let { listState.scrollToItem(it + unitOffset) }
        }
        Column(Modifier.widthIn(max = 720.dp + margin * 2).fillMaxSize().padding(horizontal = margin)) {
            if (pinned) header()
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("property_wizard"), listState,
                contentPadding = PaddingValues(bottom = Ui2.spacing),
                verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                // Mit der Tastatur wird es eng und Kopf und Knöpfe rücken in die Liste. Ohne feste Schlüssel entstünde das
                // Eingabefeld dabei neu, verlöre den Fokus und die Tastatur ginge sofort wieder zu.
                if (!pinned) item("header") { header() }
                val form = WizardForm(draft, errors, jumpTo, { jumpTo = null }, ::edit)
                when (draft.schritt) {
                    AnlegeSchritt.OBJEKT -> item("form") { ObjectStep(form, dateFields) }
                    AnlegeSchritt.GEBAEUDE -> item("form") { BuildingStep(form) }
                    AnlegeSchritt.FINANZIERUNG -> item("form") { FinanceStep(form) }
                    AnlegeSchritt.EINHEITEN -> unitItems(form) { errors = emptyMap(); draft = it }
                    AnlegeSchritt.STEUERWERTE -> item("form") { TaxStep(form) }
                }
                if (!pinned) item("buttons") { buttons() }
            }
            if (pinned) Box(Modifier.padding(vertical = Ui2.spacing)) { buttons() }
        }
    }
}

@Composable
private fun WizardHeader(step: AnlegeSchritt, onBack: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.padding(bottom = Ui2.spacing)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Ui2PageHeader("Neue Immobilie", "Schritt ${step.ordinal + 1} von ${AnlegeSchritt.entries.size} · ${step.titel}",
                    onBack, "property_wizard_back")
            }
            IconButton(onCancel, Modifier.offset(x = 12.dp).size(48.dp).testTag("property_wizard_cancel")) {
                Icon(Icons.Default.Close, "Abbrechen", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AnlegeSchritt.entries.forEach {
                Box(Modifier.weight(1f).height(6.dp).background(
                    if (it <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(3.dp)))
            }
        }
    }
}

@Composable
private fun WizardButtons(nextLabel: String, onBack: () -> Unit, onNext: () -> Unit) {
    val back: @Composable (Modifier) -> Unit = { Ui2SecondaryButton("Zurück", onBack, it.testTag("property_wizard_previous")) }
    val next: @Composable (Modifier) -> Unit = { Ui2PrimaryButton(nextLabel, onNext, it.testTag("property_wizard_next")) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth.value >= 260f * LocalDensity.current.fontScale)
            Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                back(Modifier.weight(1f)); next(Modifier.weight(1.9f))
            }
        else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            next(Modifier.fillMaxWidth()); back(Modifier.fillMaxWidth())
        }
    }
}

private class WizardForm(
    val draft: ImmobilienEntwurf,
    val errors: Map<String, String>,
    val jumpTo: String?,
    val onJumped: () -> Unit,
    val edit: (field: String, ImmobilienEntwurf) -> Unit
)

/** Holt das Feld einmalig in den sichtbaren Bereich, wenn die Prüfung dort zuerst gescheitert ist. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.jumpTarget(form: WizardForm, key: String): Modifier {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(form.jumpTo == key) {
        if (form.jumpTo == key) { requester.bringIntoView(); form.onJumped() }
    }
    return bringIntoViewRequester(requester)
}

@Composable
private fun WizardForm.Field(
    value: String,
    label: String,
    key: String = label,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String? = null,
    change: ImmobilienEntwurf.(String) -> ImmobilienEntwurf
) {
    val error = errors[key]
    OutlinedTextField(
        value, { edit(key, draft.change(it)) },
        Modifier.fillMaxWidth().jumpTarget(this, key),
        label = { Text(label) }, placeholder = placeholder?.let { { Text(it) } },
        isError = error != null, supportingText = error?.let { { Text(it, Modifier.fillMaxWidth()) } },
        shape = Ui2.controlShape, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObjectStep(form: WizardForm, dateFields: DateFieldValidation) = Ui2Card {
    val draft = form.draft
    form.Field(draft.name, ImmobilienFeld.NAME, placeholder = "z. B. Mehrfamilienhaus C") { copy(name = it) }
    Text("Objektart", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Ui2.spacing),
        verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        ImmobilienEntwurf.OBJEKTARTEN.forEach { type ->
            Ui2Choice(type, draft.objektart == type, horizontalPadding = 14.dp) { form.edit("Objektart", draft.mitObjektart(type)) }
        }
    }
    form.Field(draft.strasse, ImmobilienFeld.STRASSE) { copy(strasse = it) }
    form.Field(draft.plz, "PLZ") { copy(plz = it) }
    form.Field(draft.ort, "Ort") { copy(ort = it) }
    AppDateField(draft.kaufdatum, { form.edit(ImmobilienFeld.KAUFDATUM, draft.copy(kaufdatum = it)) }, ImmobilienFeld.KAUFDATUM,
        modifier = Modifier.fillMaxWidth().jumpTarget(form, ImmobilienFeld.KAUFDATUM),
        onValidityChange = { dateFields.update("purchaseDate", it) })
    form.Field(draft.kaufpreis, ImmobilienFeld.KAUFPREIS, keyboard = KeyboardType.Decimal) { copy(kaufpreis = it) }
}

@Composable
private fun BuildingStep(form: WizardForm) = Ui2Card {
    val draft = form.draft
    form.Field(draft.baujahr, ImmobilienFeld.BAUJAHR, keyboard = KeyboardType.Number) { copy(baujahr = it) }
    form.Field(draft.wohnflaeche, ImmobilienFeld.WOHNFLAECHE, keyboard = KeyboardType.Decimal) { copy(wohnflaeche = it) }
    form.Field(draft.grundstuecksflaeche, ImmobilienFeld.GRUNDSTUECK, keyboard = KeyboardType.Decimal) { copy(grundstuecksflaeche = it) }
    form.Field(draft.einheitenzahl, ImmobilienFeld.ANZAHL, keyboard = KeyboardType.Number) { copy(einheitenzahl = it) }
}

@Composable
private fun FinanceStep(form: WizardForm) = Ui2Section("Finanzierung (optional)") {
    val draft = form.draft
    form.Field(draft.darlehen, "Darlehensbezeichnung") { copy(darlehen = it) }
    form.Field(draft.bank, "Bank") { copy(bank = it) }
    form.Field(draft.darlehensbetrag, ImmobilienFeld.DARLEHENSBETRAG, keyboard = KeyboardType.Decimal) { copy(darlehensbetrag = it) }
}

private fun LazyListScope.unitItems(form: WizardForm, onUnits: (ImmobilienEntwurf) -> Unit) {
    val draft = form.draft
    val units = draft.sichtbareEinheiten
    items(units.size, key = { "unit-$it" }) { index ->
        val unit = units[index]
        Ui2Section("Einheit ${index + 1}") {
            form.Field(unit.name, "Name", ImmobilienFeld.einheitName(index)) { value -> mitEinheit(index) { it.copy(name = value) } }
            form.Field(unit.lage, "Lage / Bezeichnung", "einheit-$index-lage") { value -> mitEinheit(index) { it.copy(lage = value) } }
            form.Field(unit.flaeche, "Wohnfläche m²", ImmobilienFeld.einheitFlaeche(index), KeyboardType.Decimal) { value ->
                mitEinheit(index) { it.copy(flaeche = value) }
            }
            if (units.size > 1) TextButton({ onUnits(draft.einheitEntfernen(index)) },
                Modifier.testTag("property_wizard_remove_$index")) { Text("Einheit entfernen") }
        }
    }
    if (units.size < PropertyFormInput.MAX_CREATION_UNITS) item("add-unit") {
        Ui2SecondaryButton("Einheit hinzufügen", { onUnits(draft.einheitHinzufuegen()) },
            Modifier.fillMaxWidth().testTag("property_wizard_add_unit"), icon = Icons.Default.Add)
    }
}

@Composable
private fun TaxStep(form: WizardForm) {
    val draft = form.draft
    Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
        Ui2Card {
            form.Field(draft.gebaeudeanteil, ImmobilienFeld.GEBAEUDEANTEIL, keyboard = KeyboardType.Decimal) { copy(gebaeudeanteil = it) }
            form.Field(draft.bodenanteil, ImmobilienFeld.BODENANTEIL, keyboard = KeyboardType.Decimal) { copy(bodenanteil = it) }
            Text("AfA und Sanierungsprüfung findest du anschließend am Objekt.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val check = remember(draft.einheiten, draft.einheitenzahl, draft.wohnflaeche) { draft.flaechenabgleich() }
        Ui2Card(Modifier.testTag("property_wizard_areas")) {
            Text(check.vergleich, style = MaterialTheme.typography.bodyMedium)
            check.hinweis?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Ui2Tone.Warning.colors.content)
            }
        }
    }
}
