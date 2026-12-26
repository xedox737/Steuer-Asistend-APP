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

/** „Dokumentenakte“ und „Dokumentdetail“ in der echten App. */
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

    @Test fun propertyFilterOnlyChangesTheView() {
        seed(); capture("handy-liste")
        listOf("vertrag", "rechnung", "fremd").forEach(::shown)
        ui.onNodeWithTag("documents_list").performScrollToNode(hasTestTag("document_property_filter"))
        ui.onNodeWithTag("document_property_filter").performClick(); ui.waitForIdle(); capture("handy-objektwahl")
        ui.onNode(hasText("Haus A") and hasAnyAncestor(hasTestTag("document_property_filter_choices"))).performClick(); ui.waitForIdle()
        shown("vertrag"); shown("rechnung"); hidden("fremd")
        assertEquals("haus-b", vm.propertyMetadata.value?.propertyId)
        assertEquals(3, vm.managedDocuments.value.size)
        ui.onNodeWithTag("documents_list").performScrollToNode(hasTestTag("document_filter_Rechnungen"))
        ui.onNodeWithTag("document_filter_Rechnungen").performClick(); ui.waitForIdle()
        shown("rechnung"); hidden("vertrag")
    }

    @Test fun detailSurvivesRotationAndBackReturnsToTheFilteredList() {
        seed()
        ui.onNodeWithTag("documents_list").performScrollToNode(hasTestTag("document_filter_Rechnungen"))
        ui.onNodeWithTag("document_filter_Rechnungen").performClick(); ui.waitForIdle()
        shown("rechnung"); ui.onNodeWithTag("document_card_rechnung").performClick(); waitFor("document_detail"); capture("handy-detail")
        ui.onNodeWithTag("document_info").performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithText("Handwerkerrechnung.pdf").performScrollTo().assertIsDisplayed(); capture("handy-detail-info")
        ui.activityRule.scenario.recreate(); waitFor("document_detail")
        ui.onNodeWithText("Handwerkerrechnung.pdf").assertExists()
        back(); waitFor("documents_list"); shown("rechnung"); hidden("vertrag")
        assertEquals(AppScreen.DOCUMENTS, vm.currentScreen.value)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(); capture("tablet-liste")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("document_card_vertrag").left >= bounds("document_search_query").right)
        ui.onNodeWithTag("document_card_vertrag").performClick(); waitFor("document_detail"); capture("tablet-detail")
        assertTrue(bounds("document_open").left >= bounds("document_preview").right)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed(); val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { DocumentManagementScreen(model) }
        } } }
        waitFor("documents_list"); capture("klein-dunkel-200-liste")
        shown("rechnung"); assertTrue(ui.onNodeWithTag("document_card_rechnung").getUnclippedBoundsInRoot().right <= 320.dp)
        ui.onNodeWithTag("document_card_rechnung").performClick(); waitFor("document_detail")
        assertTrue(ui.onNodeWithTag("document_open").performScrollTo().getUnclippedBoundsInRoot().right <= 320.dp); capture("klein-dunkel-200-detail")
    }
}
