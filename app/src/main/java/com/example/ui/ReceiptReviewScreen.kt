package com.example.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.app.belege.BelegAngabe
import com.example.app.belege.BelegHinweis
import com.example.data.Receipt
import com.example.util.DateFormatUtils

internal class ReceiptReviewActions(
    val onBack: () -> Unit,
    val onOpenOriginal: () -> Unit,
    val onEdit: () -> Unit,
    val onDetails: () -> Unit,
    val onConfirm: () -> Unit
)

/** „Beleg prüfen“ nach Vorlage: Original ansehen, Angaben durchgehen und bestätigen. */
@Composable
internal fun ReceiptReviewPage(receipt: Receipt, propertyName: String?, hints: List<BelegHinweis>, bitmap: Bitmap?, loading: Boolean,
    previewMessage: String, saving: Boolean, error: String?, actions: ReceiptReviewActions, knowledge: @Composable () -> Unit = {}) {
    Ui2Page("Beleg prüfen", receipt.getEffectiveDisplayId(), actions.onBack, "receipt_review") { twoColumns ->
        val left: @Composable ColumnScope.() -> Unit = {
            StepProgress(listOf("Erfassen", "Prüfen", "Speichern"), current = 1)
            Ui2Card {
                Box(Modifier.fillMaxWidth().height(if (twoColumns) 320.dp else 150.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, Ui2.controlShape), contentAlignment = Alignment.Center) {
                    when {
                        bitmap != null -> Image(bitmap.asImageBitmap(), "Belegvorschau, erste Seite",
                            Modifier.fillMaxSize().clickable(onClickLabel = "Original öffnen", onClick = actions.onOpenOriginal), contentScale = ContentScale.Fit)
                        loading -> CircularProgressIndicator()
                        else -> Text(previewMessage, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                }
                Ui2SecondaryButton("Original öffnen", actions.onOpenOriginal, Modifier.fillMaxWidth().testTag("receipt_review_original"),
                    enabled = bitmap != null, icon = Icons.AutoMirrored.Filled.OpenInNew)
            }
        }
        val right: @Composable ColumnScope.() -> Unit = {
            Ui2Card {
                BelegAngabe.entries.forEachIndexed { index, field ->
                    if (index > 0) Ui2RowDivider()
                    val hint = hints.firstOrNull { it.angabe == field }
                    val (label, value, icon) = when (field) {
                        BelegAngabe.AUSSTELLER -> Triple("Aussteller", receipt.aussteller, Icons.Outlined.Business)
                        BelegAngabe.BETRAG -> Triple("Betrag", NumberFormatter.format(receipt.bruttobetrag), Icons.Outlined.Payments)
                        BelegAngabe.DATUM -> Triple("Datum", DateFormatUtils.safeFormat(receipt.datum), Icons.Outlined.CalendarMonth)
                        BelegAngabe.OBJEKT -> Triple("Objekt", listOfNotNull(propertyName, receipt.wohneinheit.takeIf { propertyName != null && it.isNotBlank() })
                            .joinToString(" · "), Icons.Outlined.Home)
                        BelegAngabe.KATEGORIE -> Triple("Kategorie", receipt.unterkategorie.ifBlank { receipt.hauptkategorie }, Icons.Outlined.Sell)
                    }
                    ReviewRow(field, label, value, icon, hint?.text, actions.onEdit)
                }
            }
            knowledge()
            error?.let { Text(it, Modifier.testTag("receipt_review_error"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            val blocked = hints.any { it.verhindertBestaetigung }
            if (blocked) Text("Ergänze zuerst Betrag und Datum. Danach kannst du den Beleg bestätigen.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Ui2PrimaryButton(if (saving) "Wird gespeichert …" else "Angaben bestätigen", actions.onConfirm,
                Modifier.fillMaxWidth().testTag("receipt_review_confirm"), enabled = !blocked && !saving, icon = Icons.Default.Check)
            Ui2SecondaryButton("Alle Belegdetails", actions.onDetails, Modifier.fillMaxWidth().testTag("receipt_review_details"))
            Text("Die Bestätigung ersetzt nicht die DATEV-Freigabe. Diese erteilst du weiterhin in den Belegdetails.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (twoColumns) Ui2Columns(left, right) else { left(); right() }
    }
}

@Composable
private fun ReviewRow(field: BelegAngabe, label: String, value: String, icon: ImageVector, hint: String?, onEdit: () -> Unit) =
    Ui2ListRow(value.ifBlank { "Fehlt" }, Modifier.testTag("receipt_review_${field.name}"), subtitle = hint ?: label, icon = icon,
        tone = if (hint == null) Ui2Tone.Success else Ui2Tone.Warning, onClick = onEdit)

/** Fortschritt eines Ablaufs in Schritten; [current] ist der Schritt, der gerade bearbeitet wird. */
@Composable
internal fun StepProgress(steps: List<String>, current: Int, modifier: Modifier = Modifier) {
    val active = Ui2Tone.Success.colors.content
    val muted = MaterialTheme.colorScheme.outlineVariant
    Row(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Schritt ${current + 1} von ${steps.size}: ${steps[current]}" }) {
        steps.forEachIndexed { index, label ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f), 2.dp, if (index == 0) androidx.compose.ui.graphics.Color.Transparent else if (index <= current) active else muted)
                    Surface(Modifier.size(28.dp), shape = CircleShape, color = if (index <= current) active else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (index <= current) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant) {
                        Box(contentAlignment = Alignment.Center) {
                            if (index < current) Icon(Icons.Default.Check, null, Modifier.size(16.dp))
                            else Text("${index + 1}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    HorizontalDivider(Modifier.weight(1f), 2.dp, if (index == steps.lastIndex) androidx.compose.ui.graphics.Color.Transparent else if (index < current) active else muted)
                }
                // Bei großer Schrift passt nur der aktuelle Name; vorgelesen wird immer der ganze Stand.
                if (index == current || LocalDensity.current.fontScale <= 1.3f) Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                    color = if (index == current) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
