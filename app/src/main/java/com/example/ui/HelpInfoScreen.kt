package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** Hilfe & FAQ nach Vorlage: Suche, häufige Fragen, Sicherung in drei Schritten und alle Themen. */
@Composable
internal fun HelpFaqScreen(onBack: () -> Unit, onOpenBackup: () -> Unit, onOpenAbout: () -> Unit) {
    BackHandler(onBack = onBack)
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
    val toggle = { id: String -> expanded = if (id in expanded) expanded - id else expanded + id }
    val results = remember(query) { searchHelp(query) }

    val search: @Composable ColumnScope.() -> Unit = { HelpSearchField(query) { query = it } }
    val top: @Composable ColumnScope.() -> Unit = {
        topHelpQuestions.forEach { HelpQuestionCard(it, it.id in expanded, toggle) }
    }
    val topics: @Composable ColumnScope.() -> Unit = {
        helpSections.forEach { section ->
            Ui2Card(Modifier.testTag("help_section_${section.id}")) {
                Ui2ListRow(section.title, icon = section.icon, tone = section.tone)
                section.questions.forEach { question ->
                    Ui2RowDivider()
                    HelpQuestionRow(question, question.id in expanded, toggle)
                }
            }
        }
    }
    val links: @Composable ColumnScope.() -> Unit = {
        BackupStepsCard(onOpenBackup)
        Ui2Card {
            Ui2ListRow("Über ImmoPilot", Modifier.testTag("help_open_about"), icon = Icons.Outlined.Info,
                onClick = onOpenAbout)
        }
    }

    Ui2Page("Hilfe & FAQ", "Antworten, Anleitungen und Unterstützung", onBack, "help_faq") { twoColumns ->
        when {
            results != null -> {
                search()
                if (results.isEmpty()) Text("Keine Hilfe zu „${query.trim()}“ gefunden. Versuche ein anderes Stichwort.",
                    Modifier.padding(vertical = 12.dp).testTag("help_no_results"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                results.forEach { HelpQuestionCard(it, it.id in expanded, toggle) }
            }
            twoColumns -> Ui2Columns(left = { search(); top(); topics() }, right = links)
            else -> { search(); top(); links(); topics() }
        }
    }
}

@Composable
private fun HelpSearchField(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().testTag("help_search"),
        textStyle = MaterialTheme.typography.bodyLarge,
        placeholder = { Text("Hilfe suchen", style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(20.dp)) },
        trailingIcon = if (query.isEmpty()) null else ({
            IconButton({ onChange("") }) { Icon(Icons.Default.Clear, "Suche löschen", Modifier.size(20.dp)) }
        }),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        shape = Ui2.controlShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        )
    )
}

@Composable
private fun HelpQuestionCard(question: HelpQuestion, expanded: Boolean, onToggle: (String) -> Unit) {
    Surface(
        Modifier.fillMaxWidth(), shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) { HelpQuestionRow(question, expanded, onToggle, Modifier.padding(horizontal = Ui2.padding)) }
}

@Composable
private fun HelpQuestionRow(
    question: HelpQuestion,
    expanded: Boolean,
    onToggle: (String) -> Unit,
    contentModifier: Modifier = Modifier
) {
    Column(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = if (expanded) "Antwort ausblenden" else "Antwort anzeigen") {
                onToggle(question.id)
            }
            .semantics { stateDescription = if (expanded) "Aufgeklappt" else "Zugeklappt" }
            .testTag("faq_${question.id}")
            .then(contentModifier)
    ) {
        Row(Modifier.heightIn(min = Ui2.rowMinHeight), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(question.question, Modifier.weight(1f).padding(vertical = 6.dp), style = MaterialTheme.typography.titleSmall)
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded) Text(question.answer, Modifier.padding(bottom = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BackupStepsCard(onOpenBackup: () -> Unit) {
    val tone = Ui2Tone.Success.colors
    Ui2Card(Modifier.testTag("help_backup_steps")) {
        Surface(Modifier.fillMaxWidth(), shape = Ui2.shape, color = tone.container.copy(alpha = .5f)) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Storage, null, Modifier.size(22.dp), tint = tone.content)
                Text("Sicherung in 3 Schritten", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        BackupStep(1, "Sicherung erstellen", "Aktuelle Daten lokal sichern.", onOpenBackup)
        BackupStep(2, "Sicherung aufbewahren", "Datei an einem sicheren Ort speichern (z. B. PC oder Cloud).", null)
        BackupStep(3, "Sicherung wiederherstellen", "Bei Bedarf die Sicherungsdatei auswählen und einspielen.", onOpenBackup)
    }
}

@Composable
private fun BackupStep(number: Int, title: String, text: String, onClick: (() -> Unit)?) {
    val tone = Ui2Tone.Success.colors
    Row(
        Modifier.fillMaxWidth().clip(Ui2.shape).testTag("help_backup_step_$number")
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "Datensicherung öffnen", onClick = onClick) else Modifier)
            .heightIn(min = Ui2.rowMinHeight).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(Modifier.sizeIn(minWidth = 24.dp, minHeight = 24.dp), shape = CircleShape, color = tone.container) {
            Box(contentAlignment = Alignment.Center) {
                Text("$number", style = MaterialTheme.typography.labelMedium, color = tone.content)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.ExtraBold)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
