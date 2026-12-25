package com.example.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.*
import com.example.ui.theme.DarkColorScheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** „Gelerntes KI-Wissen“ als Seite sowie Kopf und Navigation im dunklen Modus. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class LearnedKnowledgeComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun learn(vararg vendors: String) {
        vendors.forEach { vendor ->
            val before = vm.learnedRules.value.size
            ui.runOnIdle { vm.learnVendorRule(vendor, "Reparaturkosten", "Material", "4830") }
            ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.size == before + 1 }
        }
    }
    private fun openPage() {
        ui.onNodeWithTag("nav_item_more").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_Gelernte Regeln"))
        ui.onNodeWithTag("more_item_Gelernte Regeln").performClick(); waitFor("bank_rules")
        ui.onNodeWithText("Gelerntes KI-Wissen").performScrollTo().performClick(); waitFor("learned_knowledge")
    }
    private fun capture(name: String): String {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        val path = "build/reports/learned-knowledge/$name.png"
        onView(isRoot()).captureRoboImage(path); return path
    }

    @Test fun deletingAsksFirstAndBackReturnsToTheRules() {
        learn("Bauhaus", "Stadtwerke"); openPage(); capture("handy")
        ui.onNodeWithTag("learned_clear").performScrollTo().performClick()
        ui.onNodeWithText("Alle Regeln löschen?").assertExists()
        ui.onNodeWithText("Abbrechen").performClick(); ui.waitForIdle()
        assertEquals(2, vm.learnedRules.value.size)

        ui.onNodeWithContentDescription("Regel für Bauhaus löschen").performScrollTo().performClick()
        // Die Rückfrage übersteht das Drehen und löscht erst nach der Bestätigung.
        ui.activityRule.scenario.recreate(); waitFor("learned_delete_confirm")
        ui.onNodeWithText("Die Zuordnung für „Bauhaus“ wird gelöscht. Gespeicherte Belege bleiben unverändert.").assertExists()
        assertEquals(2, vm.learnedRules.value.size)
        ui.onNodeWithTag("learned_delete_confirm").performClick()
        ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.map { it.aussteller } == listOf("Stadtwerke") }

        ui.onNodeWithTag("learned_clear").performScrollTo().performClick()
        ui.onNodeWithTag("learned_delete_confirm").performClick()
        ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.isEmpty() }
        ui.waitForIdle(); ui.onNodeWithText("Noch keine Händler gelernt").assertExists()
        ui.onNodeWithTag("learned_clear").assertDoesNotExist()

        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; waitFor("bank_rules")
        ui.onNodeWithTag("learned_knowledge").assertDoesNotExist()
    }

    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun addingNeedsAVendorName() {
        openPage(); ui.onNodeWithTag("learned_add").performScrollTo().performClick()
        // Erst die feste Fenstergröße, dann warten: Sonst wächst der Dialoginhalt unter Robolectric endlos.
        ui.mainClock.advanceTimeByFrame()
        ui.runOnUiThread { ShadowDialog.getLatestDialog().window!!.setLayout(700, 1500) }; ui.waitForIdle()
        ui.onNodeWithTag("learned_save").assertIsNotEnabled()
        ui.onNodeWithTag("learned_vendor").performTextReplacement("Baumarkt Test"); ui.waitForIdle()
        ui.onNodeWithTag("learned_save").assertIsEnabled().performClick()
        ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.map { it.aussteller } == listOf("Baumarkt Test") }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        learn("Bauhaus", "Stadtwerke"); openPage(); capture("tablet")
        assertTrue(ui.onNodeWithTag("learned_add").getUnclippedBoundsInRoot().left >= ui.onNodeWithTag("learned_rules").getUnclippedBoundsInRoot().right)
    }

    private fun assertDark(path: String, vararg tags: String) {
        val bitmap = android.graphics.BitmapFactory.decodeFile(path)
        tags.forEach { tag ->
            val box = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            // Ecke knapp innerhalb der Leiste, dort liegt kein Eintrag.
            assertEquals(tag, DarkColorScheme.surface.toArgb(), bitmap.getPixel(box.left.toInt() + 4, box.bottom.toInt() - 4))
        }
        assertEquals("Kopfbereich", DarkColorScheme.background.toArgb(), bitmap.getPixel(bitmap.width - 6, 6))
        bitmap.recycle()
    }

    @Test @Config(qualifiers = "+night") fun darkModeAppliesToHeaderAndBottomBar() {
        learn("Bauhaus"); assertDark(capture("dunkel-start"), "bottom_navigation")
        listOf(AppScreen.BANK, AppScreen.DOCUMENTS, AppScreen.LOGBOOK, AppScreen.RENT_OVERVIEW, AppScreen.TAX_CALCULATOR, AppScreen.DATEV_EXPORT, AppScreen.ADD_RECEIPT).forEach { screen ->
            ui.runOnIdle { vm.setScreen(screen) }; ui.waitForIdle()
            assertDark(capture("dunkel-${screen.name.lowercase()}"), "bottom_navigation")
        }
        openPage(); assertDark(capture("dunkel-wissen"), "bottom_navigation")
        val receipts = AppDatabase.getDatabase(ui.activity.application as android.app.Application, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)).receiptDao()
        kotlinx.coroutines.runBlocking { receipts.insertReceipt(Receipt(id = 5, aussteller = "Baumarkt", datum = "2026-05-02", uhrzeit = "", bruttobetrag = 12.5,
            hauptkategorie = "Reparatur", unterkategorie = "Material", kontoNr = "4830", beschreibung = "Schrauben", internalId = "dunkel-5")) }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.any { it.id == 5 } }
        ui.runOnIdle { vm.openReceiptDetail(5) }; ui.waitForIdle()
        assertDark(capture("dunkel-belegdetail"), "bottom_navigation")
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-night-160dpi") fun darkModeAppliesToTheRail() {
        assertDark(capture("dunkel-tablet"), "navigation_rail")
        assertTrue(ui.onNodeWithTag("navigation_rail").getUnclippedBoundsInRoot().left <= 1.dp)
    }
}
