@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.fahrtenbuch.KILOMETERPAUSCHALE
import com.example.app.fahrtenbuch.fahrtvorschlaege
import com.example.data.DistanceEvidence
import com.example.data.KilometerSource
import com.example.data.LogbookDistancePolicy
import com.example.data.LogbookTrip
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.data.RouteDistanceResult
import com.example.data.StandardRoute
import com.example.data.TripRouteMode
import com.example.data.TripRouteNormalizer
import com.example.data.TripStop
import com.example.data.TripStopJson
import com.example.util.DateFormatUtils
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal fun Double.germanKm(): String = if (isFinite() && this >= 0.0) "${GermanNumberInput.formatQuantity(this, minimumDecimals = 1)} km"
    else "Gespeicherte Strecke bitte korrigieren"
private fun String.logbookDate(): String = DateFormatUtils.safeFormat(this)
private fun String.place(): String = substringBefore(',').trim()
private fun count(number: Int, one: String, many: String) = "$number ${if (number == 1) one else many}"

private fun manualTripReceipt() = Receipt(
    aussteller = "Manuelle Fahrt", datum = LocalDate.now().toString(), uhrzeit = "",
    bruttobetrag = 0.0, hauptkategorie = "", unterkategorie = "", kontoNr = "",
    beschreibung = ""
)

/** „Fahrtenbuch“ nach Vorlage. Fahrten, Standardrouten und Vorschläge haben je eine Unterseite. */
@Composable
fun LogbookScreen(viewModel: ReceiptViewModel) {
    val receipts by viewModel.receipts.collectAsStateWithLifecycle()
    val metadata by viewModel.propertyMetadata.collectAsStateWithLifecycle()
    val property = metadata ?: PropertyMetadata()
    val trips by viewModel.logbookTrips.collectAsStateWithLifecycle()
    val routes by viewModel.standardRoutes.collectAsStateWithLifecycle()
    val drafts by viewModel.logbookDrafts.collectAsStateWithLifecycle()
    val suggested = remember(receipts, trips) { fahrtvorschlaege(receipts, trips) }
    var selectedSuggestionId by rememberSaveable { mutableStateOf(-1) }
    var selectedTripId by rememberSaveable { mutableStateOf(-1L) }
    var page by rememberSaveable { mutableStateOf("") }
    // Unterseite merkt sich Suche und Scrollstand, während eine Fahrt offen ist.
    val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

    trips.firstOrNull { it.id == selectedTripId }?.let { trip ->
        LogbookSavedDetail(trip, receipts, viewModel, onBack = { selectedTripId = -1L })
        return
    }
    (if (selectedSuggestionId == 0) manualTripReceipt() else receipts.firstOrNull { it.id == selectedSuggestionId })?.let { receipt ->
        LogbookEntryScreen(receipt, property, viewModel, onBack = { selectedSuggestionId = -1 }, onSaved = { selectedSuggestionId = -1 })
        return
    }
    BackHandler(page.isNotEmpty()) { page = "" }
    pages.SaveableStateProvider(page) {
        when (page) {
            "trips" -> LogbookTripBrowser(trips, onBack = { page = "" }, onOpen = { selectedTripId = it.id })
            "routes" -> StandardRoutesPage(routes, viewModel) { page = "" }
            "suggestions" -> Ui2Page("Fahrtvorschläge", "Belege, zu denen vermutlich eine Fahrt gehört", { page = "" }, "logbook_suggestions") {
                if (suggested.isEmpty()) Ui2Card { Text("Keine offenen Vorschläge.", style = MaterialTheme.typography.bodyMedium) }
                else Ui2Card {
                    suggested.forEachIndexed { index, receipt ->
                        if (index > 0) Ui2RowDivider()
                        Ui2ListRow("${property.wohnort.place().ifBlank { "Wohnort" }} → ${receipt.aussteller}", Modifier.testTag("logbook_suggestion_${receipt.id}"),
                            "${receipt.datum.logbookDate()} · ${if (receipt.beschreibung.isNotBlank()) "Material einkaufen" else "Fahrt zu ${receipt.aussteller}"}",
                            Icons.Outlined.AutoAwesome, Ui2Tone.Ai, onClick = { selectedSuggestionId = receipt.id })
                    }
                }
            }
            else -> LogbookOverview(viewModel, property, trips, routes.size, suggested.size, drafts,
                onTrip = { selectedTripId = it }, onEntry = { selectedSuggestionId = it }, onPage = { page = it })
        }
    }
}

