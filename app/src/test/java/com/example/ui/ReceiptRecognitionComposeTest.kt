package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.app.belege.BelegTextStueck
import com.example.data.*
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Beleg ohne KI lesen, prüfen und speichern. Die Texterkennung selbst ist durch erfundene Zeilen ersetzt. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class ReceiptRecognitionComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val draft get() = ViewModelProvider(ui.activity)[ReceiptCaptureDraft::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val invoice = listOf("Dachbau Muster GmbH", "Rechnung Nr. 2026-118", "Musterstr. 12", "18.11.2026", "Rechnungsbetrag 245,00 €")

    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }; ui.waitForIdle() }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(400); ui.waitForIdle(); onView(isRoot()).captureRoboImage("build/reports/recognition/$name.png") }

    private fun start(lines: List<String> = invoice, transaction: BankTransaction? = null) {
        listOf(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", adresse = "Musterstraße 12"),
            PropertyMetadata(id = 72, propertyId = "haus-b", name = "Haus B", adresse = "Beispielweg 3")).forEach { property ->
            ui.runOnIdle { vm.createProperty(property, emptyList()) }
            ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == property.propertyId } }
        }
        ui.runOnIdle {
            vm.readReceiptText = { listOf(lines.mapIndexed { i, text -> BelegTextStueck(text, 0, i * 40, 500, i * 40 + 20) }) }
        }
        transaction?.let { runBlocking { db.bankDao().upsertAccount(BankAccount("konto", "Hauskonto")); db.bankDao().insertTransactions(listOf(it)) } }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.count { it.propertyId.startsWith("haus-") } == 2 && (transaction == null || vm.bankTransactions.value.size == 1) }
        ui.runOnIdle { vm.selectProperty("haus-b"); vm.setScreen(AppScreen.ADD_RECEIPT) }; waitFor("scan_manual_button")
        ui.runOnIdle { draft.files = listOf(SelectedFile(Uri.parse("file:///erfunden.jpg"), "Rechnung.jpg", false, listOf(Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888)))) }
        waitFor("read_receipt_button")
    }
    private fun read() { ui.onNodeWithTag("read_receipt_button").performScrollTo().performClick(); waitFor("receipt_read_result") }

    @Test fun readsMarksLinksAndLearnsWithoutAi() {
        start(transaction = BankTransaction("t1", "konto", "2026-11-25", amount = -245.0, counterparty = "Dachbau Muster", purpose = "Rechnung 2026-118"))
        capture("handy-erfassen"); ui.onNodeWithTag("trigger_gemini_analysis_button").assertDoesNotExist()
        read(); capture("handy-ergebnis")
        ui.runOnIdle { assertEquals(listOf("Dachbau Muster GmbH", "2026-11-18", "245,00", "haus-a", "Renovierungs- / Reparaturkosten & Investitionen"), listOf(draft.vendor, draft.date, draft.amount, draft.propertyId, draft.category)) }
        ui.onNodeWithText("Beleg gelesen. 3 Angaben bitte prüfen.").assertExists()
        ui.onNodeWithTag("receipt_bank_match").performScrollTo().assertIsOn()
        ui.runOnIdle { assertEquals("Dach & Fassade" to "4830", draft.subcategory to draft.account) }
        ui.onNodeWithTag("receipt_hint_KATEGORIE").performScrollTo(); capture("handy-hinweise")
        // Eine Änderung erledigt den Hinweis.
        ui.onNodeWithTag("edit_aussteller").performScrollTo().performTextReplacement("Dachbau Muster"); ui.waitForIdle()
        ui.onNodeWithTag("receipt_hint_AUSSTELLER").assertDoesNotExist()
        ui.runOnIdle { draft.category = "Betriebs- / Nebenkosten"; draft.subcategory = "Hausverwaltungskosten"; draft.account = "4970" }
        ui.activityRule.scenario.recreate(); waitFor("receipt_read_result")
        ui.runOnIdle { assertEquals("Dachbau Muster", draft.vendor) }
        ui.onNodeWithTag("save_extracted_receipt_button").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankReceiptLinks.value.size == 1 && vm.learnedRules.value.any { it.aussteller == "Dachbau Muster" } }
        assertEquals("t1", vm.bankReceiptLinks.value.single().transactionId)
        assertEquals("haus-a", runBlocking { db.receiptDao().getAllReceiptsList() }.single().propertyId)
        // Derselbe Beleg noch einmal: Die einmal gewählte Kategorie ist ein markierter Vorschlag, der doppelte Beleg fällt auf.
        ui.runOnIdle { vm.setScreen(AppScreen.ADD_RECEIPT) }; waitFor("scan_manual_button")
        ui.runOnIdle { draft.files = listOf(SelectedFile(Uri.parse("file:///erfunden.jpg"), "Rechnung.jpg", false, listOf(Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888)))) }
        waitFor("read_receipt_button"); read(); ui.onNodeWithTag("receipt_read_duplicate").assertExists()
        ui.runOnIdle { assertEquals("Hausverwaltungskosten", draft.subcategory); assertEquals(setOf(com.example.app.belege.BelegAngabe.DATUM, com.example.app.belege.BelegAngabe.KATEGORIE), draft.hints.keys) }
    }

    @Test fun nothingReadableIsSaidClearly() {
        start(emptyList()); ui.onNodeWithTag("read_receipt_button").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Beleg neu lesen").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Auf dem Beleg wurde kein Text erkannt", substring = true).assertExists()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsResultBesideTheForm() { start(); read(); capture("tablet-ergebnis"); ui.onNodeWithTag("receipt_hint_OBJEKT").assertDoesNotExist() }

    @Test @Config(qualifiers = "w320dp-h640dp-port-night-320dpi") fun smallDarkScreenKeepsHintsReadable() { start(); read(); capture("klein-dunkel"); ui.onNodeWithTag("receipt_hint_KATEGORIE").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-hinweise") }

    private fun import(name: String, xml: ByteArray) {
        val source = java.io.File(ui.activity.cacheDir, name).apply { writeBytes(xml) }
        val expected = draft.files.size + 1
        ui.runOnIdle { draft.importOriginals(ui.activity, listOf(Uri.fromFile(source))) }
        ui.waitUntilAndroidState(15_000) { !draft.importing && draft.files.size == expected }
        waitFor("read_receipt_button")
    }

    @Test @Config(shadows = [PdfPreviewUnavailableShadow::class]) fun eInvoiceIsReadFromTheFileAndSavedWithItsOriginal() {
        start(transaction = BankTransaction("t1", "konto", "2026-11-25", amount = -245.0, counterparty = "Dachbau Muster", purpose = "RE-2026-118"))
        ui.runOnIdle { draft.files = emptyList(); vm.readReceiptText = { error("Texterkennung wird für E-Rechnungen nicht gebraucht") } }
        val xml = ERechnungBeispiele.cii().toByteArray()
        import("Rechnung.xml", xml); read(); capture("handy-e-rechnung")
        ui.onNodeWithText("E-Rechnung gelesen. Eine Angabe bitte prüfen.").assertExists()
        ui.runOnIdle { assertEquals(listOf("Dachbau Muster GmbH", "2026-11-18", "245,00", "haus-a", "Überweisung", 2), listOf(draft.vendor, draft.date, draft.amount, draft.propertyId, draft.paymentMethod, draft.items.size)) }
        ui.onNodeWithTag("save_extracted_receipt_button").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankReceiptLinks.value.size == 1 }
        val receipt = runBlocking { db.receiptDao().getAllReceiptsList() }.single()
        assertEquals(2, receipt.getPositionenList().size); assertEquals("application/pdf", receipt.originalMimeType)
        val document = runBlocking { db.managedDocumentDao().getAllByReceiptId(receipt.internalId) }.single()
        assertArrayEquals(xml, ERechnungDatei.anhaenge(LocalOriginalPath.resolve(ui.activity, document.localUri).readBytes()).single())
    }

    @Test @Config(shadows = [PdfPreviewUnavailableShadow::class]) fun twoEInvoicesAreNotMixedIntoOneReceipt() {
        start(); ui.runOnIdle { draft.files = emptyList() }
        import("Eins.xml", ERechnungBeispiele.cii().toByteArray()); import("Zwei.xml", ERechnungBeispiele.ubl().toByteArray())
        ui.onNodeWithTag("read_receipt_button").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("2 E-Rechnungen", substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { assertEquals("", draft.vendor) }
    }

    @Test fun aiCanBeSwitchedOff() {
        ui.runOnIdle { vm.setAiEnabled(false) }
        assertFalse(com.example.api.AiProviderSettings.loadState(ui.activity).aiEnabled); assertFalse(vm.aiProviderState.value.ready)
        val error = runCatching { runBlocking { com.example.api.AiProviders.reading(ui.activity).readReceipt("Text", emptyList(), null) } }.exceptionOrNull()
        assertTrue(error is com.example.api.AiDisabledException)
        ui.runOnIdle { vm.setAiEnabled(true) }; assertTrue(vm.aiProviderState.value.aiEnabled)
    }
}

/** Androids PDF-Anzeige braucht Bausteine, die es auf dieser JVM nicht gibt. Hier meldet sie das als gewöhnlichen Lesefehler; das PDF selbst prüft [ERechnungTest]. */
@org.robolectric.annotation.Implements(android.graphics.pdf.PdfRenderer::class)
class PdfPreviewUnavailableShadow {
    @org.robolectric.annotation.Implementation
    fun __constructor__(@Suppress("UNUSED_PARAMETER") input: android.os.ParcelFileDescriptor) { throw java.io.IOException("Keine PDF-Anzeige auf dieser JVM") }
}
