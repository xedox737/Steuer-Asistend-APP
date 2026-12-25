@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui

import com.example.util.DateFormatUtils

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PropertyMetadata
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal data class PropertyTask(
    val id: String,
    val propertyId: String,
    val unitId: String = "",
    val title: String,
    val note: String = "",
    val dueDate: String = "",
    val category: String = "Sonstiges",
    val done: Boolean = false,
    val createdAt: String,
    val updatedAt: String
) {
    val overdue: Boolean get() = !done && dueDate.isNotBlank() &&
        runCatching { LocalDate.parse(dueDate).isBefore(LocalDate.now()) }.getOrDefault(false)
}

internal object PropertyTaskStore {
    const val PREFS = "property_tasks_prefs"
    private fun key(propertyId: String) = "tasks_$propertyId"

    fun read(context: Context, propertyId: String): StoredListRead<PropertyTask> {
        val prefs = com.example.data.PersistentPreferenceInventory.open(context, PREFS)
        if (!prefs.contains(key(propertyId))) return StoredListRead(emptyList(), false)
        val raw = runCatching { requireNotNull(prefs.getString(key(propertyId), null)) }
            .getOrElse { return StoredListRead(emptyList(), true, true) }
        val arr = runCatching { JSONArray(raw) }.getOrElse { return StoredListRead(emptyList(), true, true) }
        val tasks = mutableListOf<PropertyTask>()
        val ids = mutableSetOf<String>()
        var damaged = false
        for (i in 0 until arr.length()) {
            runCatching {
                val o = arr.getJSONObject(i)
                val id = o.get("id") as? String ?: error("Invalid stored task ID")
                require(id.isNotBlank() && ids.add(id))
                require(o.optString("propertyId", propertyId) == propertyId)
                val task = PropertyTask(id = id, propertyId = propertyId,
                    unitId = o.optString("unitId"), title = o.getString("title"),
                    note = o.optString("note"), dueDate = o.optString("dueDate"),
                    category = o.optString("category", "Sonstiges"),
                    done = if (o.has("done")) o.getBoolean("done") else false,
                    createdAt = o.optString("createdAt"), updatedAt = o.optString("updatedAt"))
                require(task.title.isNotBlank())
                tasks += task
            }.onFailure { damaged = true }
        }
        return StoredListRead(tasks.sortedWith(compareBy<PropertyTask> { it.done }
            .thenBy { it.dueDate.ifBlank { "9999-99-99" } }.thenBy { it.title }), true, damaged)
    }

    fun load(context: Context, propertyId: String): List<PropertyTask> = read(context, propertyId).entries

    fun save(context: Context, propertyId: String, tasks: List<PropertyTask>): Boolean = synchronized(this) {
        if (read(context, propertyId).damaged) return@synchronized false
        val arr = JSONArray()
        tasks.filter { it.propertyId == propertyId }.forEach { task ->
            arr.put(JSONObject().apply {
                put("id", task.id)
                put("propertyId", task.propertyId)
                put("unitId", task.unitId)
                put("title", task.title)
                put("note", task.note)
                put("dueDate", task.dueDate)
                put("category", task.category)
                put("done", task.done)
                put("createdAt", task.createdAt)
                put("updatedAt", task.updatedAt)
            })
        }
        com.example.data.PersistentPreferenceInventory.open(context, PREFS).edit().putString(key(propertyId), arr.toString()).commit()
    }

    fun upsert(context: Context, task: PropertyTask): Boolean = synchronized(this) {
        val read = read(context, task.propertyId)
        if (read.damaged) return@synchronized false
        val existing = read.entries.toMutableList()
        val index = existing.indexOfFirst { it.id == task.id }
        if (index >= 0) existing[index] = task else existing.add(task)
        save(context, task.propertyId, existing)
    }
}

internal enum class TaskFilter(val label: String) { OPEN("Offen"), OVERDUE("Überfällig"), DONE("Erledigt") }

internal fun List<PropertyTask>.matching(filter: TaskFilter): List<PropertyTask> = filter { task ->
    when (filter) {
        TaskFilter.OPEN -> !task.done
        TaskFilter.OVERDUE -> task.overdue
        TaskFilter.DONE -> task.done
    }
}