@Composable
private fun LogbookOverview(viewModel: ReceiptViewModel, property: PropertyMetadata, trips: List<LogbookTrip>, routes: Int, suggestions: Int,
    drafts: Map<String, String>, onTrip: (Long) -> Unit, onEntry: (Int) -> Unit, onPage: (String) -> Unit) =
    Ui2Page("Fahrtenbuch", "Geschäftsfahrten zu deinen Immobilien", rememberSystemBack(), "logbook_overview") { twoColumns ->
        val active = trips.filter { it.cancelledAt.isBlank() }
        val units by viewModel.wohneinheitenStatus.collectAsStateWithLifecycle()
        val left: @Composable ColumnScope.() -> Unit = {
            val name = property.name.ifBlank { property.adresse.ifBlank { "Keine Immobilie" } }
            val let = units.count { it.status == "Vermietet" }
            Ui2Card {
                Ui2ListRow(name, subtitle = property.adresse.takeIf { it != name }.orEmpty(), icon = Icons.Outlined.Apartment)
                if (units.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Ui2Badge(count(units.size, "Einheit", "Einheiten"), Ui2Tone.Success)
                    Ui2Badge("$let vermietet", Ui2Tone.Success)
                    if (units.size > let) Ui2Badge("${units.size - let} vakant", Ui2Tone.Warning)
                }
            }
            LogbookRouteCard(property.wohnort.ifBlank { "Wohnort" }, 0, name)
            val month = YearMonth.now()
            val monthly = active.filter { it.date.startsWith(month.toString()) }
            Ui2Section("${month.month.getDisplayName(TextStyle.FULL, Locale.GERMANY)} ${month.year}", Modifier.testTag("logbook_month")) {
                Ui2FactRow("Fahrten", monthly.size.toString())
                Ui2FactRow("Strecke", monthly.sumOf { it.taxDistanceKm }.germanKm())
                Ui2FactRow("Werbungskosten", unitMoney(monthly.sumOf { it.taxDistanceKm } * KILOMETERPAUSCHALE))
            }
            LogbookDraftCards(drafts, viewModel, onEntry)
        }
        val right: @Composable ColumnScope.() -> Unit = {
            active.firstOrNull()?.let { trip ->
                Ui2Section("Letzte Fahrt") {
                    Ui2ListRow(trip.taxDistanceKm.germanKm(), Modifier.testTag("logbook_last_trip"), "${trip.date.logbookDate()} · ${trip.purpose}",
                        Icons.Outlined.DirectionsCar, onClick = { onTrip(trip.id) })
                }
            }
            Ui2PrimaryButton("Neue Fahrt", { onEntry(0) }, Modifier.fillMaxWidth().testTag("logbook_new"), icon = Icons.Default.Add)
            Ui2Card {
                Ui2ListRow("Alle Fahrten", Modifier.testTag("logbook_all"), count(trips.size, "Eintrag", "Einträge"), Icons.AutoMirrored.Outlined.List, Ui2Tone.Success, onClick = { onPage("trips") })
                Ui2RowDivider()
                Ui2ListRow("Standardrouten", Modifier.testTag("logbook_routes"), count(routes, "Route", "Routen"), Icons.Outlined.Route, onClick = { onPage("routes") })
                Ui2RowDivider()
                Ui2ListRow("Fahrtvorschläge", Modifier.testTag("logbook_suggested"), count(suggestions, "Vorschlag", "Vorschläge"), Icons.Outlined.AutoAwesome, Ui2Tone.Ai, onClick = { onPage("suggestions") })
            }
        }
        if (twoColumns) Ui2Columns(left, right) else { left(); right() }
    }

/** Start, Auto und Ziel als Bild; Adressen gekürzt auf den Ort oder die Straße. */
@Composable
private fun LogbookRouteCard(start: String, stops: Int, destination: String) {
    val line = MaterialTheme.colorScheme.outline
    val green = Ui2Tone.Success.colors.content
    // Große Schrift braucht den Platz für die Ortsnamen.
    val dashWeight = if (LocalDensity.current.fontScale > 1.3f) .1f else .5f
    val dash: @Composable RowScope.() -> Unit = {
        Canvas(Modifier.weight(dashWeight).padding(top = 14.dp).height(3.dp)) {
            drawLine(line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        }
    }
    val end: @Composable RowScope.(String, androidx.compose.ui.graphics.Color) -> Unit = { text, tint ->
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.LocationOn, null, Modifier.size(30.dp), tint = tint)
            Text(text, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
    Ui2Card(Modifier.testTag("logbook_route").clearAndSetSemantics {
        contentDescription = "Strecke von ${start.ifBlank { "offen" }} nach ${destination.ifBlank { "offen" }}" + if (stops > 0) " mit ${count(stops, "Zwischenstopp", "Zwischenstopps")}" else ""
    }) {
        Row {
            end(start.place().ifBlank { "Start" }, MaterialTheme.colorScheme.primary)
            dash()
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.DirectionsCar, null, Modifier.size(30.dp), tint = green)
                if (stops > 0) Text("+$stops", style = MaterialTheme.typography.labelMedium)
            }
            dash()
            end(destination.place().ifBlank { "Ziel" }, green)
        }
    }
}

@Composable
private fun LogbookSavedDetail(trip: LogbookTrip, receipts: List<Receipt>, viewModel: ReceiptViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Ui2Page("Gespeicherte Fahrt", "${trip.date.logbookDate()} · ${trip.purpose}", onBack, "logbook_trip") { twoColumns ->
        val stops = trip.stops.drop(1).dropLast(1).map { it.address }
        val left: @Composable ColumnScope.() -> Unit = {
            LogbookRouteCard(trip.startAddress, stops.size, trip.destinationAddress)
            Ui2Section("Fahrtdaten") {
                Ui2FactRow("Datum", trip.date.logbookDate())
                if (trip.time.isNotBlank()) Ui2FactRow("Fahrtzeit", trip.time)
                Ui2FactRow("Start", trip.startAddress)
                stops.forEachIndexed { index, stop -> Ui2FactRow("Zwischenstopp ${index + 1}", stop) }
                Ui2FactRow("Ziel", trip.destinationAddress)
                Ui2FactRow("Strecke", trip.taxDistanceKm.germanKm())
                Ui2FactRow("Zweck der Fahrt", trip.purpose)
            }
        }
        val right: @Composable ColumnScope.() -> Unit = {
            LogbookRouteStatus(trip.kilometerSource, trip.manuallyConfirmed, trip.taxDistanceKm)
            if (trip.cancelledAt.isBlank()) LogbookTaxAssignment(trip.taxDistanceKm)
            else LogbookNotice("Fahrt storniert", "Die Fahrt zählt nicht mehr zu den Werbungskosten.", Ui2Tone.Danger, Icons.Outlined.Block)
            trip.sourceReceiptId?.let { id ->
                val receipt = receipts.firstOrNull { it.id == id }
                Ui2Card { Ui2ListRow("Verknüpfter Beleg", Modifier.testTag("logbook_trip_receipt"), receipt?.let { "${it.aussteller} · ${it.datum.logbookDate()}" } ?: "Beleg #$id ist nicht mehr vorhanden",
                    Icons.AutoMirrored.Outlined.ReceiptLong, onClick = receipt?.let { { viewModel.openReceiptDetail(it.id, AppScreen.LOGBOOK) } }) }
            }
            LogbookManageActions(trip, viewModel)
        }
        if (twoColumns) Ui2Columns(left, right) else { left(); right() }
    }
}

