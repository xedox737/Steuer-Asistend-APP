package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig

/** „Über ImmoPilot“ nach Vorlage: App-Angaben, Hinweise und Wege zu Einstellungen und Datensicherung. */
@Composable
internal fun AboutImmoPilotScreen(onBack: () -> Unit, onOpenSettings: () -> Unit, onOpenBackup: () -> Unit) {
    BackHandler(onBack = onBack)
    val app: @Composable ColumnScope.() -> Unit = {
        Ui2Card {
            Ui2ListRow("ImmoPilot App", subtitle = "Immobilien. Finanzen. Steuern.", icon = Icons.Outlined.Home)
            Ui2RowDivider()
            AboutFact("Version", BuildConfig.VERSION_NAME)
            Ui2RowDivider()
            AboutFact("Datenhaltung", "Lokal-first · Cloud optional")
        }
        Ui2Card {
            Ui2ListRow("Wichtiger Hinweis", icon = Icons.Outlined.Info, tone = Ui2Tone.Warning,
                subtitle = "ImmoPilot unterstützt bei Organisation und Auswertung. Steuerliche, rechtliche und finanzielle Angaben sowie KI-Vorschläge müssen vor der Verwendung geprüft werden.")
        }
    }
    val more: @Composable ColumnScope.() -> Unit = {
        Ui2Card {
            Ui2ListRow("Datenschutz & Sicherheit", icon = Icons.Outlined.Shield,
                subtitle = "Sensible Zugangsdaten wie API-Schlüssel werden nicht in App-Backups oder Exporte aufgenommen. Weitere Details findest du unter App-Einstellungen → Datenschutz.")
        }
        Ui2Card {
            Ui2ListRow("App-Einstellungen", Modifier.testTag("about_open_settings"), icon = Icons.Outlined.Tune,
                onClick = onOpenSettings)
            Ui2RowDivider()
            Ui2ListRow("Datensicherung", Modifier.testTag("about_open_backup"), icon = Icons.Outlined.Storage,
                onClick = onOpenBackup)
        }
    }
    Ui2Page("Über ImmoPilot", "App-Informationen und wichtige Hinweise", onBack, "about") { twoColumns ->
        if (twoColumns) Ui2Columns(app, more) else { app(); more() }
    }
}

/** Passt der Wert bei großer Schrift nicht daneben, rutscht er als Ganzes in die nächste Zeile. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutFact(label: String, value: String) {
    FlowRow(Modifier.fillMaxWidth().heightIn(min = 30.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center) {
        Text(label, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}
