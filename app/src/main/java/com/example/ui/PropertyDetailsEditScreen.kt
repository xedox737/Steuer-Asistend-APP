package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.example.app.objekt.Angabenart
import com.example.app.objekt.Angabengruppe
import com.example.app.objekt.Objektangabe
import com.example.app.objekt.Objektangaben
import com.example.data.PropertyMetadata
import com.example.util.DateFormatUtils

/** Bearbeiten einer Gruppe von Stammdaten. Regeln: [Objektangaben]. */
@Composable
internal fun PropertyDetailsEditPage(property: PropertyMetadata, group: Angabengruppe, onDismiss: () -> Unit, onSave: (PropertyMetadata) -> Unit) =
    Ui2Page(group.titel, property.name, onDismiss, "property_details_editor") { twoColumns ->
        BackHandler(onBack = onDismiss)
        val fields = Objektangabe.entries.filter { it.gruppe == group }
        val inputs = fields.associateWith { field -> key(field) { rememberSaveable(property.propertyId, field.name) { mutableStateOf(field.lesen(property)) } } }
        val dateFields = rememberDateFieldValidation()
        var attempted by rememberSaveable { mutableStateOf(false) }
        var message by rememberSaveable { mutableStateOf<String?>(null) }
        fun save() {
            attempted = true
            val updated = Objektangaben.eintragen(property, inputs.mapValues { it.value.value })
            message = when {
                !dateFields.isValid -> DateFormatUtils.INPUT_ERROR
                updated == null -> "Bitte die markierten Felder korrigieren."
                else -> { onSave(updated); null }
            }
        }
        val input: @Composable (Objektangabe) -> Unit = { field ->
            var text by inputs.getValue(field)
            val problem = Objektangaben.fehler(field, text)?.takeIf { attempted }
            val modifier = Modifier.fillMaxWidth().testTag("property_field_${field.name}")
            if (field.art == Angabenart.DATUM) AppDateField(text, { text = it }, field.titel, modifier, onValidityChange = { dateFields.update(field.name, it) })
            else OutlinedTextField(text, { text = it }, modifier, singleLine = true, isError = problem != null,
                label = { Text(if (field.art == Angabenart.BETRAG) "${field.titel} €" else field.titel) },
                supportingText = problem?.let { { Text(it, Modifier.testTag("property_error_${field.name}")) } },
                keyboardOptions = when (field.art) {
                    Angabenart.ANZAHL -> KeyboardOptions(keyboardType = KeyboardType.Number)
                    Angabenart.BETRAG -> KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    else -> KeyboardOptions.Default
                })
        }
        val form: @Composable (List<Objektangabe>) -> Unit = { part -> Ui2Card { part.forEach { key(it) { input(it) } } } }
        val actions: @Composable () -> Unit = {
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall) }
            Ui2PrimaryButton("Speichern", ::save, Modifier.fillMaxWidth().testTag("property_details_save"))
            Ui2SecondaryButton("Abbrechen", onDismiss, Modifier.fillMaxWidth())
        }
        val half = (fields.size + 1) / 2
        if (twoColumns) Ui2Columns({ form(fields.take(half)) }, { form(fields.drop(half)); actions() })
        else { form(fields); actions() }
    }