@Composable
private fun StandardRoutesPage(routes: List<StandardRoute>, viewModel: ReceiptViewModel, onBack: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var delete by remember { mutableStateOf<StandardRoute?>(null) }
    Ui2Page("Standardrouten", "Wiederkehrende Strecken mit bestätigten Kilometern", onBack, "logbook_standard_routes") {
        if (routes.isEmpty()) Ui2Card { Text("Noch keine Standardroute. Eine berechnete Straßenroute lässt sich beim Erfassen einer Fahrt als Standardstrecke speichern.",
            style = MaterialTheme.typography.bodyMedium) }
        routes.forEach { route ->
            val key = route.id.toString()
            Ui2Card {
                Ui2ListRow(route.name, Modifier.testTag("logbook_route_$key"), "${route.startAddress.place()} → ${route.destinationAddress.place()} · ${route.distanceKm.germanKm()}",
                    Icons.Outlined.Route, onClick = { open = key.takeIf { open != key } },
                    trailing = { Icon(if (open == key) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open == key) "Schließen" else "Bearbeiten") })
                if (open == key) EditableStandardRoute(route, viewModel) { delete = route }
            }
        }
    }
    delete?.let { route ->
        AlertDialog(onDismissRequest = { delete = null }, title = { Text("Standardroute löschen?") },
            text = { Text("„${route.name}“ wird entfernt. Bereits gespeicherte Fahrten bleiben unverändert.") },
            confirmButton = { TextButton({ viewModel.deleteStandardRoute(route.id); delete = null }) { Text("Löschen", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ delete = null }) { Text("Abbrechen") } })
    }
}

