package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.*
import com.example.util.DateFormatUtils
import java.util.Locale

/** Die Datei nennt kein eindeutiges Konto: vorhandenes wählen oder neues anlegen. */
@Composable
internal fun BankAccountChoiceDialog(viewModel: ReceiptViewModel, accounts: List<BankAccount>, importStatus: String?) {
    var newAccountName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = viewModel::cancelBankAccountImport,
        title = { Text("Konto für den Import wählen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Die Datei enthält keine eindeutige Kontozuordnung. Wähle das zugehörige Konto.")
                accounts.forEach { account ->
                    TextButton(onClick = { viewModel.confirmBankAccountImport(account.accountId) }) {
                        Text(account.displayName)
                    }
                }
                OutlinedTextField(value = newAccountName, onValueChange = { newAccountName = it },
                    label = { Text("Name für ein neues Konto") }, singleLine = true)
                importStatus?.takeIf { it.startsWith("Import fehlgeschlagen") }?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = newAccountName.isNotBlank(), onClick = {
                viewModel.confirmBankAccountImport(newAccountName = newAccountName)
            }) { Text("Neues Konto anlegen und importieren") }
        },
        dismissButton = { TextButton(onClick = viewModel::cancelBankAccountImport) { Text("Abbrechen") } }
    )
}

