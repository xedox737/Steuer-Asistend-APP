package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.*
import com.example.ui.theme.MyApplicationTheme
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

/** „Dokumente“ in der echten App: Übersicht mit Ordnern, Details, Bearbeiten und Papierkorb. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class DocumentsComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))

    private fun document(id: String, title: String, type: ManagedDocumentType, property: String = "haus-a", reviewed: Boolean = false, unit: String? = null) =
        ManagedDocument(id, property, unit, documentType = type.name, title = title, originalFilename = "$title.pdf", documentDate = "2026-11-15",
            ocrText = "Text $title", reviewStatus = if (reviewed) DocumentReviewStatus.GEPRUEFT.name else DocumentReviewStatus.PRUEFEN.name)

    private fun seed() {
        fun unit(id: String) = listOf(WohneinheitStatus("WE01", "WE01", "Vermietet", "Mieter Test", 500.0, 60.0, "2020-01-01", id))
        ui.runOnIdle {
            vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A"), unit("we-a"))
        }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-a" } }
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 72, propertyId = "haus-b", name = "Haus B"), unit("we-b")) }
        ui.waitUntilAndroidState(15_000) { vm.propertyMetadata.value?.propertyId == "haus-b" }
        runBlocking {
            db.managedDocumentDao().upsert(document("vertrag", "Mietvertrag WE01", ManagedDocumentType.MIETVERTRAG, reviewed = true, unit = "we-a"))
            db.managedDocumentDao().upsert(document("rechnung", "Handwerkerrechnung", ManagedDocumentType.RECHNUNG))
            db.managedDocumentDao().upsert(document("fremd", "Police Haus B", ManagedDocumentType.SONSTIGES, "haus-b"))
        }
        ui.runOnIdle { vm.setScreen(AppScreen.DOCUMENTS) }; waitFor("documents_list")
        ui.waitUntilAndroidState(15_000) { vm.managedDocuments.value.size == 3 }; ui.waitForIdle()
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/documents/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun shown(id: String) = ui.onNodeWithTag("documents_list").performScrollToNode(hasTestTag("document_card_$id"))
    private fun hidden(id: String) = ui.onNodeWithTag("document_card_$id").assertDoesNotExist()

    private fun tap(tag: String) { ui.onNodeWithTag(tag).performClick(); ui.waitForIdle() }
    private fun toTag(tag: String) = ui.onNodeWithTag("documents_list").performScrollToNode(hasTestTag(tag))
    private fun folder(name: String) { toTag("document_folder_$name"); tap("document_folder_$name"); waitFor("documents_folder") }
    private fun stored(id: String) = runBlocking { db.managedDocumentDao().getById(id)!! }
    private fun openRechnung() { toTag("document_card_rechnung"); tap("document_card_rechnung"); waitFor("document_detail") }

    @Test fun propertyFilterOnlyChangesTheView() {
        seed(); capture("handy-uebersicht")
        ui.onNodeWithText("3 Dokumente · 2 zu prüfen").assertExists()
        listOf("rechnung", "fremd").forEach(::shown); toTag("document_folder_SONSTIGES"); capture("handy-ordner")
        toTag("document_property_filter"); tap("document_property_filter"); capture("handy-objektwahl")
        ui.onNode(hasText("Haus A") and hasAnyAncestor(hasTestTag("document_property_filter_choices"))).performClick(); ui.waitForIdle()
        shown("rechnung"); hidden("fremd")
        assertEquals("haus-b", vm.propertyMetadata.value?.propertyId)
        assertEquals(3, vm.managedDocuments.value.size)
        folder("SONSTIGES"); ui.onNodeWithTag("document_card_rechnung").assertExists(); hidden("vertrag"); hidden("fremd")
        back(); folder("MIETE"); ui.onNodeWithTag("document_card_vertrag").assertExists(); hidden("rechnung"); capture("handy-mietvertraege")
        back(); waitFor("documents_list"); assertEquals(AppScreen.DOCUMENTS, vm.currentScreen.value)
    }

    @Test fun searchFindsTheTenantAndKeepsEverything() {
        seed(); ui.onNodeWithTag("document_search_query").performTextInput("Mieter Test"); ui.waitForIdle()
        shown("vertrag"); hidden("rechnung"); capture("handy-suche")
        ui.onNodeWithTag("document_search_query").performTextReplacement("gibtesnicht"); ui.waitForIdle()
        ui.onNodeWithText("Suche zurücksetzen").performClick(); ui.waitForIdle(); shown("rechnung")
    }

    @Test fun detailSurvivesRotationAndBackReturnsToTheFolder() {
        seed(); folder("SONSTIGES")
        tap("document_card_rechnung"); waitFor("document_detail"); capture("handy-detail")
        ui.onNodeWithTag("document_info").performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithText("Handwerkerrechnung.pdf").performScrollTo().assertIsDisplayed(); capture("handy-detail-info")
        ui.onNodeWithText("In Drive sichern").assertDoesNotExist()
        ui.activityRule.scenario.recreate(); waitFor("document_detail")
        ui.onNodeWithText("Handwerkerrechnung.pdf").assertExists()
        back(); waitFor("documents_folder"); ui.onNodeWithTag("document_card_rechnung").assertExists(); hidden("vertrag")
        back(); waitFor("documents_list"); assertEquals(AppScreen.DOCUMENTS, vm.currentScreen.value)
    }

    @Test fun missingDateComesFromTheTextAndConfirmingFinishesTheDocument() {
        seed()
        runBlocking { db.managedDocumentDao().upsert(document("rechnung", "Handwerkerrechnung", ManagedDocumentType.RECHNUNG).copy(documentDate = "", ocrText = "Rechnung vom 03.02.2024")) }
        ui.waitUntilAndroidState(15_000) { vm.managedDocuments.value.any { it.documentId == "rechnung" && it.documentDate.isBlank() } }
        openRechnung(); ui.onNodeWithText("Noch 2 Dinge offen").assertExists(); ui.onNodeWithText("Im Text gefunden: 03.02.2024").assertExists(); capture("handy-offen")
        tap("document_step_date"); capture("handy-datum"); tap("document_date_2024-02-03")
        ui.waitUntilAndroidState(15_000) { stored("rechnung").documentDate == "2024-02-03" }; ui.waitForIdle()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("document_step_date").fetchSemanticsNodes().isEmpty() }
        tap("document_step_confirm"); ui.onNodeWithTag("document_confirm").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { stored("rechnung").reviewStatus == "GEPRUEFT" }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("document_open_steps").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun editingSavesAndCancelKeepsTheOldValues() {
        seed(); openRechnung()
        ui.onNodeWithTag("document_edit").performScrollTo().performClick(); waitFor("document_edit_page"); capture("handy-bearbeiten")
        ui.onNodeWithTag("document_edit_title").performTextReplacement("Verworfen"); back(); waitFor("document_detail"); assertEquals("Handwerkerrechnung", stored("rechnung").title)
        ui.onNodeWithTag("document_edit").performScrollTo().performClick(); waitFor("document_edit_page")
        ui.onNodeWithTag("document_edit_title").performTextReplacement("Dachrechnung")
        ui.onNodeWithTag("document_edit_type").performScrollTo().performClick(); ui.waitForIdle()
        ui.onNode(hasText("Sanierungsunterlage") and hasAnyAncestor(hasTestTag("document_edit_type_choices"))).performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithTag("document_edit_save").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { stored("rechnung").title == "Dachrechnung" }; waitFor("document_detail")
        assertEquals(listOf("SANIERUNGSUNTERLAGE", "haus-a", "PRUEFEN"), stored("rechnung").let { listOf(it.documentType, it.propertyId, it.reviewStatus) })
    }

    @Test fun trashHidesTheDocumentAndRestoreBringsItBack() {
        seed(); openRechnung(); tap("document_trash"); capture("handy-papierkorb-frage"); tap("document_trash_confirm")
        waitFor("documents_list"); ui.waitUntilAndroidState(15_000) { vm.managedDocuments.value.size == 2 }; ui.waitForIdle(); hidden("rechnung")
        assertEquals("Text Handwerkerrechnung", stored("rechnung").ocrText)
        toTag("documents_trash"); tap("documents_trash"); waitFor("document_trash_rechnung"); capture("handy-papierkorb"); tap("document_restore_rechnung")
        ui.waitUntilAndroidState(15_000) { vm.managedDocuments.value.size == 3 }; back(); waitFor("documents_list"); shown("rechnung")
    }

    @Test fun evidenceOfARenovationStaysOutOfTheTrash() {
        seed()
        ui.runOnIdle { vm.saveRenovationMeasure(RenovationMeasure(propertyId = "haus-a", name = "Dach", evidence = listOf(RenovationEvidence("rechnung", RenovationEvidenceRole.entries.first())))) }
        ui.waitUntilAndroidState(15_000) { vm.renovationReview.value.measures.isNotEmpty() }
        openRechnung(); tap("document_trash"); tap("document_trash_confirm")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodes(hasText("Dach", substring = true) and hasAnyAncestor(hasTestTag("document_detail_operation_status"))).fetchSemanticsNodes().isNotEmpty() }
        capture("handy-nachweis"); assertFalse(DocumentTrash.isDeleted(stored("rechnung"))); ui.onNodeWithTag("document_detail").assertExists()
    }

    @Test fun imageFileIsShownInListPreviewAndFullScreen() {
        seed()
        val file = java.io.File(ui.activity.filesDir, "documents/foto.png").apply { parentFile!!.mkdirs() }
        android.graphics.Bitmap.createBitmap(300, 400, android.graphics.Bitmap.Config.ARGB_8888).apply {
            android.graphics.Canvas(this).run { drawColor(android.graphics.Color.WHITE); drawRect(40f, 40f, 260f, 90f, android.graphics.Paint().apply { color = android.graphics.Color.RED }) }
            file.outputStream().use { compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        runBlocking { db.managedDocumentDao().upsert(document("rechnung", "Handwerkerrechnung", ManagedDocumentType.RECHNUNG).copy(localUri = file.absolutePath, mimeType = "image/png", originalFilename = "foto.png")) }
        ui.waitUntilAndroidState(15_000) { vm.managedDocuments.value.any { it.localUri.isNotBlank() } }
        openRechnung(); ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("document_full").fetchSemanticsNodes().isNotEmpty() }; capture("handy-vorschau")
        ui.onNodeWithTag("document_page").assertDoesNotExist()
        listOf("document_open", "document_share").forEach { ui.onNodeWithTag(it).performScrollTo().assertIsEnabled() }
        ui.onNodeWithTag("document_full").performScrollTo().performClick(); ui.waitForIdle(); ui.onAllNodes(isDialog()).assertCountEquals(1)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsOverviewAndDocumentSideBySide() {
        seed(); waitFor("document_detail"); capture("tablet")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("document_preview").left >= bounds("document_search_query").right)
        assertTrue(bounds("document_open_steps").left >= bounds("document_preview").right)
        folder("MIETE"); tap("document_card_vertrag")
        ui.waitUntilAndroidState(15_000) { vm.shownDocumentId.value == "vertrag" }; capture("tablet-ordner")
        ui.onNodeWithTag("document_edit").performScrollTo().performClick(); waitFor("document_edit_page"); capture("tablet-bearbeiten")
        back(); waitFor("documents_folder"); back(); waitFor("documents_list")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed(); val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { DokumenteModul.Seite(model) }
        } } }
        waitFor("documents_list"); capture("klein-dunkel-200-uebersicht")
        shown("rechnung"); capture("klein-dunkel-200-zeile"); assertTrue(ui.onNodeWithTag("document_card_rechnung").getUnclippedBoundsInRoot().right <= 320.dp)
        ui.onNodeWithTag("document_card_rechnung").performClick(); waitFor("document_detail"); capture("klein-dunkel-200-detail")
        assertTrue(ui.onNodeWithTag("document_open").performScrollTo().getUnclippedBoundsInRoot().right <= 320.dp); capture("klein-dunkel-200-aktionen")
    }

    @Test fun aScanWithSeveralPagesIsOneDocument() {
        val at = java.time.LocalDateTime.of(2026, 3, 5, 14, 7)
        fun uri(name: String) = android.net.Uri.parse("content://scan/$name")
        val pages = listOf(uri("1"), uri("2"))
        assertEquals(listOf(uri("pdf") to "Scan vom 05.03.2026 14-07.pdf"), scannedFiles(uri("pdf"), pages, at))
        assertEquals(listOf("Scan vom 05.03.2026 14-07 Seite 1.jpg", "Scan vom 05.03.2026 14-07 Seite 2.jpg"), scannedFiles(null, pages, at).map { it.second })
        assertEquals(emptyList<Any>(), scannedFiles(null, emptyList(), at))
    }
}
