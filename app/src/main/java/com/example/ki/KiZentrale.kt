package com.example.ki

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.*
import com.example.util.DateFormatUtils

/** Bisherige KI-Zentrale mit Prüfungen über den eigenen Bestand. */
@Composable
internal fun KiPowerCenterDialog(
    viewModel: ReceiptViewModel,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0: Steuer, 1: Bankabgleich, 2: Nebenkosten, 3: Mietpreis, 4: Mängel, 5: Verträge

    // State bindings
    val taxReport by viewModel.taxPlausibilityReport.collectAsStateWithLifecycle()
    val isAnalyzingTax by viewModel.isAnalyzingTaxPlausibility.collectAsStateWithLifecycle()

    val bankStatementResult by viewModel.bankStatementResult.collectAsStateWithLifecycle()
    val isMatchingBankStatement by viewModel.isMatchingBankStatement.collectAsStateWithLifecycle()
    val bankStatementResetVersion by viewModel.bankStatementResetVersion.collectAsStateWithLifecycle()

    val rentReport by viewModel.rentYieldReport.collectAsStateWithLifecycle()
    val isOptimizingRent by viewModel.isOptimizingRentYield.collectAsStateWithLifecycle()

    val damageAssessment by viewModel.damageAssessment.collectAsStateWithLifecycle()
    val isAssessingDamage by viewModel.isAssessingDamage.collectAsStateWithLifecycle()

    val contractAnalysis by viewModel.contractAnalysis.collectAsStateWithLifecycle()
    val isAnalyzingContract by viewModel.isAnalyzingContract.collectAsStateWithLifecycle()

    val context = LocalContext.current

    // Inputs for Bankabgleich
    var bankStatementText by remember(bankStatementResetVersion) { mutableStateOf("") }

    val bankCsvPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            try {
                val content = context.contentResolver.openInputStream(it)?.use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                } ?: ""
                if (content.isNotBlank()) {
                    bankStatementText = content
                    android.widget.Toast.makeText(context, "Bank CSV/Kontoauszug erfolgreich importiert!", android.widget.Toast.LENGTH_SHORT).show()
                    viewModel.runBankStatementMatching(content)
                } else {
                    android.widget.Toast.makeText(context, "Die gewählte Datei ist leer.", android.widget.Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                android.widget.Toast.makeText(context, "Fehler beim Lesen der Datei: ${e.localizedMessage}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    // Inputs for Mietpreis
    var locationText by remember { mutableStateOf("München / Deutschland") }

    // Inputs for Mängel
    var damageDescription by remember { mutableStateOf("Feuchtigkeitsfleck an der Badezimmerdecke mit leichtem Schimmelansatz.") }

    // Inputs for Verträge
    var contractText by remember { mutableStateOf("Mietvertrag § 5: Die Kaltmiete beträgt 650€. Wertsicherungsklausel nach VPI (Indexmiete). Schönheitsreparaturen sind bei Auszug auszuführen.") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                Column {
                    Text("Gemini KI-Zentrale", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text("Intelligente Assistenten für deine Immobilien & Finanzen", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 530.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Tab Selection Bar
                ScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    edgePadding = 0.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("⚖️ Steuer", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("🏦 Bankabgleich", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                val alertCount = (bankStatementResult?.missingReceiptsCount ?: 0) + (bankStatementResult?.rentArrearsCount ?: 0)
                                if (alertCount > 0) {
                                    Surface(
                                        color = Ui2Tone.Danger.colors.content,
                                        shape = CircleShape
                                    ) {
                                        Text(
                                            text = "$alertCount",
                                            color = MaterialTheme.colorScheme.surface,
                                            fontSize = 12.sp, lineHeight = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("📄 Nebenkosten", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        text = { Text("📈 Mietpreis", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 4,
                        onClick = { selectedTab = 4 },
                        text = { Text("🛠️ Mängel-Foto", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 5,
                        onClick = { selectedTab = 5 },
                        text = { Text("📜 Verträge", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold) }
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    when (selectedTab) {
                        // --- TAB 0: STEUER- & PLAUSIBILITÄTSPRÜFER ---
                        0 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(
                                    color = Ui2Tone.Info.colors.container,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                                ) {
                                    Text(
                                        text = "Überprüft alle Belege auf die 15%-Grenze (§6 EStG), Handwerkerleistungen (§35a EStG) und Unstimmigkeiten vor Abgabe der Steuererklärung.",
                                        fontSize = 12.sp, lineHeight = 16.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }

                                Button(
                                    onClick = { viewModel.runTaxPlausibilityCheck() },
                                    enabled = !isAnalyzingTax,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    if (isAnalyzingTax) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.surface, strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Gemini prüft Steuerkonformität...", fontSize = 12.sp, lineHeight = 16.sp)
                                    } else {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Jetzt Steuer-Prüfung starten", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                taxReport?.let { report ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("Status:", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                                                Surface(
                                                    color = when (report.overallStatus) {
                                                        "KRITISCH" -> Ui2Tone.Danger.colors.content.copy(alpha = 0.2f)
                                                        "WARNUNG" -> Ui2Tone.Warning.colors.content.copy(alpha = 0.2f)
                                                        else -> Ui2Tone.Success.colors.content.copy(alpha = 0.2f)
                                                    },
                                                    shape = CircleShape
                                                ) {
                                                    Text(
                                                        text = report.overallStatus,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.sp, lineHeight = 16.sp,
                                                        color = when (report.overallStatus) {
                                                            "KRITISCH" -> Ui2Tone.Danger.colors.content
                                                            "WARNUNG" -> Ui2Tone.Warning.colors.content
                                                            else -> Ui2Tone.Success.colors.content
                                                        }
                                                    )
                                                }
                                            }

                                            Text("15%-Grenze Sanierung:", fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                                            LinearProgressIndicator(
                                                progress = { (report.sanierungLimitPercentage / 100.0).toFloat().coerceIn(0f, 1f) },
                                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                                color = if (report.is15PercentLimitExceeded) Ui2Tone.Danger.colors.content else Ui2Tone.Success.colors.content,
                                                trackColor = MaterialTheme.colorScheme.outlineVariant
                                            )
                                            Text(
                                                text = "${report.sanierungCostSum} € / Limit: ${report.sanierungCostLimit} € (${report.sanierungLimitPercentage}%)",
                                                fontSize = 10.5.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )

                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text("Erkenntnisse (${report.findings.size}):", fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                                            report.findings.forEach { finding ->
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surface,
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp)) {
                                                        Text(finding.title, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                                        Text(finding.description, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        if (finding.actionRecommendation.isNotBlank()) {
                                                            Text("💡 Empfehlung: ${finding.actionRecommendation}", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                                        }
                                                    }
                                                }
                                            }

                                            Text(report.summaryText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 16.sp)
                                        }
                                    }
                                }
                            }
                        }

                        // --- TAB 1: KI KONTOAUSZUGS-MATCHING (BANKABGLEICH) ---
                        1 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(
                                    color = Ui2Tone.Success.colors.container,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, Ui2Tone.Success.colors.content.copy(alpha = 0.3f))
                                ) {
                                    Text(
                                        text = "Importiere deine Bank-Kontoauszug-Datei (CSV/Text) oder füge den Inhalt ein. Die KI gleicht automatisch Mieteinnahmen & Ausgaben mit Belegen ab & erkennt fehlende Belege oder Mietrückstände.",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp),
                                        lineHeight = 16.sp
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            bankCsvPickerLauncher.launch(arrayOf("*/*"))
                                        },
                                        modifier = Modifier.weight(1.1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("📂 Bank CSV importieren", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                    }

                                    OutlinedButton(
                                        onClick = { exportBankStatementToCsv(context, bankStatementText, bankStatementResult) },
                                        modifier = Modifier.weight(0.9f),
                                        border = BorderStroke(1.dp, Ui2Tone.Success.colors.content),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Ui2Tone.Success.colors.content)
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("📥 CSV Export", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                OutlinedTextField(
                                    value = bankStatementText,
                                    onValueChange = { bankStatementText = it },
                                    label = { Text("Kontoauszug / Transaktionen (Text oder CSV)", fontSize = 12.sp, lineHeight = 16.sp) },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 4
                                )

                                Button(
                                    onClick = { viewModel.runBankStatementMatching(bankStatementText) },
                                    enabled = !isMatchingBankStatement,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Ui2Tone.Success.colors.content),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    if (isMatchingBankStatement) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.surface, strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Gemini prüft Transaktionen...", fontSize = 12.sp, lineHeight = 16.sp)
                                    } else {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("🏦 KI Bankabgleich durchführen", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                bankStatementResult?.let { res ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        border = BorderStroke(1.dp, Ui2Tone.Success.colors.content.copy(alpha = 0.4f))
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("Bankabgleich Ergebnis (${res.period})", fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                                OutlinedButton(
                                                    onClick = { exportBankStatementToCsv(context, bankStatementText, res) },
                                                    modifier = Modifier.height(28.dp),
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                    border = BorderStroke(1.dp, Ui2Tone.Success.colors.content),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(12.dp), tint = Ui2Tone.Success.colors.content)
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text("CSV Export", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = Ui2Tone.Success.colors.content)
                                                }
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Surface(
                                                    color = Ui2Tone.Success.colors.content.copy(alpha = 0.15f),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                        Text("Zugeordnet", fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        Text("${res.matchedCount}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ui2Tone.Success.colors.content)
                                                    }
                                                }
                                                Surface(
                                                    color = Ui2Tone.Warning.colors.content.copy(alpha = 0.15f),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                        Text("Fehlende Belege", fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        Text("${res.missingReceiptsCount}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ui2Tone.Warning.colors.content)
                                                    }
                                                }
                                                Surface(
                                                    color = Ui2Tone.Danger.colors.content.copy(alpha = 0.15f),
                                                    shape = RoundedCornerShape(6.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                        Text("Mietrückstände", fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        Text("${res.rentArrearsCount}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ui2Tone.Danger.colors.content)
                                                    }
                                                }
                                            }

                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text("Abgeglichene Umsätze (${res.items.size}):", fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)

                                            res.items.forEach { item ->
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surface,
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text("${DateFormatUtils.safeFormat(item.date)} • ${item.counterparty}", fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                                            Surface(
                                                                color = when (item.status) {
                                                                    "MATCHED" -> Ui2Tone.Success.colors.content.copy(alpha = 0.15f)
                                                                    "MISSING_RECEIPT" -> Ui2Tone.Warning.colors.content.copy(alpha = 0.15f)
                                                                    "RENT_ARREARS" -> Ui2Tone.Danger.colors.content.copy(alpha = 0.15f)
                                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
                                                                },
                                                                shape = CircleShape
                                                            ) {
                                                                Text(
                                                                    text = when (item.status) {
                                                                        "MATCHED" -> "✅ Zugeordnet"
                                                                        "MISSING_RECEIPT" -> "⚠️ Fehlender Beleg"
                                                                        "RENT_ARREARS" -> "🚨 Mietrückstand"
                                                                        else -> "Ungeklärt"
                                                                    },
                                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                                    fontSize = 12.sp, lineHeight = 16.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = when (item.status) {
                                                                        "MATCHED" -> Ui2Tone.Success.colors.content
                                                                        "MISSING_RECEIPT" -> Ui2Tone.Warning.colors.content
                                                                        "RENT_ARREARS" -> Ui2Tone.Danger.colors.content
                                                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                                    }
                                                                )
                                                            }
                                                        }
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Text(item.purpose, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                                            Text(
                                                                text = "${if (item.isIncome) "+" else "-"}${item.amount} €",
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 11.5.sp,
                                                                color = if (item.isIncome) Ui2Tone.Success.colors.content else MaterialTheme.colorScheme.onSurface
                                                            )
                                                        }
                                                        if (item.notes.isNotBlank()) {
                                                            Text(
                                                                text = "💡 ${item.notes}",
                                                                fontSize = 12.sp,
                                                                color = if (item.status == "MISSING_RECEIPT") Ui2Tone.Warning.colors.content else if (item.status == "RENT_ARREARS") Ui2Tone.Danger.colors.content else MaterialTheme.colorScheme.primary,
                                                                lineHeight = 16.sp
                                                            )
                                                        }

                                                        if (item.status == "MISSING_RECEIPT") {
                                                            Button(
                                                                onClick = {
                                                                    onDismiss()
                                                                    viewModel.setScreen(AppScreen.ADD_RECEIPT)
                                                                },
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .padding(top = 4.dp),
                                                                colors = ButtonDefaults.buttonColors(containerColor = Ui2Tone.Warning.colors.content),
                                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                                shape = RoundedCornerShape(6.dp)
                                                            ) {
                                                                Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(13.dp))
                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                Text("Beleg für ${item.counterparty} (${item.amount} €) jetzt scannen", fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                                            }
                                                        } else if (item.status == "RENT_ARREARS") {
                                                            OutlinedButton(
                                                                onClick = {
                                                                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                                                                        data = Uri.parse("mailto:")
                                                                        putExtra(Intent.EXTRA_SUBJECT, "Zahlungserinnerung Miete")
                                                                        putExtra(Intent.EXTRA_TEXT, "Hallo ${item.counterparty},\n\nbeim Bankabgleich wurde für den aktuellen Monat ein Fehlbetrag / Mietrückstand festgestellt.\n\nBitte überweise den ausstehenden Betrag.\n\nVielen Dank!")
                                                                    }
                                                                    context.startActivity(Intent.createChooser(intent, "Mahnung senden"))
                                                                },
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .padding(top = 4.dp),
                                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                                border = BorderStroke(1.dp, Ui2Tone.Danger.colors.content),
                                                                shape = RoundedCornerShape(6.dp)
                                                            ) {
                                                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(13.dp), tint = Ui2Tone.Danger.colors.content)
                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                Text("Mahnung / Zahlungserinnerung senden", fontSize = 10.5.sp, color = Ui2Tone.Danger.colors.content, fontWeight = FontWeight.Bold)
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            Text(res.summary, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 14.sp)
                                        }
                                    }
                                }
                            }
                        }

                        // --- TAB 2: NEBENKOSTENABRECHNUNG ---
                        2 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Die Abrechnung wird ohne KI aus deinen geprüften Belegen, Wohnflächen und Vorauszahlungen gerechnet.",
                                    style = MaterialTheme.typography.bodyMedium)
                                Ui2PrimaryButton("Nebenkostenabrechnung öffnen", { onDismiss(); viewModel.openUtilityStatement() },
                                    Modifier.fillMaxWidth().testTag("ki_open_utility_statement"))
                            }
                        }

                        // --- TAB 3: MIETPREIS & RENDITE ---
                        3 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = locationText,
                                    onValueChange = { locationText = it },
                                    label = { Text("Standort / Ort") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )

                                Button(
                                    onClick = { viewModel.runRentYieldOptimization(propertyLocation = locationText) },
                                    enabled = !isOptimizingRent,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Ui2Tone.Info.colors.content),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    if (isOptimizingRent) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.surface, strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Rendite wird berechnet...", fontSize = 12.sp, lineHeight = 16.sp)
                                    } else {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Mietpreis- & Renditepotenzial analysieren", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                rentReport?.let { report ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        border = BorderStroke(1.dp, Ui2Tone.Info.colors.content.copy(alpha = 0.4f))
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column {
                                                    Text("Aktuelle Kaltmiete: ${report.currentTotalRentNet} €", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    Text("Soll-Miete: ${report.recommendedTotalRentNet} €", fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, color = Ui2Tone.Success.colors.content)
                                                }
                                                Column(horizontalAlignment = Alignment.End) {
                                                    Text("Brutto-Rendite: ${report.currentGrossYieldPct}%", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    Text("Potenzial: ${report.potentialGrossYieldPct}%", fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.primary)
                                                }
                                            }

                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text("Empfehlungen pro Wohneinheit:", fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                                            report.unitOptimizations.forEach { opt ->
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surface,
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp)) {
                                                        Text("${opt.unitName}: ${opt.currentRent} € ➔ ${opt.suggestedRent} €", fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                                        Text("Begründung: ${opt.reasoning}", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        Text("Rechtsgrundlage: ${opt.legalBasis}", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                                    }
                                                }
                                            }

                                            Text(report.summaryText, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            }
                        }

                        // --- TAB 4: MÄNGEL- & SCHADENS-FOTO ---
                        4 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Fotografiere oder beschreibe einen Schaden in der Mietwohnung:", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                                OutlinedTextField(
                                    value = damageDescription,
                                    onValueChange = { damageDescription = it },
                                    label = { Text("Schadensbeschreibung") },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 2
                                )

                                Button(
                                    onClick = {
                                        val sampleBitmap = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
                                        val canvas = android.graphics.Canvas(sampleBitmap)
                                        canvas.drawColor(android.graphics.Color.LTGRAY)
                                        val paint = android.graphics.Paint().apply {
                                            color = android.graphics.Color.DKGRAY
                                            textSize = 30f
                                        }
                                        canvas.drawText("Wasserschaden-Muster", 20f, 150f, paint)

                                        viewModel.analyzeDamagePhoto(sampleBitmap, damageDescription)
                                    },
                                    enabled = !isAssessingDamage,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Ui2Tone.Warning.colors.content),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    if (isAssessingDamage) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.surface, strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Gemini analysiert Schaden...", fontSize = 12.sp, lineHeight = 16.sp)
                                    } else {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Foto-Schadensanalyse starten", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                damageAssessment?.let { dmg ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        border = BorderStroke(1.dp, Ui2Tone.Warning.colors.content.copy(alpha = 0.4f))
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(dmg.damageTitle, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                                            Text("Schweregrad: ${dmg.severity} • Dringlichkeit: ${dmg.urgency}", fontSize = 12.sp, lineHeight = 16.sp, color = Ui2Tone.Danger.colors.content, fontWeight = FontWeight.Bold)
                                            Text("Geschätzte Kosten: ${dmg.estimatedRepairCostRange}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text("Steuerliche Kategorie: ${dmg.taxCategory}", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                                            Text("Empfohlene Aktion: ${dmg.recommendedAction}", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurface)

                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text("Handwerker-Anfrage Schreiben:", fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp)
                                            Surface(
                                                color = MaterialTheme.colorScheme.surface,
                                                shape = RoundedCornerShape(6.dp),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                            ) {
                                                Text(
                                                    text = dmg.craftsmanDraftLetter,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.padding(8.dp),
                                                    lineHeight = 16.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // --- TAB 5: VERTRAGS- & FRISTEN-ANALYSATOR ---
                        5 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = contractText,
                                    onValueChange = { contractText = it },
                                    label = { Text("Vertragstext / Auszug") },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 3
                                )

                                Button(
                                    onClick = { viewModel.analyzeContractDocument(textContent = contractText) },
                                    enabled = !isAnalyzingContract,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    if (isAnalyzingContract) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.surface, strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Vertrag wird geprüft...", fontSize = 12.sp, lineHeight = 16.sp)
                                    } else {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Vertrag & Fristen durchleuchten", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                contractAnalysis?.let { contract ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f))
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("${contract.contractType} (${contract.parties})", fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                            Text("Beginn: ${DateFormatUtils.safeFormat(contract.startDate)} • Kündigungsfrist: ${contract.noticePeriod}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text("Mietanpassung: ${contract.rentAdjustmentClause}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface)
                                            Text("Kaution: ${contract.depositTerms}", fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                                            if (contract.riskFlags.isNotEmpty()) {
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text("⚠️ Rechtliche Risiken / Fallstricke:", fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, color = Ui2Tone.Danger.colors.content)
                                                contract.riskFlags.forEach { flag ->
                                                    Text("• $flag", fontSize = 10.5.sp, color = Ui2Tone.Danger.colors.content)
                                                }
                                            }

                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text("Zusammenfassung: ${contract.summary}", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurface)
                                        }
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
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Schließen", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    )
}
