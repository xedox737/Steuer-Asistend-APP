package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.app.mietverhaeltnis.Mieterkontakt
import java.time.LocalDate

@Composable
internal fun UnitStatusDialog(
    unit: WohneinheitStatus,
    periods: List<TenantPeriod>,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    val dateFields = rememberDateFieldValidation()
    val states = listOf(
        UNIT_STATUS_RENTED,
        UNIT_STATUS_NOTICE,
        "Leerstand",
        "Renovierung",
        "Vermarktung / Inseriert",
        "Neuvermietung geplant"
    )
    var selectedStatus by remember { mutableStateOf<String?>(null) }
    var effectiveDateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var dateError by remember { mutableStateOf<String?>(null) }

    val destructiveStatuses = setOf(
        "Leerstand",
        "Renovierung",
        "Vermarktung / Inseriert",
        "Neuvermietung geplant"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        title = {
            Text(
                if (selectedStatus == null) {
                    "Status ändern · ${unit.label.ifBlank { unit.name }}"
                } else {
                    "Änderung bestätigen"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (selectedStatus == null) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Wähle den neuen Status. Vor dem Speichern wird die Änderung noch einmal bestätigt.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    states.forEach { state ->
                        OutlinedButton(
                            onClick = {
                                selectedStatus = state
                                effectiveDateText = LocalDate.now().toString()
                                dateError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = Ui2.controlShape
                        ) {
                            Text(state)
                        }
                    }
                }
            } else {
                val status = selectedStatus.orEmpty()
                val endsLease = status in destructiveStatuses
                val tone = (if (endsLease) Ui2Tone.Danger else Ui2Tone.Info).colors
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = Ui2.controlShape,
                        colors = CardDefaults.cardColors(
                            containerColor = tone.container, contentColor = tone.content
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                "Neuer Status: $status",
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                when (status) {
                                    "Leerstand" ->
                                        "Das aktive Mietverhältnis wird zum angegebenen Datum beendet. Der bisherige Mieter bleibt in der Miethistorie erhalten. Ab diesem Datum wird kein Miet-Soll mehr erzeugt."
                                    "Renovierung" ->
                                        "Das aktive Mietverhältnis wird zum angegebenen Datum beendet und die Einheit als Renovierung geführt. Die Miethistorie bleibt erhalten."
                                    "Vermarktung / Inseriert" ->
                                        "Das aktive Mietverhältnis wird zum angegebenen Datum beendet. Danach wird die Einheit als in Vermarktung geführt und es entsteht kein Miet-Soll."
                                    "Neuvermietung geplant" ->
                                        "Das aktive Mietverhältnis wird zum angegebenen Datum beendet. Danach wird die Einheit für eine Neuvermietung vorbereitet."
                                    "Kündigung / Auszug geplant" ->
                                        "Das Mietverhältnis bleibt vorerst aktiv. Der Status weist nur darauf hin, dass ein Auszug geplant ist."
                                    "Vermietet" ->
                                        "Der Status wird auf Vermietet gesetzt. Ein neues Mietverhältnis sollte über „Mieterwechsel“ mit Mietbeginn und Mietdaten angelegt werden."
                                    else -> "Der Status der Wohneinheit wird geändert."
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    AppDateField(effectiveDateText, { effectiveDateText = it; dateError = null },
                        label = if (status == "Kündigung / Auszug geplant") "Geplanter Auszug" else "Gültig ab",
                        required = true, maxDate = if (status == "Kündigung / Auszug geplant") null else LocalDate.now(),
                        isError = dateError != null, supportingText = { dateError?.let { Text(it) } },
                        modifier = Modifier.fillMaxWidth(), onValidityChange = { dateFields.update("effectiveDate", it) })
                }
            }
        },
        confirmButton = {
            val status = selectedStatus
            if (status != null) {
                Button(
                    onClick = {
                        if (!dateFields.isValid) return@Button
                        val parsed = CalendarInput.parseIsoDate(effectiveDateText)
                        val activeStart = unit.mietvertragsstart
                            .takeIf { it.isNotBlank() }
                            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        val chronologyError = TenantChronology.endError(periods, TenantHistoryStore.currentAt(periods)?.id, parsed?.toString().orEmpty())
                        val futureAllowed = status == "Kündigung / Auszug geplant"
                        when {
                            parsed == null ->
                                dateError = "Bitte ein gültiges Datum im Format TT.MM.JJJJ eingeben."
                            !futureAllowed && parsed.isAfter(LocalDate.now()) ->
                                dateError = "Für diesen Status darf das Datum nicht in der Zukunft liegen."
                            status in destructiveStatuses && chronologyError != null -> dateError = chronologyError
                            status in destructiveStatuses && activeStart != null && parsed.isBefore(activeStart) ->
                                dateError = "Das Mietende darf nicht vor dem Mietbeginn liegen."
                            else -> onSave(status, parsed.toString())
                        }
                    },
                    shape = Ui2.controlShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (status in destructiveStatuses) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text(
                        if (status in destructiveStatuses) {
                            "Änderung bestätigen"
                        } else {
                            "Status übernehmen"
                        }
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (selectedStatus == null) onDismiss() else {
                        selectedStatus = null
                        dateError = null
                    }
                }
            ) {
                Text(if (selectedStatus == null) "Abbrechen" else "Zurück")
            }
        }
    )
}

internal object UnitStatusMetaStore {
    private const val PREFS = "unit_status_meta_prefs"

    private fun key(propertyId: String, unitId: String, field: String) =
        "${propertyId}_${unitId}_$field"

    fun save(
        context: android.content.Context,
        propertyId: String,
        unitId: String,
        status: String,
        effectiveDate: String
    ) {
        com.example.data.PersistentPreferenceInventory.open(context, PREFS)
            .edit()
            .putString(key(propertyId, unitId, "status"), status)
            .putString(key(propertyId, unitId, "effectiveDate"), effectiveDate)
            .apply()
    }
}

internal data class UnitRentalDetail(
    val paymentMethod: String = "",
    val dueDate: String = "",
    val deposit: String = "",
    val rooms: String = ""
)

internal object UnitRentalDetailStore {
    private const val PREFS = "unit_rental_detail_prefs"

    private fun key(propertyId: String, unitId: String, field: String) =
        "${propertyId}_${unitId}_$field"

    fun load(context: android.content.Context, propertyId: String, unitId: String): UnitRentalDetail {
        val prefs = com.example.data.PersistentPreferenceInventory.open(context, PREFS)
        return UnitRentalDetail(
            paymentMethod = prefs.getString(key(propertyId, unitId, "paymentMethod"), "").orEmpty(),
            dueDate = prefs.getString(key(propertyId, unitId, "dueDate"), "").orEmpty(),
            deposit = prefs.getString(key(propertyId, unitId, "deposit"), "").orEmpty(),
            rooms = prefs.getString(key(propertyId, unitId, "rooms"), "").orEmpty()
        )
    }

    fun save(context: android.content.Context, propertyId: String, unitId: String, detail: UnitRentalDetail) {
        com.example.data.PersistentPreferenceInventory.open(context, PREFS)
            .edit()
            .putString(key(propertyId, unitId, "paymentMethod"), detail.paymentMethod)
            .putString(key(propertyId, unitId, "dueDate"), detail.dueDate)
            .putString(key(propertyId, unitId, "deposit"), detail.deposit)
            .putString(key(propertyId, unitId, "rooms"), detail.rooms)
            .apply()
    }
}

@Composable
internal fun UnitRentalDetailsDialog(
    initial: UnitRentalDetail,
    onDismiss: () -> Unit,
    onSave: (UnitRentalDetail) -> Unit
) {
    var paymentMethod by remember(initial) { mutableStateOf(initial.paymentMethod) }
    var dueDate by remember(initial) { mutableStateOf(initial.dueDate) }
    var deposit by remember(initial) { mutableStateOf(initial.deposit) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        title = { Text("Mietdaten bearbeiten", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                OutlinedTextField(paymentMethod, { paymentMethod = it }, label = { Text("Zahlungsweise") }, placeholder = { Text("z. B. Überweisung") }, shape = Ui2.controlShape, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(dueDate, { dueDate = it }, label = { Text("Fälligkeit") }, placeholder = { Text("z. B. 3. Werktag") }, shape = Ui2.controlShape, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(deposit, { deposit = it }, label = { Text("Kaution") }, placeholder = { Text("z. B. 960,00 €") }, shape = Ui2.controlShape, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(initial.copy(paymentMethod = paymentMethod.trim(), dueDate = dueDate.trim(), deposit = deposit.trim())) },
                shape = Ui2.controlShape
            ) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

/** Fläche und Zimmer. Der Name bleibt den Stammdaten vorbehalten, weil ältere Belege darüber zugeordnet sind. */
@Composable
internal fun UnitEditDialog(
    unit: WohneinheitStatus,
    rooms: String,
    onDismiss: () -> Unit,
    onSave: (area: Double, rooms: String) -> Unit
) {
    var areaText by remember { mutableStateOf(if (unit.wohnflaeche.isFinite()) NumberFieldInput.prefill(unit.wohnflaeche) else "") }
    var roomsText by remember { mutableStateOf(rooms) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        title = { Text("Einheit bearbeiten · ${unitTitle(unit)}", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                OutlinedTextField(areaText, { areaText = it; error = null }, label = { Text("Wohnfläche (m²)") },
                    isError = error != null, supportingText = error?.let { { Text(it) } },
                    shape = Ui2.controlShape, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("unit_edit_area"))
                OutlinedTextField(roomsText, { roomsText = it }, label = { Text("Zimmer") }, placeholder = { Text("z. B. 3") },
                    shape = Ui2.controlShape, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("unit_edit_rooms"))
            }
        },
        confirmButton = {
            Button(onClick = {
                val area = NumberFieldInput.nonNegative(areaText, floatTarget = true)
                if (area.value == null) error = area.error else onSave(area.value, roomsText.trim())
            }, modifier = Modifier.testTag("unit_edit_save"), shape = Ui2.controlShape) { Text("Einheit speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

/** Soll und Ist eines Monats; ändert nichts. */
@Composable
internal fun UnitMonthlyCheckDialog(
    title: String,
    month: String,
    expected: Double,
    actual: Double,
    missing: Double,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        title = { Text("Monatscheck · $title", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(month, style = MaterialTheme.typography.titleSmall)
                Ui2FactRow("Soll", unitMoney(expected))
                Ui2FactRow("Ist laut Belegen", unitMoney(actual))
                Ui2FactRow("Offener Betrag", unitMoney(missing))
                val complete = missing <= 0.01 && expected > 0.01
                Text(
                    when {
                        complete -> "Zahlung für $month vollständig erfasst."
                        expected <= 0.01 -> "Für $month ist kein Miet-Soll hinterlegt."
                        else -> "Zahlung für $month prüfen."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (complete) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } }
    )
}

/** Telefon und E-Mail des laufenden Mietverhältnisses; [onSave] liefert eine Meldung, wenn nichts gespeichert wurde. */
@Composable
internal fun UnitContactDialog(tenant: String, phone: String, email: String, onDismiss: () -> Unit, onSave: (String, String) -> String?) {
    var phoneText by rememberSaveable { mutableStateOf(phone) }
    var emailText by rememberSaveable { mutableStateOf(email) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val phoneError = Mieterkontakt.telefonFehler(phoneText)?.takeIf { attempted }
    val emailError = Mieterkontakt.emailFehler(emailText)?.takeIf { attempted }
    AlertDialog(
        onDismissRequest = onDismiss, shape = Ui2.shape,
        title = { Text("Kontakt bearbeiten") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tenant, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(phoneText, { phoneText = it }, Modifier.fillMaxWidth().testTag("contact_phone"), label = { Text("Telefon") },
                    singleLine = true, isError = phoneError != null, supportingText = phoneError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                OutlinedTextField(emailText, { emailText = it }, Modifier.fillMaxWidth().testTag("contact_email"), label = { Text("E-Mail") },
                    singleLine = true, isError = emailError != null, supportingText = emailError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                if (phoneError == null && emailError == null) problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button({ attempted = true; problem = onSave(phoneText, emailText) }, Modifier.testTag("contact_save"), shape = Ui2.controlShape) { Text("Speichern") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } }
    )
}
