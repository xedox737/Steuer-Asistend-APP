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

/** „Gehirn“ mit Gelerntem, Regeln und Vorwissen sowie Kopf und Navigation im dunklen Modus. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class GehirnComposeTest {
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
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen"))
        ui.onNodeWithTag("more_item_App-Einstellungen").performClick(); waitFor("settings_overview")
        ui.onNodeWithTag("settings_row_gehirn").performScrollTo().performClick(); waitFor("gehirn")
    }
    private fun capture(name: String): String {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        val path = "build/reports/gehirn/$name.png"
        onView(isRoot()).captureRoboImage(path); return path
    }

    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun entry(name: String) = vm.learnedRules.value.firstOrNull { it.aussteller == name }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }

    @Test fun singleObservationIsDecidedInTheList() {
        learn("Bauhaus", "Stadtwerke"); openPage(); capture("handy-gelernt"); ui.onNodeWithTag("gehirn_hint").assertExists()
        val first = listOf("Bauhaus", "Stadtwerke").first { name -> ui.onAllNodesWithText("$name = Material?").fetchSemanticsNodes().isNotEmpty() }
        tap("gehirn_yes"); ui.waitUntilAndroidState(15_000) { entry(first)!!.count == 2 }
        val second = if (first == "Bauhaus") "Stadtwerke" else "Bauhaus"
        ui.onNodeWithText("$second = Material?").assertExists()
        tap("gehirn_no"); ui.waitUntilAndroidState(15_000) { entry(second)!!.abgelehnt }
        ui.waitForIdle(); ui.onNodeWithTag("gehirn_check").assertDoesNotExist(); capture("handy-entschieden")
    }

    @Test fun entryBecomesARuleAndForgettingAsksFirst() {
        learn("Bauhaus", "Stadtwerke"); openPage(); tap("gehirn_entry_Bauhaus"); waitFor("gehirn_detail"); capture("handy-eintrag")
        tap("gehirn_category"); ui.onNode(hasText("Betriebs- / Nebenkosten") and isSelectable()).performScrollTo().performClick(); ui.waitForIdle()
        ui.onNode(hasText("Gartenpflege") and isSelectable()).performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithTag("gehirn_category").assertTextContains("Gartenpflege")
        // Ungespeicherte Änderungen überstehen das Drehen.
        ui.activityRule.scenario.recreate(); waitFor("gehirn_detail"); ui.onNodeWithTag("gehirn_category").assertTextContains("Gartenpflege")
        tap("gehirn_as_rule"); ui.waitUntilAndroidState(15_000) { entry("Bauhaus")!!.eigene }
        assertEquals("Gartenpflege" to "4970", entry("Bauhaus")!!.let { it.unterkategorie to it.kontoNr }); capture("handy-regel")

        tap("gehirn_forget"); ui.onNodeWithText("Abbrechen").performClick(); ui.waitForIdle(); assertEquals(2, vm.learnedRules.value.size)
        tap("gehirn_forget"); ui.activityRule.scenario.recreate(); waitFor("gehirn_forget_confirm"); assertEquals(2, vm.learnedRules.value.size)
        ui.onNodeWithTag("gehirn_forget_confirm").performClick()
        ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.map { it.aussteller } == listOf("Stadtwerke") }
        waitFor("gehirn"); ui.onNodeWithText("Noch keine feste Regel").assertExists()
        ui.onNodeWithText("Gelernt 1").performClick(); ui.waitForIdle(); tap("gehirn_clear"); ui.onNodeWithTag("gehirn_clear_confirm").performClick()
        ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.isEmpty() }
    }

    @Test fun newRuleNeedsVendorAndCategoryAndBackGoesStepByStep() {
        openPage(); ui.onNodeWithText("Regeln 0").performClick(); ui.waitForIdle(); tap("gehirn_add"); waitFor("gehirn_detail")
        ui.onNodeWithTag("gehirn_save").performScrollTo().assertIsNotEnabled()
        ui.onNodeWithTag("gehirn_vendor").performScrollTo().performTextReplacement("Baumarkt Test"); tap("gehirn_category")
        ui.onNode(hasText("Betriebs- / Nebenkosten") and isSelectable()).performScrollTo().performClick(); ui.waitForIdle()
        // Zurück schließt erst die Auswahl, dann den Eintrag, dann das Gehirn.
        back(); ui.onNodeWithTag("gehirn_category_choices").assertDoesNotExist(); waitFor("gehirn_detail")
        tap("gehirn_category"); ui.onNode(hasText("Betriebs- / Nebenkosten") and isSelectable()).performScrollTo().performClick(); ui.waitForIdle()
        ui.onNode(hasText("Grundsteuer") and isSelectable()).performScrollTo().performClick(); ui.waitForIdle()
        tap("gehirn_save"); ui.waitUntilAndroidState(15_000) { entry("Baumarkt Test")?.eigene == true }
        back(); waitFor("gehirn"); ui.onNodeWithText("Regeln 1").assertExists(); capture("handy-regeln")
        tap("gehirn_bank_rules"); waitFor("bank_rules"); back(); waitFor("gehirn"); back(); waitFor("settings_overview"); back(); waitFor("more_menu")
    }

    @Test fun deliveredKnowledgeIsSearchable() {
        openPage(); ui.onNodeWithText("Vorwissen ${com.example.app.gehirn.Vorwissen.belege.size}").performClick(); ui.waitForIdle(); capture("handy-vorwissen")
        ui.onNodeWithTag("gehirn_search").performScrollTo().performTextReplacement("Kehrarbeit"); ui.waitForIdle()
        ui.onNodeWithTag("gehirn_knowledge_grundsteuer").assertDoesNotExist(); tap("gehirn_knowledge_schornstein")
        ui.onNodeWithText("Kann auf Mieter umgelegt werden, wenn es im Mietvertrag vereinbart ist.").assertExists()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsTheEntryBesideTheList() {
        learn("Bauhaus", "Stadtwerke"); openPage(); ui.onNodeWithTag("gehirn_pick").assertExists()
        tap("gehirn_entry_Stadtwerke"); waitFor("gehirn_form"); capture("tablet")
        assertTrue(ui.onNodeWithTag("gehirn_form").getUnclippedBoundsInRoot().left >= ui.onNodeWithTag("gehirn_vendors").getUnclippedBoundsInRoot().right)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-night-320dpi", fontScale = 1.5f) fun smallDarkScreenWithLargeFont() {
        learn("Bauhaus"); openPage(); capture("klein-dunkel"); tap("gehirn_entry_Bauhaus"); waitFor("gehirn_detail"); capture("klein-dunkel-eintrag")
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
