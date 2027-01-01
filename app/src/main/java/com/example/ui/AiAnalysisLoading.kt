package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.api.ReceiptAnalysisProvider
import kotlinx.coroutines.delay

/**
 * Steht, solange ein KI-Anbieter den Beleg liest. Die Anbieter melden keinen Zwischenstand; deshalb gibt es hier weder Prozente
 * noch abgehakte Schritte, sondern nur die wirklich vergangene Zeit.
 */
@Composable
internal fun AiAnalysisLoadingContent(provider: ReceiptAnalysisProvider, modifier: Modifier = Modifier) {
    val local = provider == ReceiptAnalysisProvider.LOKAL
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); seconds++ } }
    Ui2Card(modifier.testTag("ai_analysis")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Ui2IconTile(Icons.Outlined.AutoAwesome, Ui2Tone.Ai.colors)
            Column(Modifier.weight(1f)) {
                Text("Beleganalyse", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text("${provider.titel} liest deinen Beleg …", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LinearProgressIndicator(Modifier.fillMaxWidth().testTag("ai_analysis_running"), color = Ui2Tone.Ai.colors.content, trackColor = Ui2Tone.Ai.colors.container)
        Text("Läuft seit ${if (seconds < 60) "$seconds Sek." else "${seconds / 60} Min. ${seconds % 60} Sek."}", Modifier.testTag("ai_analysis_time"), style = MaterialTheme.typography.titleSmall)
        Text("Gesucht werden Betrag, Datum, Aussteller, Konto und Kategorie. Frühere Korrekturen aus deinem Gedächtnis werden berücksichtigt.",
            style = MaterialTheme.typography.bodyMedium)
        Text(if (local) "Das kann eine Minute dauern. Der Beleg bleibt auf dem Gerät." else "Der Beleg wird dafür an ${provider.titel} gesendet.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
