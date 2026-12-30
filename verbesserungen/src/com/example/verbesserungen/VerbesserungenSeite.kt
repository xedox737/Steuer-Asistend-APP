package com.example.verbesserungen

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.api.AiAnalysisException
import com.example.ui.KiAnschluss
import com.example.ui.ReceiptViewModel
import com.example.ui.Ui2
import com.example.ui.Ui2Badge
import com.example.ui.Ui2Card
import com.example.ui.Ui2Columns
import com.example.ui.Ui2ListRow
import com.example.ui.Ui2Notice
import com.example.ui.Ui2Page
import com.example.ui.Ui2PrimaryButton
import com.example.ui.Ui2RowDivider
import com.example.ui.Ui2SecondaryButton
import com.example.ui.Ui2Section
import com.example.ui.Ui2SegmentedControl
import com.example.ui.Ui2Tone
import com.example.ui.usesTwoColumns
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val NEUE_IDEE = "\u0000neu"
private val eigeneSeiten = setOf("more", "verbesserungen", "verbesserungen_detail")

private val Thema.icon get() = when (this) {
    Thema.KORREKTUR -> Icons.Outlined.Edit
    Thema.WEG -> Icons.AutoMirrored.Outlined.Undo
    Thema.SUCHE -> Icons.Outlined.Search
    Thema.DAUER -> Icons.Outlined.Schedule
    Thema.FEHLER -> Icons.Outlined.WarningAmber
}
private val Thema.tone get() = if (this == Thema.FEHLER) Ui2Tone.Warning else Ui2Tone.Ai