@Composable
internal fun BankImportResultDialog(importMessage: String, close: () -> Unit) {
    AlertDialog(
        modifier = Modifier.testTag("bank_import_result"),
        onDismissRequest = close,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text(when {
            importMessage.startsWith("Import fehlgeschlagen") -> "Import fehlgeschlagen"
            else -> "Import abgeschlossen"
        }, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(importMessage.removePrefix("Import fehlgeschlagen: "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = close) { Text("Schließen") }
        }
    )
}

@Composable
internal fun BankPropertyDialog(properties: List<PropertyMetadata>, onDismiss: () -> Unit, onSelect: (PropertyMetadata) -> Unit) {
    val selectableProperties = properties.sortedWith(compareBy({ it.name }, { it.adresse }))
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Immobilie zuweisen", fontWeight = FontWeight.Bold) },
        text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) { selectableProperties.forEach { property -> TextButton(onClick = {
            onSelect(property)
        }, modifier = Modifier.fillMaxWidth()) { Text("${property.name.ifBlank { "Immobilie" }} · ${property.adresse}") } }; if (selectableProperties.isEmpty()) Text("Noch keine Immobilie vorhanden.") } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

@Composable
internal fun BankCategoryDialog(transactions: List<BankTransaction>, receipts: List<Receipt>, onDismiss: () -> Unit, onSelect: (BankAssignmentFavorite) -> Unit) {
    val favorites = remember(transactions, receipts) {
        BankAssignmentFavoritesPolicy.categories(transactions, receipts)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Kategorie zuweisen", fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                if (favorites.isEmpty()) item { Text("Noch keine Kategorien aus bestätigten Belegen vorhanden.") }
                items(favorites, key = { "${it.category}|${it.subcategory}" }) { favorite ->
                    TextButton(onClick = { onSelect(favorite) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(favorite.category, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOf(favorite.subcategory.takeIf { it.isNotBlank() }, "${favorite.useCount}× verwendet").filterNotNull().joinToString(" • "),
                                fontSize = 12.sp, lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

@Composable
internal fun BankBatchConfirmDialog(
    selected: Int,
    protected: Int,
    onDismiss: () -> Unit,
    onApply: (overwriteProtected: Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Massenänderung prüfen", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("$selected Bankbuchungen ausgewählt.")
                if (protected > 0) {
                    Text(
                        "$protected Buchungen besitzen bereits bestätigte Links oder manuelle Zuordnungen.",
                        fontWeight = FontWeight.SemiBold,
                        color = Ui2Tone.Danger.colors.content
                    )
                    Text("Du kannst nur unbelegte Buchungen ändern oder die vorhandenen Werte ausdrücklich überschreiben.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Die Änderung wird erst nach dieser Bestätigung gespeichert.", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { Button(onClick = { onApply(false) }) { Text(if (protected > 0) "Nur unbelegte ändern" else "Ändern") } },
        dismissButton = {
            Row {
                if (protected > 0) TextButton(onClick = { onApply(true) }) { Text("Alle überschreiben") }
                TextButton(onClick = onDismiss) { Text("Abbrechen") }
            }
        }
    )
}

@Composable
internal fun BankReceiptPickerDialog(
    transaction: BankTransaction,
    receipts: List<Receipt>,
    links: List<BankReceiptLink>,
    onDismiss: () -> Unit,
    onSelect: (Receipt) -> Unit
) {
    // Bei vielen Belegen dauert der Vergleich; er läuft im Hintergrund, der Dialog bleibt bedienbar.
    val ranked by key(transaction, receipts, links) {
        produceState<List<BankMatchSuggestion>?>(null) {
            value = calculateInBackground { BankReceiptMatcher.rankReceipts(transaction, receipts, links) }
        }
    }
    val receiptById = remember(receipts) { receipts.associateBy { it.id } }
    var query by remember(transaction.transactionId) { mutableStateOf("") }
    var selectedReceiptId by remember(transaction.transactionId) { mutableStateOf<Int?>(null) }
    val visible = remember(ranked, query, receiptById) {
        val needle = query.trim().lowercase(Locale.GERMANY)
        val candidates = ranked.orEmpty()
        if (needle.isBlank()) candidates else candidates.filter { suggestion ->
            receiptById[suggestion.receiptId]?.let { receipt ->
                listOf(
                    receipt.aussteller,
                    receipt.datum,
                    receipt.beschreibung,
                    receipt.bruttobetrag.toString()
                ).any { it.lowercase(Locale.GERMANY).contains(needle) }
            } == true
        }
    }
    val selectedReceipt = selectedReceiptId?.let(receiptById::get)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Vorhandenen Beleg zuordnen", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = Ui2.controlShape,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("Belege durchsuchen …") }
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 390.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (ranked == null) {
                        item { Text("Passende Belege werden gesucht …") }
                    } else if (visible.isEmpty()) {
                        item { Text(if (query.isBlank()) "Keine passenden Belege gefunden." else "Kein Beleg passt zur Suche.") }
                    } else {
                        items(visible, key = { it.receiptId }) { suggestion ->
                            val receipt = receiptById[suggestion.receiptId]
                            if (receipt != null) {
                                val selected = receipt.id == selectedReceiptId
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedReceiptId = receipt.id },
                                    shape = Ui2.controlShape,
                                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surface
                                    )
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Description,
                                            contentDescription = null,
                                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                receipt.aussteller.ifBlank { "Beleg" },
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${formatDate(receipt.datum)} • ${NumberFormatter.format(receipt.bruttobetrag)}",
                                                fontSize = 12.sp, lineHeight = 16.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            "${suggestion.score}%",
                                            fontSize = 12.sp, lineHeight = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { selectedReceipt?.let(onSelect) },
                enabled = selectedReceipt != null
            ) { Text("Beleg zuordnen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

@Composable
internal fun NoReceiptReasonDialog(onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    val reasons = BankNoReceiptReason.all
    var selectedReason by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ui2.shape,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Kein Beleg erforderlich", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Warum wird für diese Buchung kein Beleg benötigt?",
                    fontSize = 12.sp, lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                reasons.forEach { reason ->
                    val selected = selectedReason == reason
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedReason = reason },
                        shape = Ui2.controlShape,
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surface
                        ),
                        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.Description,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                reason,
                                modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { selectedReason?.let(onSelect) },
                enabled = selectedReason != null
            ) { Text("Bestätigen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

private fun formatDate(value: String): String = DateFormatUtils.safeFormat(value)
