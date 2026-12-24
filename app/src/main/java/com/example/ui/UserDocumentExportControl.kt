package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun UserDocumentExportControl(viewModel: ReceiptViewModel, receiptIds: List<Int>? = null) {
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<IntArray?>(null) }
    var running by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val complete = receiptIds == null
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        val ids = selected
        selected = null
        if (target != null && (complete || ids != null)) {
            running = true
            message = "Originaldateien werden exportiert …"
            scope.launch {
                try {
                    val count = viewModel.exportOriginalDocuments(target, ids?.toSet(), complete)
                    message = "$count Originaldateien exportiert. Die gespeicherte ZIP-Datei wurde geprüft."
                } catch (error: CancellationException) {
                    message = "Export abgebrochen."
                    throw error
                } catch (error: Exception) {
                    message = "Export unvollständig. " + (error.localizedMessage ?: "Bitte Originale, Speicher und Schreibberechtigung prüfen.")
                } finally { running = false }
            }
        }
    }
    Ui2SecondaryButton(if (complete) "Belege und Dokumente exportieren" else "Angezeigte Belege exportieren", {
        selected = receiptIds?.toIntArray()
        chooser.launch("ImmoPilot_Export_${java.time.LocalDate.now()}.zip")
    }, enabled = !running && (complete || !receiptIds.isNullOrEmpty()))
    message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}