@Composable
private fun EditableStandardRoute(route: StandardRoute, viewModel: ReceiptViewModel, onDelete: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(route.id) { mutableStateOf(route.name) }
    var distance by rememberSaveable(route.id) { mutableStateOf(NumberFieldInput.prefill(route.distanceKm)) }
    var startAddress by rememberSaveable(route.id) { mutableStateOf(route.startAddress) }
    var destinationAddress by rememberSaveable(route.id) { mutableStateOf(route.destinationAddress) }
    var intermediate by rememberSaveable(route.id) {
        mutableStateOf<List<String>>(route.stops.filter { it.label.startsWith("Zwischenstopp") }.map { it.address })
    }
    var message by remember(route.id) { mutableStateOf<String?>(null) }
    fun move(from: Int, to: Int) { intermediate = intermediate.toMutableList().also { it.add(to, it.removeAt(from)) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LogbookTextField(name, { name = it }, "Bezeichnung")
        LogbookTextField(startAddress, { startAddress = it }, "Start")
        intermediate.forEachIndexed { index, value ->
            LogbookTextField(value, { changed -> intermediate = intermediate.toMutableList().also { it[index] = changed } }, "Zwischenstopp ${index + 1}")
            Row {
                IconButton({ move(index, index - 1) }, enabled = index > 0) { Icon(Icons.Default.ArrowUpward, "Zwischenstopp ${index + 1} nach oben") }
                IconButton({ move(index, index + 1) }, enabled = index < intermediate.lastIndex) { Icon(Icons.Default.ArrowDownward, "Zwischenstopp ${index + 1} nach unten") }
                IconButton({ intermediate = intermediate.toMutableList().also { it.removeAt(index) } }) { Icon(Icons.Default.Close, "Zwischenstopp ${index + 1} entfernen") }
            }
        }
        TextButton({ intermediate = intermediate + "" }) { Icon(Icons.Default.Add, null); Text("Zwischenstopp") }
        LogbookTextField(destinationAddress, { destinationAddress = it }, "Ziel")
        LogbookTextField(distance, { distance = it }, "Gesamtstrecke (km)", KeyboardType.Decimal)
        Ui2PrimaryButton("Änderung speichern", {
                val km = NumberFieldInput.nonNegative(distance, positive = true).value
                if (name.isBlank() || km == null || km <= 0.0) message = "Bezeichnung und positive Strecke erforderlich."
                else scope.launch {
                    val mode = runCatching { TripRouteMode.valueOf(route.routeMode) }.getOrDefault(TripRouteMode.EINFACH)
                    val normalized = runCatching {
                        TripRouteNormalizer.normalize(
                            startAddress,
                            intermediate.mapIndexed { index, address -> TripStop(address, "Zwischenstopp ${index + 1}", index) },
                            destinationAddress, mode, route.sameReturnRoute
                        )
                    }.getOrElse { message = it.message; return@launch }
                    viewModel.saveStandardRoute(route.copy(
                        name = name.trim(), startAddress = startAddress.trim(), destinationAddress = destinationAddress.trim(),
                        stopsJson = TripStopJson.encode(normalized.stops), distanceKm = km,
                        routeSignature = normalized.signature, sourceProvider = KilometerSource.MANUELL.name,
                        updatedAt = Instant.now().toString()
                    ))
                    message = "Gespeichert."
                }
        }, Modifier.fillMaxWidth())
        TextButton(onDelete, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Löschen", color = MaterialTheme.colorScheme.error) }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun LogbookTextField(value: String, onValue: (String) -> Unit, label: String, keyboard: KeyboardType = KeyboardType.Text, modifier: Modifier = Modifier.fillMaxWidth()) =
    OutlinedTextField(value, onValue, modifier, label = { Text(label) }, shape = Ui2.controlShape, singleLine = keyboard != KeyboardType.Text,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard))

/** „Neue Fahrt“ nach Vorlage: Route, Kilometer, Prüfen. Jede Eingabe steht sofort im Entwurf. */
@Composable
internal fun LogbookEntryScreen(
    receipt: Receipt,
    metadata: PropertyMetadata,
    viewModel: ReceiptViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val dateFields = rememberDateFieldValidation()
    val scope = rememberCoroutineScope()
    val draftKey = receipt.id.toString()
    val draft = remember(receipt.id) { runCatching { JSONObject(viewModel.logbookDrafts.value[draftKey].orEmpty()) }.getOrDefault(JSONObject()) }
    var draftSaved by remember { mutableStateOf(false) }
    val bookingKey = rememberSaveable(receipt.id) { draft.optString("bookingKey").ifBlank { java.util.UUID.randomUUID().toString() } }
    var linkedReceiptId by rememberSaveable(receipt.id) { mutableStateOf(draft.optInt("linkedReceiptId", receipt.id)) }
    var propertyId by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("propertyId", if (receipt.id > 0) receipt.propertyId else metadata.propertyId)) }
    var unit by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("unit", receipt.wohneinheit)) }
    val allReceipts by viewModel.receipts.collectAsStateWithLifecycle()
    val allProperties by viewModel.properties.collectAsStateWithLifecycle()
    var selectReceipt by remember { mutableStateOf(false) }
    var selectProperty by remember { mutableStateOf(false) }
    val linkedReceipt = allReceipts.firstOrNull { it.id == linkedReceiptId }
    var start by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("start", metadata.wohnort)) }
    var intermediateStops by rememberSaveable(receipt.id, receipt.aussteller) {
        mutableStateOf<List<String>>(draft.optJSONArray("stops")?.let { array -> List(array.length()) { array.getString(it) } } ?: if (receipt.id == 0) emptyList() else listOf(receipt.aussteller))
    }
    var destination by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("destination", metadata.adresse)) }
    var purpose by rememberSaveable(receipt.id) {
        mutableStateOf(draft.optString("purpose", if (receipt.id == 0) "" else if (receipt.beschreibung.isNotBlank())
            "Materialkauf / ${receipt.beschreibung}" else "Materialkauf bei ${receipt.aussteller}"))
    }
    var mode by rememberSaveable(receipt.id) { mutableStateOf(runCatching { TripRouteMode.valueOf(draft.optString("mode")) }.getOrDefault(TripRouteMode.HIN_UND_RUECKFAHRT)) }
    var sameReturnRoute by rememberSaveable(receipt.id) { mutableStateOf(draft.optBoolean("sameReturnRoute", true)) }
    var aiKm by remember(receipt.id) { mutableStateOf(if (draft.has("aiKm")) draft.getDouble("aiKm") else null) }
    var routeResult by remember(receipt.id) { mutableStateOf(if (draft.has("routedKm")) RouteDistanceResult(draft.getDouble("routedKm"), draft.optString("provider"), draft.optString("calculatedAt")) else null) }
    var manualKmText by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("manualKmText", "")) }
    var odometerStartText by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("odometerStartText", "")) }
    var odometerEndText by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("odometerEndText", "")) }
    var matchedStandardRoute by remember(receipt.id) { mutableStateOf<StandardRoute?>(null) }
    var useStandardRoute by remember(receipt.id) { mutableStateOf(false) }
    var correctionReason by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("correctionReason", "")) }
    var correctionNote by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("correctionNote", "")) }
    var correctionMenuExpanded by remember(receipt.id) { mutableStateOf(false) }
    var confirmed by remember(receipt.id) { mutableStateOf(false) }
    var message by remember(receipt.id) { mutableStateOf<String?>(null) }
    var busy by remember(receipt.id) { mutableStateOf(false) }
    var step by rememberSaveable(receipt.id) { mutableStateOf(draft.optInt("step", 0)) }
    var stepHistory by rememberSaveable(receipt.id) { mutableStateOf(draft.optJSONArray("history")?.let { a -> List(a.length()) { a.getInt(it) } } ?: emptyList<Int>()) }
    fun openStep(nextStep: Int) {
        if (nextStep != step) {
            stepHistory = stepHistory + step
            step = nextStep
        }
    }
    fun goBack() {
        val previousStep = stepHistory.lastOrNull()
        if (previousStep == null) {
            onBack()
        } else {
            stepHistory = stepHistory.dropLast(1)
            step = previousStep
        }
    }
    BackHandler(onBack = ::goBack)
    var tripDate by rememberSaveable(receipt.id, receipt.aussteller) { mutableStateOf(draft.optString("date", receipt.datum)) }
    var tripTime by rememberSaveable(receipt.id, receipt.aussteller) { mutableStateOf(draft.optString("time", "")) }
    var editTarget by remember { mutableStateOf<String?>(null) }
    var editValue by remember { mutableStateOf("") }

    val normalizedRoute = runCatching {
        TripRouteNormalizer.normalize(
            start,
            intermediateStops.mapIndexed { index, address -> TripStop(address, "Zwischenstopp ${index + 1}", index) },
            destination, mode, sameReturnRoute
        )
    }.getOrNull()
    var distanceSignature by rememberSaveable(receipt.id) { mutableStateOf(draft.optString("signature", "")) }
    LaunchedEffect(normalizedRoute?.signature) {
        val routeChanged = distanceSignature != normalizedRoute?.signature
        if (routeChanged) {
            routeResult = null
            aiKm = null
            distanceSignature = normalizedRoute?.signature.orEmpty()
        }
        confirmed = false
        matchedStandardRoute = normalizedRoute?.let { viewModel.findStandardRoute(it.signature) }
        useStandardRoute = if (!routeChanged && draft.has("useStandardRoute")) draft.optBoolean("useStandardRoute") else matchedStandardRoute != null
    }
    val evidence = DistanceEvidence(
        aiEstimatedKm = aiKm, routedKm = routeResult?.distanceKm,
        odometerStartKm = NumberFieldInput.nonNegative(odometerStartText, optional = true).value,
        odometerEndKm = NumberFieldInput.nonNegative(odometerEndText, optional = true).value,
        standardRouteKm = matchedStandardRoute?.distanceKm?.takeIf { useStandardRoute },
        manualKm = NumberFieldInput.nonNegative(manualKmText, optional = true, positive = true).value,
        manuallyConfirmed = confirmed, correctionReason = correctionReason
    )
    val distanceInputError = listOf(
        NumberFieldInput.nonNegative(manualKmText, optional = true, positive = true),
        NumberFieldInput.nonNegative(odometerStartText, optional = true),
        NumberFieldInput.nonNegative(odometerEndText, optional = true)
    ).firstNotNullOfOrNull { it.error }
    val decision = if (distanceInputError == null) LogbookDistancePolicy.decide(evidence) else
        com.example.data.DistanceDecision(null, null, com.example.data.TripPlausibilityStatus.PRUEFEN, listOf(distanceInputError), false)
    val stops = normalizedRoute?.stops.orEmpty()
    val draftJson = JSONObject().put("bookingKey", bookingKey).put("linkedReceiptId", linkedReceiptId)
        .put("propertyId", propertyId).put("unit", unit).put("start", start).put("destination", destination)
        .put("stops", JSONArray(intermediateStops)).put("purpose", purpose).put("date", tripDate).put("time", tripTime)
        .put("mode", mode.name).put("sameReturnRoute", sameReturnRoute).put("manualKmText", manualKmText)
        .put("odometerStartText", odometerStartText).put("odometerEndText", odometerEndText)
        .put("correctionReason", correctionReason).put("correctionNote", correctionNote)
        .put("step", step).put("history", JSONArray(stepHistory)).put("signature", distanceSignature).put("useStandardRoute", useStandardRoute)
        .apply { aiKm?.let { put("aiKm", it) }; routeResult?.let { put("routedKm", it.distanceKm); put("provider", it.providerId); put("calculatedAt", it.calculatedAt) } }.toString()
    SideEffect { if (!draftSaved && viewModel.logbookDrafts.value[draftKey] != draftJson) viewModel.saveLogbookDraft(draftKey, draftJson) }
    if (selectReceipt) LogbookReceiptPicker(allReceipts.filter { it.id != linkedReceiptId && it.unterkategorie != "Fahrtkosten" }, onDismiss = { selectReceipt = false }) {
        linkedReceiptId = it.id; propertyId = it.propertyId; unit = it.wohneinheit; confirmed = false; selectReceipt = false
    }
    if (selectProperty) LogbookPropertyPicker(allProperties, onDismiss = { selectProperty = false }) {
        propertyId = it.propertyId; unit = ""; linkedReceiptId = 0; confirmed = false; selectProperty = false
    }
    val validDate = runCatching { LocalDate.parse(tripDate) }.isSuccess
    val validTrip = start.isNotBlank() && destination.isNotBlank() && purpose.isNotBlank() && validDate && propertyId.isNotBlank()
    val canSave = distanceInputError == null && validTrip && confirmed && !busy && decision.taxDistanceKm != null &&
        decision.source != KilometerSource.KI_GESCHAETZT &&
        (!decision.correctionReasonRequired || correctionReason.isNotBlank()) &&
        (correctionReason != "Sonstiges" || correctionNote.isNotBlank())

    fun edit(target: String, value: String) { editTarget = target; editValue = value }
    editTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text(when {
                target == "start" -> "Startadresse"
                target == "destination" -> "Zieladresse"
                target == "date" -> "Datum"
                target == "purpose" -> "Zweck der Fahrt"
                else -> "Zwischenstopp"
            }) },
            text = {
                if (target == "date") AppDateField(editValue, { editValue = it }, "Fahrtdatum", required = true,
                    testTag = "logbook_date", onValidityChange = { dateFields.update("date", it) })
                else OutlinedTextField(editValue, { editValue = it }, singleLine = target != "purpose")
            },
            confirmButton = {
                Button(onClick = {
                    if (target == "date" && !dateFields.isValid) return@Button
                    when {
                        target == "start" -> start = editValue.trim()
                        target == "destination" -> destination = editValue.trim()
                        target == "date" -> tripDate = editValue.trim()
                        target == "purpose" -> purpose = editValue.trim()
                        target.startsWith("stop:") -> {
                            val index = target.substringAfter(':').toInt()
                            intermediateStops = intermediateStops.toMutableList().also { it[index] = editValue.trim() }
                        }
                    }
                    confirmed = false
                    editTarget = null
                }) { Text("Übernehmen") }
            },
            dismissButton = { OutlinedButton(onClick = { editTarget = null }) { Text("Abbrechen") } }
        )
    }

    val missing = listOfNotNull("Start".takeIf { start.isBlank() }, "Ziel".takeIf { destination.isBlank() }, "Zweck".takeIf { purpose.isBlank() },
        "Datum".takeIf { !validDate }, "Immobilie".takeIf { propertyId.isBlank() })
    fun saveTrip() {
        busy = true
        scope.launch {
            val result = viewModel.saveLogbookTrip(
                originalReceipt = (linkedReceipt ?: manualTripReceipt()).copy(wohneinheit = unit, propertyId = propertyId),
                tripDate = tripDate, tripTime = tripTime.trim(), propertyId = propertyId, bookingKey = bookingKey, purpose = purpose.trim(),
                startAddress = start.trim(), destinationAddress = destination.trim(),
                stops = stops, routeMode = mode, sameReturnRoute = sameReturnRoute,
                evidence = evidence.copy(manuallyConfirmed = true), routeResult = routeResult,
                standardRouteId = matchedStandardRoute?.id?.takeIf { useStandardRoute },
                correctionReason = correctionReason, correctionNote = correctionNote
            )
            busy = false
            message = result.fold(onSuccess = { draftSaved = true; viewModel.clearLogbookDraft(draftKey); onSaved(); "Fahrt gespeichert." },
                onFailure = { it.message ?: "Fahrt konnte nicht gespeichert werden." })
        }
    }
    val action: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (step < 2 && missing.isNotEmpty()) Text("Noch angeben: ${missing.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = Ui2Tone.Warning.colors.content)
            Ui2PrimaryButton(when (step) { 0 -> "Kilometer prüfen"; 1 -> "Weiter zur Prüfung"; else -> "Fahrt speichern" },
                { if (step < 2) openStep(step + 1) else saveTrip() }, Modifier.fillMaxWidth().testTag("book_trip_button_${receipt.id}"),
                enabled = if (step == 2) canSave else validTrip && !busy)
        }
    }
    val summary: @Composable ColumnScope.() -> Unit = { LogbookRouteCard(start, intermediateStops.count(String::isNotBlank), destination) }

    val window = LocalConfiguration.current
    val margin = if (usesNavigationRail(window.screenWidthDp, window.screenHeightDp)) Ui2.screenPaddingTablet else Ui2.screenPadding
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("suggested_trip_card_${receipt.id}")) {
        val twoColumns = usesTwoColumns(maxWidth.value, LocalDensity.current.fontScale)
        val main: @Composable ColumnScope.() -> Unit = {
            when (step) {
                0 -> {
                    Ui2Section("Fahrtdetails") {
                        LogbookField(Icons.Outlined.CalendarMonth, "Datum", tripDate.logbookDate()) { edit("date", tripDate) }
                        Ui2RowDivider()
                        LogbookField(Icons.Outlined.LocationOn, "Start", start) { edit("start", start) }
                        intermediateStops.forEachIndexed { index, stop ->
                            Ui2RowDivider()
                            LogbookField(Icons.Outlined.MoreVert, "Zwischenstopp ${index + 1}", stop, onRemove = {
                                intermediateStops = intermediateStops.toMutableList().also { it.removeAt(index) }
                                confirmed = false
                            }) { edit("stop:$index", stop) }
                        }
                        TextButton({
                            val index = intermediateStops.size
                            intermediateStops = intermediateStops + ""
                            edit("stop:$index", "")
                        }, Modifier.heightIn(min = 48.dp).testTag("logbook_add_stop")) { Icon(Icons.Default.Add, null); Text("Zwischenstopp") }
                        Ui2RowDivider()
                        LogbookField(Icons.Outlined.LocationOn, "Ziel", destination) { edit("destination", destination) }
                        Ui2RowDivider()
                        LogbookField(Icons.Outlined.Sell, "Zweck der Fahrt", purpose) { edit("purpose", purpose) }
                        Ui2RowDivider()
                        LogbookField(Icons.Outlined.Apartment, "Immobilie", (allProperties.firstOrNull { it.propertyId == propertyId } ?: metadata)
                            .let { it.name.ifBlank { it.adresse } }) { selectProperty = true }
                        Ui2SegmentedControl(listOf("Hin & zurück", "Nur Hinweg"), when (mode) { TripRouteMode.HIN_UND_RUECKFAHRT -> 0; TripRouteMode.EINFACH -> 1; else -> -1 }, { index ->
                            mode = if (index == 0) TripRouteMode.HIN_UND_RUECKFAHRT else TripRouteMode.EINFACH
                            sameReturnRoute = index == 0
                            confirmed = false
                        }, Modifier.fillMaxWidth().testTag("logbook_mode"))
                        OutlinedTextField(tripTime, { tripTime = it; confirmed = false }, Modifier.fillMaxWidth().testTag("logbook_trip_time"),
                            label = { Text("Fahrtzeit (optional, HH:mm)") }, supportingText = { Text("Zeitpunkt der Fahrt – unabhängig von der Belegzeit") },
                            singleLine = true, shape = Ui2.controlShape)
                    }
                }
                1 -> Ui2Section("Strecke ermitteln und bestätigen") {
                    Text("KI-Werte sind Vorschläge. Für die Buchung ist eine bestätigte Kilometerquelle nötig.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                        Ui2SecondaryButton("KI-Vorschlag", {
                            busy = true
                            scope.launch {
                                aiKm = viewModel.estimateLogbookRouteDistance(start,
                                    intermediateStops.filter(String::isNotBlank).joinToString(" → "), destination,
                                    when (mode) {
                                        TripRouteMode.EINFACH -> "one_way"
                                        TripRouteMode.HIN_UND_RUECKFAHRT -> "round_trip"
                                        else -> "individual"
                                    })
                                busy = false
                                message = if (aiKm == null) "KI-Schätzung nicht verfügbar." else "KI-Strecke ist ein unbestätigter Vorschlag."
                            }
                        }, enabled = !busy && start.isNotBlank() && destination.isNotBlank(), icon = Icons.Outlined.AutoAwesome)
                        Ui2SecondaryButton("Straßenroute", {
                            busy = true
                            scope.launch {
                                val attempt = viewModel.calculateLogbookRoadDistance(stops, mode, sameReturnRoute)
                                routeResult = attempt.result
                                busy = false
                                message = attempt.errorMessage ?: "Straßenroute berechnet."
                            }
                        }, enabled = !busy && stops.size >= 2, icon = Icons.Outlined.Route)
                    }
                    aiKm?.let { Ui2FactRow("KI-Schätzung", it.germanKm()) }
                    routeResult?.let { Ui2FactRow("Straßenroute", "${it.distanceKm.germanKm()} · ${it.providerId}") }
                    matchedStandardRoute?.let { route ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(useStandardRoute, role = Role.Switch) { useStandardRoute = it; confirmed = false },
                            Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Text("Standardstrecke: ${route.name} (${route.distanceKm.germanKm()})", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(useStandardRoute, null)
                        }
                    }
                    LogbookTextField(manualKmText, { manualKmText = it; confirmed = false }, "Manuell bestätigte Strecke (km)", KeyboardType.Decimal)
                    LogbookTextField(odometerStartText, { odometerStartText = it; confirmed = false }, "Tacho Start", KeyboardType.Decimal)
                    LogbookTextField(odometerEndText, { odometerEndText = it; confirmed = false }, "Tacho Ende", KeyboardType.Decimal)
                    distanceInputError?.let { Text(it, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    if (manualKmText.isNotBlank()) {
                        Box {
                            Ui2SecondaryButton("Korrekturgrund: ${correctionReason.ifBlank { "auswählen" }}", { correctionMenuExpanded = true })
                            DropdownMenu(correctionMenuExpanded, { correctionMenuExpanded = false }) {
                                listOf("Umleitung", "zusätzlicher Termin", "zusätzlicher Zwischenstopp",
                                    "Parkplatzsuche", "abweichende gefahrene Route", "Sonstiges").forEach { reason ->
                                    DropdownMenuItem({ Text(reason) }, { correctionReason = reason; correctionMenuExpanded = false; confirmed = false })
                                }
                            }
                        }
                        LogbookTextField(correctionNote, { correctionNote = it; confirmed = false },
                            if (correctionReason == "Sonstiges") "Beschreibung (erforderlich)" else "Korrekturhinweis (optional)")
                    }
                    Ui2FactRow("Quelle", decision.source?.let { kilometerSourceLabel(it.name) } ?: "Noch nicht bestätigt")
                    decision.warnings.filter { it != distanceInputError }.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Ui2Tone.Warning.colors.content) }
                    Ui2SecondaryButton("Als Standardstrecke speichern", {
                        val km = routeResult?.distanceKm
                        if (km == null) message = "Zuerst eine Straßenroute berechnen."
                        else scope.launch {
                            val now = Instant.now().toString()
                            viewModel.saveStandardRoute(StandardRoute(
                                name = "${start.substringBefore(',')} → ${destination.substringBefore(',')}",
                                startAddress = start.trim(), destinationAddress = destination.trim(),
                                stopsJson = TripStopJson.encode(stops), routeMode = mode.name,
                                sameReturnRoute = sameReturnRoute, distanceKm = km,
                                routeSignature = normalizedRoute?.signature.orEmpty(),
                                sourceProvider = routeResult?.providerId.orEmpty(),
                                createdAt = now, updatedAt = now
                            ))
                            message = "Als Standardstrecke gespeichert."
                        }
                    }, Modifier.fillMaxWidth(), enabled = routeResult != null && normalizedRoute != null)
                }
                else -> {
                    LogbookRouteStatus(decision.source?.name, confirmed, decision.taxDistanceKm)
                    Ui2Section("Fahrtdaten") {
                        LogbookField(Icons.Outlined.CalendarMonth, "Datum", tripDate.logbookDate()) { openStep(0) }
                        LogbookField(Icons.Outlined.Schedule, "Fahrtzeit", tripTime.ifBlank { "Nicht angegeben" }) { openStep(0) }
                        LogbookField(Icons.Outlined.Straighten, "Strecke", (decision.taxDistanceKm?.germanKm() ?: "Noch nicht bestätigt") +
                            if (mode == TripRouteMode.HIN_UND_RUECKFAHRT) " (Hin & zurück)" else "") { openStep(1) }
                        LogbookField(Icons.Outlined.Sell, "Zweck der Fahrt", purpose) { openStep(0) }
                    }
                }
            }
        }
        val side: @Composable ColumnScope.() -> Unit = {
            summary()
            if (step == 0) Ui2Card {
                Ui2ListRow("Entfernung", Modifier.testTag("logbook_distance"), decision.taxDistanceKm?.germanKm() ?: aiKm?.germanKm() ?: "–", Icons.Outlined.Straighten, Ui2Tone.Success,
                    trailing = { Ui2Badge(if (decision.taxDistanceKm == null) "Offen" else if (!confirmed) "Zur Prüfung" else "Bestätigt",
                        if (decision.taxDistanceKm == null || !confirmed) Ui2Tone.Warning else Ui2Tone.Success) }, onClick = { openStep(1) })
                Ui2RowDivider()
                Ui2FactRow("Werbungskosten (0,30 € je km)", decision.taxDistanceKm?.let { unitMoney(it * KILOMETERPAUSCHALE) } ?: "–")
                if (receipt.id > 0) Text("Vorschlag aus Beleg: ${receipt.aussteller}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (step == 2) {
                LogbookTaxAssignment(decision.taxDistanceKm)
                Ui2Section("Beleg (optional)") {
                    LogbookField(Icons.AutoMirrored.Outlined.ReceiptLong, if (linkedReceiptId > 0) "Verknüpfter Beleg" else "Beleg verknüpfen",
                        linkedReceipt?.aussteller ?: "Vorhandenen Beleg auswählen") { selectReceipt = true }
                    if (linkedReceiptId > 0) TextButton({ linkedReceiptId = 0; unit = ""; confirmed = false }) { Text("Verknüpfung lösen") }
                }
                if (decision.taxDistanceKm == null) Ui2SecondaryButton("Strecke bestätigen", { openStep(1) }, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("logbook_confirmation").toggleable(confirmed, role = Role.Checkbox) { confirmed = it },
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Checkbox(confirmed, null)
                    Text("Route, Zweck und Kilometer geprüft", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = margin)) {
            key(step) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Ui2.spacing), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                    Ui2PageHeader(if (step == 2) "Fahrt prüfen" else "Neue Fahrt", "Geschäftsfahrt erfassen", ::goBack, "logbook_entry_back")
                    StepProgress(listOf("Route", "Kilometer", "Prüfen"), step)
                    if (twoColumns) Ui2Columns(main) { side(); action() } else { main(); side() }
                }
            }
            // Auf dem Handy bleibt die Hauptaktion auch bei langen Schritten erreichbar.
            if (!twoColumns) Box(Modifier.padding(bottom = Ui2.spacing)) { action() }
        }
    }
}

