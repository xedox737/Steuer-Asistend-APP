package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val ALL_RULES = "\u0000alle"

/** „Gelerntes KI-Wissen“: Händler-Zuordnungen ansehen, ergänzen und löschen. Belege bleiben davon unberührt. */
@Composable
internal fun LearnedKnowledgePage(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val rules by viewModel.learnedRules.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    // Händlername der zu löschenden Regel oder [ALL_RULES].
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Ui2Page("Gelerntes KI-Wissen", "Händler-Zuordnungen für neue Belege", onBack, "learned_knowledge") { twoColumns ->
        val list: @Composable ColumnScope.() -> Unit = {
            Ui2Card(Modifier.testTag("learned_rules")) {
                if (rules.isEmpty()) Ui2ListRow("Noch keine Händler gelernt", subtitle = "Speichere oder korrigiere Belege, damit die KI lernt.",
                    icon = Icons.Outlined.Storefront, tone = Ui2Tone.Neutral)
                rules.forEachIndexed { index, rule ->
                    if (index > 0) Ui2RowDivider()
                    Ui2ListRow(rule.aussteller, Modifier.testTag("learned_rule_${rule.aussteller}"),
                        listOf(rule.hauptkategorie, rule.unterkategorie).filter { it.isNotBlank() }.joinToString(" · ") +
                            (if (rule.kontoNr.isBlank()) "" else " · Konto ${rule.kontoNr}") + "\n${rule.count}× gelernt",
                        Icons.Outlined.Storefront, Ui2Tone.Ai,
                        trailing = { IconButton({ deleting = rule.aussteller }) {
                            Icon(Icons.Outlined.DeleteOutline, "Regel für ${rule.aussteller} löschen", tint = MaterialTheme.colorScheme.error)
                        } })
                }
            }
        }
        val actions: @Composable ColumnScope.() -> Unit = {
            Ui2Notice("Neue Belege dieser Händler werden bevorzugt so vorgeschlagen. Gespeicherte Belege ändern sich nicht.",
                Ui2Tone.Ai, Icons.Outlined.AutoAwesome, "learned_hint")
            Ui2SecondaryButton("Händler-Regel hinzufügen", { adding = true }, Modifier.fillMaxWidth().testTag("learned_add"), icon = Icons.Default.Add)
            if (rules.isNotEmpty()) TextButton({ deleting = ALL_RULES }, Modifier.testTag("learned_clear")) {
                Text("Alle Regeln löschen", color = MaterialTheme.colorScheme.error)
            }
        }
        if (twoColumns) Ui2Columns(list, actions) else { list(); actions() }
    }
    if (adding) LearnedRuleEditor({ adding = false }) { vendor, main, sub, account ->
        viewModel.learnVendorRule(vendor, main, sub, account, "Gesamtobjekt / Allgemein"); adding = false
    }
    deleting?.let { target ->
        val all = target == ALL_RULES
        AlertDialog(
            onDismissRequest = { deleting = null },
            icon = { Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(if (all) "Alle Regeln löschen?" else "Regel löschen?") },
            text = { Text((if (all) (if (rules.size == 1) "Die gelernte Händler-Zuordnung wird" else "Alle ${rules.size} gelernten Händler-Zuordnungen werden")
                else "Die Zuordnung für „$target“ wird") + " gelöscht. Gespeicherte Belege bleiben unverändert.") },
            confirmButton = {
                Button({ if (all) viewModel.clearAllLearnedRules() else viewModel.deleteLearnedRule(target); deleting = null },
                    Modifier.testTag("learned_delete_confirm"),
                    colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text("Löschen") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Abbrechen") } }
        )
    }
}

@Composable
private fun LearnedRuleEditor(onDismiss: () -> Unit, onSave: (String, String, String, String) -> Unit) {
    var vendor by rememberSaveable { mutableStateOf("") }
    var main by rememberSaveable { mutableStateOf("Renovierungs- / Reparaturkosten & Investitionen") }
    var sub by rememberSaveable { mutableStateOf("Streichen, Tapezieren") }
    var account by rememberSaveable { mutableStateOf("4830") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Händler-Regel hinzufügen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(vendor, { vendor = it }, Modifier.fillMaxWidth().testTag("learned_vendor"),
                    label = { Text("Händler") }, placeholder = { Text("z. B. Bauhaus") }, singleLine = true)
                OutlinedTextField(main, { main = it }, Modifier.fillMaxWidth(), label = { Text("Hauptkategorie") }, singleLine = true)
                OutlinedTextField(sub, { sub = it }, Modifier.fillMaxWidth(), label = { Text("Unterkategorie") }, singleLine = true)
                OutlinedTextField(account, { account = it }, Modifier.fillMaxWidth(), label = { Text("Konto-Nr.") }, singleLine = true)
            }
        },
        confirmButton = { Button({ onSave(vendor, main, sub, account) }, Modifier.testTag("learned_save"), enabled = vendor.isNotBlank()) { Text("Regel speichern") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } }
    )
}
