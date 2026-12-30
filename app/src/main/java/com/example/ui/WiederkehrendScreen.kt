package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.app.gehirn.Wiederkehrend
import com.example.app.gehirn.WiederkehrendStand
import com.example.data.Receipt
import com.example.util.DateFormatUtils
import java.time.LocalDate
import kotlin.math.abs

private fun day(date: LocalDate) = DateFormatUtils.safeFormat(date.toString())

/** Titel und Unterzeile für „Zu erledigen“; null, wenn nichts fehlt. */
internal fun missingRecurring(items: List<Wiederkehrend>): Pair<String, String>? {
    val missing = items.filter { it.fehlt }
    return when (missing.size) {
        0 -> null
        1 -> missing.single().let { "${it.name}: Rechnung fehlt vermutlich" to "${it.rhythmus.text}, erwartet um den ${day(it.naechste)}" }
        else -> "${missing.size} regelmäßige Rechnungen fehlen vermutlich" to missing.map { it.name }.distinct().joinToString(", ")
    }
}

/** Hinweis am Beleg, wenn der Betrag deutlich vom bisher Üblichen abweicht. */
@Composable
internal fun UnusualAmountNotice(items: List<Wiederkehrend>, receipt: Receipt) {
    val unusual = items.firstNotNullOfOrNull { it.auffaellig(receipt.id) } ?: return
    Ui2Notice("Betrag ${abs(unusual.prozent)} % ${if (unusual.prozent > 0) "höher" else "niedriger"} als sonst. Üblich waren ${NumberFormatter.format(unusual.ueblich)}. Bitte prüfen.",
        Ui2Tone.Warning, Icons.Outlined.WarningAmber, "receipt_unusual_amount")
}

/** Regelmäßige Ausgaben: was fehlt, was als Nächstes kommt und was nicht mehr kommt. */
@Composable
internal fun WiederkehrendPage(viewModel: ReceiptViewModel, onBack: () -> Unit) {
    val items by viewModel.wiederkehrend.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val transactions by viewModel.bankTransactions.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    BoxWithConstraints {
        val wide = usesTwoColumns(maxWidth.value - 2 * Ui2.screenPaddingTablet.value, LocalDensity.current.fontScale)
        Ui2Page("Regelmäßige Ausgaben", "Aus deinen Belegen und Buchungen erkannt", onBack, "recurring") {
            val name = { id: String -> properties.firstOrNull { it.propertyId == id }?.let { it.name.ifBlank { it.adresse } }.orEmpty() }
            val group: @Composable ColumnScope.(String, String, List<Wiederkehrend>) -> Unit = { title, tag, rows ->
                if (rows.isNotEmpty()) Ui2Section(title, Modifier.testTag(tag)) {
                    rows.forEachIndexed { index, item ->
                        if (index > 0) Ui2RowDivider()
                        key(item.schluessel, item.rhythmus, item.letzte) { RecurringRow(item, name(item.propertyId)) { viewModel.wiederkehrendErinnern(item.schluessel, it) } }
                    }
                }
            }
            val (active, quiet) = items.partition { it.erinnern }
            val current: @Composable ColumnScope.() -> Unit = {
                if (items.isEmpty()) Ui2Notice("Noch nichts erkannt. Die App braucht mindestens zwei ähnliche Belege im Abstand von einem halben oder ganzen Jahr, bei kürzeren Abständen drei.",
                    Ui2Tone.Info, Icons.Outlined.EventRepeat, "recurring_empty")
                group("Fehlt vermutlich", "recurring_missing", active.filter { it.stand == WiederkehrendStand.FEHLT })
                group("Kommt als Nächstes", "recurring_expected", active.filter { it.stand == WiederkehrendStand.ERWARTET })
            }
            val rest: @Composable ColumnScope.() -> Unit = {
                group("Kommt wohl nicht mehr", "recurring_ended", active.filter { it.stand == WiederkehrendStand.BEENDET })
                group("Ohne Erinnerung", "recurring_quiet", quiet)
                val bankUntil = transactions.maxOfOrNull { it.bookingDate }?.takeIf { items.any { item -> item.letzte.perBank } }
                SettingsInfo("Gut zu wissen", "Die App vergleicht Händler, Abstand und Betrag. Es sind Vermutungen, sie bucht und ändert nichts." +
                    if (bankUntil == null) "" else " Zahlungen über die Bank kennt sie nur bis zum letzten Import: ${DateFormatUtils.safeFormat(bankUntil)}.")
            }
            if (wide) Ui2Columns(current, rest) else { current(); rest() }
        }
    }
}

@Composable
private fun RecurringRow(item: Wiederkehrend, property: String, onRemind: (Boolean) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val missing = item.fehlt
    val time = when (item.stand) {
        WiederkehrendStand.BEENDET -> "zuletzt am ${day(item.letzte.datum)}"
        WiederkehrendStand.FEHLT -> "erwartet um den ${day(item.naechste)}"
        WiederkehrendStand.ERWARTET -> "etwa am ${day(item.naechste)}"
    }
    ReceiptExpandRow("${item.name} · ${NumberFormatter.format(item.ueblich)}", "${item.rhythmus.text}, $time",
        if (missing) Icons.Outlined.WarningAmber else Icons.Outlined.EventRepeat,
        if (missing) Ui2Tone.Warning else if (item.erinnern && item.stand != WiederkehrendStand.BEENDET) Ui2Tone.Ai else Ui2Tone.Neutral, open,
        Modifier.testTag("recurring_${item.schluessel}")) { open = !open }
    if (open) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Ui2.spacing)) {
        if (property.isNotBlank()) Ui2FactRow("Immobilie", property)
        item.zahlungen.takeLast(4).reversed().forEach { Ui2FactRow(day(it.datum) + if (it.belegId == null) " · nur Buchung" else "", NumberFormatter.format(it.betrag)) }
        if (item.zahlungen.size > 4) Text("und ${item.zahlungen.size - 4} ältere", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        if (item.stand != WiederkehrendStand.BEENDET || !item.erinnern) Ui2SecondaryButton(if (item.erinnern) "Nicht mehr erinnern" else "Wieder erinnern", { onRemind(!item.erinnern) },
            Modifier.fillMaxWidth().testTag("recurring_remind"), icon = if (item.erinnern) Icons.Outlined.NotificationsOff else Icons.Outlined.NotificationsNone)
    }
}