@Composable
private fun LogbookField(icon: ImageVector, label: String, value: String, onRemove: (() -> Unit)? = null, onClick: () -> Unit) =
    Ui2ListRow(label, subtitle = value.ifBlank { "Antippen und eingeben" }, icon = icon, tone = Ui2Tone.Success, onClick = onClick,
        trailing = onRemove?.let { { IconButton(it) { Icon(Icons.Default.Close, "$label entfernen") } } })

private fun kilometerSourceLabel(source: String) = when (source) {
    "MANUELL" -> "Manuell bestätigt"
    "ROUTE_BERECHNET" -> "Straßenroute"
    "TACHO" -> "Tachostand"
    "STANDARDSTRECKE" -> "Standardstrecke"
    "GPS_GEMESSEN" -> "GPS-Messung"
    "KI_GESCHAETZT" -> "KI-Schätzung"
    else -> "Geprüfte Strecke"
}

@Composable
private fun LogbookNotice(title: String, text: String, tone: Ui2Tone, icon: ImageVector) =
    Surface(Modifier.fillMaxWidth(), shape = Ui2.shape, color = tone.colors.container, contentColor = tone.colors.content) {
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

@Composable
private fun LogbookRouteStatus(source: String?, confirmed: Boolean, km: Double?) {
    val verified = source != null && confirmed
    LogbookNotice(if (verified) "Strecke bestätigt" else "Strecke noch nicht bestätigt",
        if (source == null) "Kilometerquelle ergänzen und Strecke prüfen." else "${kilometerSourceLabel(source)} · ${km?.germanKm() ?: "–"}",
        if (verified) Ui2Tone.Success else Ui2Tone.Warning, if (verified) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber)
}

@Composable
private fun LogbookTaxAssignment(km: Double?) = Ui2Section("Steuerliche Zuordnung") {
    Ui2ListRow("Als Werbungskosten erfassen", subtitle = "Der Betrag erscheint automatisch in deiner Steuerübersicht.", icon = Icons.Outlined.Euro, tone = Ui2Tone.Success)
    Ui2FactRow("Betrag (0,30 € je km)", km?.takeIf { it.isFinite() }?.let { unitMoney(it * KILOMETERPAUSCHALE) } ?: "–")
}