/** „Aufgaben & Fristen“ nach Vorlage; ein Tipp auf eine Aufgabe öffnet sie zum Bearbeiten. */
@Composable
internal fun PropertyTasksScreen(
    viewModel: ReceiptViewModel, property: PropertyMetadata, units: List<WohneinheitStatus>, onProperty: (String) -> Unit, onBack: () -> Unit
) {
    val propertyId = property.propertyId
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var editing by remember(propertyId) { mutableStateOf<PropertyTask?>(null) }
    var showSheet by remember(propertyId) { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(TaskFilter.OPEN) }
    val read = remember(propertyId, version) { PropertyTaskStore.read(context, propertyId) }
    var storeError by remember(propertyId, version) { mutableStateOf(read.error) }
    val tasks = read.entries
    val shown = tasks.matching(filter)

    if (showSheet) PropertyTaskBottomSheet(propertyId, units, editing, onDismiss = { showSheet = false }) { task ->
        if (PropertyTaskStore.upsert(context, task)) version++ else storeError = StoredListRead.ERROR
        showSheet = false
    }

    val add: @Composable () -> Unit = {
        Ui2PrimaryButton("Aufgabe hinzufügen", { editing = null; showSheet = true }, Modifier.fillMaxWidth().testTag("task_add"),
            enabled = storeError == null, icon = Icons.Default.Add)
    }
    val row: @Composable (PropertyTask) -> Unit = { task ->
        PropertyTaskRow(task, units.firstOrNull { PropertyUnitScopedData.stableUnitId(propertyId, it) == task.unitId }?.label, storeError == null, {
            if (PropertyTaskStore.upsert(context, task.copy(done = !task.done, updatedAt = java.time.Instant.now().toString()))) version++
            else storeError = StoredListRead.ERROR
        }) { editing = task; showSheet = true }
    }
    BoxWithConstraints {
        // Auf dem Handy bleibt „Aufgabe hinzufügen“ unten stehen, bei zwei Spalten steht es rechts.
        val wide = usesTwoColumns(maxWidth.value - 2 * Ui2.screenPaddingTablet.value, LocalDensity.current.fontScale)
        Column {
            Box(Modifier.weight(1f)) {
                Ui2Page("Aufgaben & Fristen", "Aufgaben zum Objekt", onBack, "property_tasks_page") {
                    val head: @Composable ColumnScope.() -> Unit = {
                        PropertyPickerCard(viewModel, property, units, "task_property", onProperty)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TaskFilter.entries.forEach { entry ->
                                Ui2Choice("${entry.label} (${tasks.matching(entry).size})", filter == entry,
                                    Modifier.testTag("task_filter_${entry.name}"), horizontalPadding = 12.dp) { filter = entry }
                            }
                        }
                        storeError?.let { Ui2Notice(it, Ui2Tone.Danger, Icons.Outlined.ErrorOutline, "task_error") }
                        if (shown.isEmpty() && storeError == null) Ui2Card(Modifier.testTag("task_empty")) {
                            Text(when {
                                tasks.isEmpty() -> "Noch keine Aufgaben"
                                filter == TaskFilter.OPEN -> "Alles erledigt"
                                filter == TaskFilter.OVERDUE -> "Nichts überfällig"
                                else -> "Noch nichts erledigt"
                            }, style = MaterialTheme.typography.titleMedium)
                            if (tasks.isEmpty()) Text("Lege Erinnerungen für Mieter, Wartung oder Fristen an.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (wide) {
                        val half = (shown.size + 1) / 2
                        Ui2Columns({ head(); shown.take(half).forEach { row(it) } }, { shown.drop(half).forEach { row(it) }; add() })
                    } else { head(); shown.forEach { row(it) } }
                }
            }
            if (!wide) Box(Modifier.padding(horizontal = Ui2.screenPadding, vertical = Ui2.spacing)) { add() }
        }
    }
}

@Composable
private fun PropertyTaskRow(task: PropertyTask, unit: String?, enabled: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    val tone = Ui2Tone.Warning.colors
    val muted = if (task.overdue) tone.content else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(onOpen, Modifier.fillMaxWidth().testTag("task_${task.id}"), enabled, shape = Ui2.shape,
        color = if (task.overdue) tone.container else MaterialTheme.colorScheme.surface,
        contentColor = if (task.overdue) tone.content else MaterialTheme.colorScheme.onSurface,
        border = if (task.overdue) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(task.done, { onToggle() }, Modifier.testTag("task_done_${task.id}")
                .semantics { contentDescription = if (task.done) "${task.title} wieder öffnen" else "${task.title} erledigen" }, enabled,
                colors = if (task.overdue) CheckboxDefaults.colors(uncheckedColor = tone.content) else CheckboxDefaults.colors())
            Column(Modifier.weight(1f)) {
                Text(task.title + if (task.overdue) " · überfällig" else "", style = MaterialTheme.typography.titleSmall)
                if (task.note.isNotBlank()) Text(task.note, style = MaterialTheme.typography.bodyMedium)
                if (task.dueDate.isNotBlank()) Text((if (task.overdue) "Fällig seit " else "Bis ") + DateFormatUtils.safeFormat(task.dueDate),
                    style = MaterialTheme.typography.bodySmall, fontWeight = if (task.overdue) FontWeight.Bold else null, color = muted)
                Text(listOfNotNull(task.category, unit ?: "Einheit".takeIf { task.unitId.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp))
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun PropertyTaskBottomSheet(
    propertyId: String,
    units: List<WohneinheitStatus>,
    initial: PropertyTask?,
    onDismiss: () -> Unit,
    onSave: (PropertyTask) -> Unit
) {
    val dateFields = rememberDateFieldValidation()
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    var due by remember { mutableStateOf(initial?.dueDate.orEmpty()) }
    var category by remember { mutableStateOf(initial?.category ?: "Sonstiges") }
    // Die gespeicherte Einheiten-ID bleibt erhalten, auch wenn die Einheit nicht mehr in der Liste steht.
    var unitId by remember { mutableStateOf(initial?.unitId.orEmpty()) }
    var showUnitPicker by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val categories = listOf("Mieter", "Wartung", "Sanierung", "Steuer", "Sonstiges")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (initial == null) "Aufgabe hinzufügen" else "Aufgabe bearbeiten", style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { OutlinedTextField(title, { title = it }, label = { Text("Titel") }, modifier = Modifier.fillMaxWidth().testTag("task_title"), singleLine = true) }
                item { OutlinedTextField(note, { note = it }, label = { Text("Notiz (optional)") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 3) }
                item {
                    AppDateField(value = due, onValueChange = { due = it }, label = "Fällig am", modifier = Modifier.fillMaxWidth(), required = false, onValidityChange = { dateFields.update("due", it) })
                }
                item {
                    Text("Kategorie", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        categories.forEach { value ->
                            FilterChip(selected = category == value, onClick = { category = value }, label = { Text(value, fontSize = 12.sp, lineHeight = 16.sp) })
                        }
                    }
                }
                item {
                    Text("Einheit (optional)", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { showUnitPicker = true }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Text(if (unitId.isBlank()) "Keine Einheit ausgewählt" else units.firstOrNull { PropertyUnitScopedData.stableUnitId(propertyId, it) == unitId }?.label ?: "Einheit nicht mehr vorhanden", Modifier.weight(1f), fontSize = 13.sp)
                        Text("Auswählen", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
                error?.let { message -> item { Text(message, color = Ui2Tone.Danger.colors.content, fontSize = 12.sp, lineHeight = 16.sp) } }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Abbrechen") }
                Button(onClick = {
                if (!dateFields.isValid) { error = DateFormatUtils.INPUT_ERROR; return@Button }
                val dueValid = due.isBlank() || runCatching { LocalDate.parse(due) }.isSuccess
                if (title.isBlank()) error = "Bitte einen Titel eingeben."
                else if (!dueValid) error = "Fälligkeitsdatum bitte als TT.MM.JJJJ eingeben."
                else {
                    val now = java.time.Instant.now().toString()
                    onSave(
                        (initial ?: PropertyTask(id = java.util.UUID.randomUUID().toString(), propertyId = propertyId, title = "", createdAt = now, updatedAt = now)).copy(
                            unitId = unitId,
                            title = title.trim(),
                            note = note.trim(),
                            dueDate = due.trim(),
                            category = category.trim().ifBlank { "Sonstiges" },
                            updatedAt = now
                        )
                    )
                }
                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("task_save")) { Text("Speichern") }
            }
        }
    }
    if (showUnitPicker) {
        AlertDialog(
            onDismissRequest = { showUnitPicker = false },
            title = { Text("Einheit auswählen", fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { TextButton(onClick = { unitId = ""; showUnitPicker = false }, modifier = Modifier.fillMaxWidth()) { Text("Keine Einheit") } }
                    items(units, key = { PropertyUnitScopedData.stableUnitId(propertyId, it) }) { unit ->
                        TextButton(onClick = { unitId = PropertyUnitScopedData.stableUnitId(propertyId, unit); showUnitPicker = false }, modifier = Modifier.fillMaxWidth()) { Text(unit.label) }
                    }
                }
            },
            confirmButton = {}
        )
    }
}