/** „Verbesserungen“ nach Vorlage. Auf breiten Fenstern steht der Vorschlag daneben. */
@Composable
internal fun VerbesserungenSeite(viewModel: ReceiptViewModel, aufzeichnung: Aufzeichnung, onBack: () -> Unit) {
    val context = LocalContext.current
    val stand by aufzeichnung.stand.collectAsStateWithLifecycle()
    val anzahl by aufzeichnung.anzahl.collectAsStateWithLifecycle()
    // null: wird noch ausgewertet.
    val alle by produceState<List<Vorschlag>?>(null, anzahl) { value = withContext(Dispatchers.Default) { Auswertung.vorschlaege(aufzeichnung.ereignisse()) } }
    var offen by rememberSaveable { mutableStateOf<String?>(null) }
    var loeschen by rememberSaveable { mutableStateOf(false) }

    val sichtbar = alle.orEmpty().filter { stand.urteile[it.id]?.verworfen != true }
    val (imBericht, neu) = sichtbar.partition { stand.urteile[it.id]?.imBericht == true }
    val vorschlag = sichtbar.firstOrNull { it.id == offen }
    val idee = stand.ideen.firstOrNull { it.id == offen }
    val detailOffen = vorschlag != null || idee != null || offen == NEUE_IDEE
    BackHandler { if (detailOffen) offen = null else onBack() }

    if (loeschen) AlertDialog({ loeschen = false }, title = { Text("Aufzeichnung löschen?") },
        text = { Text("Alle Beobachtungen, Bewertungen und eigenen Ideen werden gelöscht. Deine Belege und anderen Daten bleiben unverändert.") },
        confirmButton = { TextButton({ loeschen = false; offen = null; aufzeichnung.allesLoeschen() }, Modifier.testTag("verbesserungen_delete_confirm")) { Text("Löschen") } },
        dismissButton = { TextButton({ loeschen = false }) { Text("Abbrechen") } })

    val detail: @Composable ColumnScope.() -> Unit = {
        key(offen) {
            if (vorschlag != null) VorschlagDetail(viewModel, vorschlag, stand.urteile[vorschlag.id] ?: Urteil(), aufzeichnung) { offen = null }
            else IdeeDetail(idee, letzteSeite(aufzeichnung), aufzeichnung) { offen = null }
        }
    }
    BoxWithConstraints(Modifier.imePadding()) {
        val breit = usesTwoColumns(maxWidth.value - 2 * Ui2.screenPaddingTablet.value, LocalDensity.current.fontScale)
        if (detailOffen && !breit) {
            Ui2Page(if (vorschlag != null) "Vorschlag" else if (idee != null) "Idee" else "Neue Idee", "Verbesserungen · Test-App", { offen = null }, "verbesserungen_detail") { detail() }
            return@BoxWithConstraints
        }
        Ui2Page("Verbesserungen", "Nur für dich in der Test-App", onBack, "verbesserungen") {
            val liste: @Composable ColumnScope.() -> Unit = {
                Ui2Notice("Nur in der Test-App. Aufgezeichnet wird nur, was du tust – keine Namen, Beträge oder Belege.", Ui2Tone.Warning, Icons.Outlined.Lock, "verbesserungen_privacy")
                Ui2Card(Modifier.testTag("verbesserungen_neu")) {
                    Kopf("Neue Vorschläge", neu.size)
                    if (neu.isEmpty()) Text(if (alle == null) "Wird ausgewertet …" else if (imBericht.isEmpty()) "Noch nichts aufgefallen. Benutze die App wie gewohnt; Vorschläge erscheinen, sobald sich etwas wiederholt." else "Alle Vorschläge sind bewertet.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Zeilen(neu) { offen = it }
                }
                if (imBericht.isNotEmpty()) Ui2Card(Modifier.testTag("verbesserungen_bericht")) { Kopf("Im Bericht", imBericht.size); Zeilen(imBericht) { offen = it } }
                Ui2Card(Modifier.testTag("verbesserungen_ideen")) {
                    Kopf("Von dir notiert", stand.ideen.size)
                    stand.ideen.forEach {
                        Ui2ListRow(it.text, Modifier.testTag("idee_${it.id}"), if (it.seite.isEmpty()) Bericht.tag(it.zeit) else "Seite: ${Seiten.name(it.seite)}", Icons.Outlined.Lightbulb, Ui2Tone.Info, onClick = { offen = it.id })
                        Ui2RowDivider()
                    }
                    Ui2ListRow("Idee notieren", Modifier.testTag("idee_neu"), "Seite und Zeitpunkt werden gemerkt", Icons.Outlined.Add, Ui2Tone.Info, onClick = { offen = NEUE_IDEE })
                }
                val umfang = imBericht.size + stand.ideen.size
                Ui2PrimaryButton(if (umfang == 0) "Bericht teilen" else "Bericht teilen ($umfang)", { teilen(context, Bericht.text(BuildConfig.VERSION_NAME, "Android ${Build.VERSION.RELEASE}, ${Build.MODEL}", aufzeichnung.ereignisse(), sichtbar, stand)) },
                    Modifier.fillMaxWidth().testTag("verbesserungen_share"), enabled = umfang > 0, icon = Icons.Outlined.Share)
                Text(if (umfang == 0) "Der Bericht enthält Vorschläge, die du mit „In den Bericht“ auswählst, und deine Ideen." else "Du wählst selbst, an wen er geht. Er enthält auch, welche Seiten du wie oft öffnest.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (anzahl > 0 || stand != Stand()) TextButton({ loeschen = true }, Modifier.fillMaxWidth().testTag("verbesserungen_delete")) { Text("Aufzeichnung löschen", color = MaterialTheme.colorScheme.error) }
            }
            if (breit) Ui2Columns(liste) {
                if (detailOffen) detail() else Ui2Notice("Tippe links auf einen Vorschlag, um ihn anzusehen und zu bewerten.", Ui2Tone.Info, Icons.Outlined.Lightbulb, "verbesserungen_pick")
            } else liste()
        }
    }
}

@Composable
private fun Kopf(titel: String, anzahl: Int) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(titel, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    if (anzahl > 0) Ui2Badge("$anzahl", Ui2Tone.Ai)
}

@Composable
private fun Zeilen(vorschlaege: List<Vorschlag>, onOpen: (String) -> Unit) = vorschlaege.forEachIndexed { i, v ->
    if (i > 0) Ui2RowDivider()
    Ui2ListRow(v.titel, Modifier.testTag("vorschlag_${v.id}"), v.kurz, v.thema.icon, v.thema.tone, onClick = { onOpen(v.id) })
}

@Composable
private fun ColumnScope.VorschlagDetail(viewModel: ReceiptViewModel, v: Vorschlag, urteil: Urteil, aufzeichnung: Aufzeichnung, onDone: () -> Unit) {
    Ui2Card(Modifier.testTag("vorschlag_text")) {
        Ui2ListRow(v.titel, subtitle = listOf(Seiten.name(v.seite), "seit ${Bericht.tag(v.seit)}").filter(String::isNotBlank).joinToString(" · "), icon = v.thema.icon, tone = v.thema.tone)
        Text(v.text, style = MaterialTheme.typography.bodyLarge)
        KiAusarbeiten(viewModel, v, urteil.ki) { text -> aufzeichnung.urteilen(v.id) { it.copy(ki = text) } }
    }
    Ui2Section("Woran die App das merkt", Modifier.testTag("vorschlag_beobachtungen")) {
        v.beobachtungen.forEachIndexed { i, b ->
            if (i > 0) Ui2RowDivider()
            Ui2ListRow(b.was, subtitle = b.dazu, icon = Icons.AutoMirrored.Outlined.FormatListBulleted, tone = Ui2Tone.Neutral)
        }
    }
    Ui2Section("Wie wichtig ist dir das?") {
        Ui2SegmentedControl(listOf("Egal", "Gut", "Wichtig"), urteil.wichtig, { wahl -> aufzeichnung.urteilen(v.id) { it.copy(wichtig = wahl) } }, Modifier.testTag("vorschlag_wichtig"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (urteil.imBericht) Ui2SecondaryButton("Aus dem Bericht", { aufzeichnung.urteilen(v.id) { it.copy(imBericht = false) } }, Modifier.weight(1f).testTag("vorschlag_raus"), icon = Icons.AutoMirrored.Outlined.Undo)
        else Ui2PrimaryButton("In den Bericht", { aufzeichnung.urteilen(v.id) { it.copy(imBericht = true) }; onDone() }, Modifier.weight(1f).testTag("vorschlag_bericht"), icon = Icons.Outlined.Check)
        Ui2SecondaryButton("Verwerfen", { aufzeichnung.urteilen(v.id) { it.copy(verworfen = true, imBericht = false) }; onDone() }, Modifier.weight(1f).testTag("vorschlag_verwerfen"), icon = Icons.Outlined.Close)
    }
}

/** Nur auf Antippen und nur mit eingerichteter KI. Gesendet werden Auffälligkeit, Seite und Zahlen. */
@Composable
private fun KiAusarbeiten(viewModel: ReceiptViewModel, v: Vorschlag, text: String, onText: (String) -> Unit) {
    val context = LocalContext.current
    val ki by viewModel.aiProviderState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var laeuft by remember { mutableStateOf(false) }
    var fehler by remember { mutableStateOf<String?>(null) }
    if (text.isNotBlank()) {
        Ui2RowDivider()
        Text("Von der KI ausgearbeitet", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, Modifier.testTag("vorschlag_ki_text"), style = MaterialTheme.typography.bodyMedium)
    }
    if (!KiAnschluss.vorhanden || !ki.ready) return
    Ui2SecondaryButton(if (laeuft) "KI arbeitet …" else if (text.isBlank()) "Mit KI ausarbeiten" else "Neu ausarbeiten", {
        laeuft = true; fehler = null
        scope.launch {
            try {
                val antwort = KiAnschluss.formulieren(context, Bericht.auftrag(v))?.trim()?.take(1_000)
                if (antwort.isNullOrBlank()) fehler = "Die KI hat keinen Vorschlag geliefert." else onText(antwort)
            } catch (e: CancellationException) { throw e }
            catch (e: AiAnalysisException) { fehler = e.userMessage }
            catch (_: Exception) { fehler = "Die KI ist gerade nicht erreichbar." }
            finally { laeuft = false }
        }
    }, Modifier.fillMaxWidth().testTag("vorschlag_ki"), enabled = !laeuft, icon = Icons.Outlined.AutoAwesome)
    Text(fehler ?: "Gesendet werden nur diese Beobachtungen, keine Belege oder Namen.", style = MaterialTheme.typography.bodySmall,
        color = if (fehler != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ColumnScope.IdeeDetail(idee: Idee?, aktuelleSeite: String, aufzeichnung: Aufzeichnung, onDone: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(idee?.text.orEmpty()) }
    val seite = idee?.seite ?: aktuelleSeite
    Ui2Card(Modifier.testTag("idee_form")) {
        OutlinedTextField(text, { text = it.take(1_000) }, Modifier.fillMaxWidth().testTag("idee_text"), label = { Text("Was soll besser werden?") }, minLines = 3, shape = Ui2.controlShape)
        if (seite.isNotEmpty()) Text("Seite: ${Seiten.name(seite)}", Modifier.testTag("idee_seite"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Der Text steht so im Bericht. Schreibe keine Namen hinein, wenn du ihn weitergibst.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Ui2PrimaryButton("Speichern", {
            aufzeichnung.ideeSpeichern(idee?.copy(text = text.trim()) ?: Idee(UUID.randomUUID().toString(), System.currentTimeMillis(), seite, text.trim())); onDone()
        }, Modifier.weight(1f).testTag("idee_speichern"), enabled = text.isNotBlank(), icon = Icons.Outlined.Check)
        if (idee != null) Ui2SecondaryButton("Löschen", { aufzeichnung.ideeLoeschen(idee.id); onDone() }, Modifier.weight(1f).testTag("idee_loeschen"), icon = Icons.Outlined.DeleteOutline)
    }
}

/** Die Seite, von der aus „Verbesserungen“ geöffnet wurde. */
private fun letzteSeite(aufzeichnung: Aufzeichnung) = aufzeichnung.ereignisse().lastOrNull { it.art == Art.SEITE && it.wo !in eigeneSeiten }?.wo.orEmpty()

private fun teilen(context: Context, text: String) = context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
    .putExtra(Intent.EXTRA_SUBJECT, "ImmoPilot Test – Verbesserungen").putExtra(Intent.EXTRA_TEXT, text), "Bericht teilen"))
