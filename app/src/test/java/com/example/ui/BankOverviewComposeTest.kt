package com.example.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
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
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** „Bank & Kontoauszüge“ und „Gelernte Regeln“ in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class BankOverviewComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))

    private val payments = listOf(
        BankTransaction("t1", "k1", "2026-11-03", amount = 500.0, counterparty = "Mieter WE02", purpose = "Miete November"),
        BankTransaction("t2", "k1", "2026-11-04", amount = -245.0, counterparty = "Handwerker", purpose = "Instandhaltung", reconciliationStatus = BankReconciliationStatus.REVIEW),
        BankTransaction("t3", "k1", "2026-11-05", amount = -120.0, counterparty = "Versicherung", purpose = "Gebäudeversicherung", reconciliationStatus = BankReconciliationStatus.MATCHED),
        BankTransaction("t4", "k1", "2026-11-06", amount = -180.0, counterparty = "Baumarkt", purpose = "Material", reconciliationStatus = BankReconciliationStatus.PARTIAL),
        BankTransaction("t5", "k2", "2026-11-07", amount = -64.3, counterparty = "Supermarkt", purpose = "Einkauf", classification = BankTransactionClassification.PRIVATE_IGNORED),
        BankTransaction("t6", "k2", "2026-11-08", amount = -300.0, counterparty = "Übertrag Rücklage", purpose = "Eigene Konten", classification = BankTransactionClassification.TRANSFER)
    )
    private val rule = BankLearningRule("r1", "Mietzahlung Haus A", counterpartyPattern = "Mieter WE02", accountId = "k1", propertyId = "haus-a",
        receiptCategoryTarget = "Miete", evidenceCount = 3, confidence = 80)

    private fun seed() {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", wohneinheiten = "WE01"), emptyList()) }
        runBlocking {
            db.bankDao().upsertAccount(BankAccount("k1", "Vermietung", iban = "DE12345678901234567890"))
            db.bankDao().upsertAccount(BankAccount("k2", "Privat"))
            db.bankDao().insertTransactions(payments)
            db.bankLearningRuleDao().upsertRule(rule)
        }
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.size == 6 && vm.bankLearningRules.value.size == 1 && vm.properties.value.any { it.propertyId == "haus-a" } }
        ui.runOnIdle { vm.setScreen(AppScreen.BANK) }; waitFor("bank_row_t6")
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/bank/$name.png")
    }
    /** Das Menü klappt direkt unter seinem Feld auf und schiebt den Rest nach unten. */
    private fun assertMenuBelow(tag: String) {
        val gap = ui.onNodeWithTag("${tag}_choices").getUnclippedBoundsInRoot().top - ui.onNodeWithTag(tag).getUnclippedBoundsInRoot().bottom
        assertTrue("Abstand $gap", gap >= 0.dp && gap <= 12.dp)
    }
    private fun action(label: String) { ui.onNodeWithTag("bank_actions").performClick(); ui.onNodeWithText(label).performScrollTo().performClick(); ui.waitForIdle() }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun toRow(id: String) = ui.onNodeWithTag("bank_transaction_list").performScrollToNode(hasTestTag("bank_row_$id"))
    private fun choose(tag: String, option: String) {
        ui.onNodeWithTag("bank_transaction_list").performScrollToNode(hasTestTag(tag))
        ui.onNodeWithTag(tag).performClick(); waitFor("${tag}_choices")
        ui.onNode(hasText(option) and isSelectable() and hasAnyAncestor(hasTestTag("${tag}_choices"))).performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithTag("${tag}_choices").assertDoesNotExist()
    }

    /** Die Regeln stehen nur noch an einer Stelle: Mehr → Einstellungen → Gehirn. */
    private fun openRules() {
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; waitFor("more_menu")
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen"))
        ui.onNodeWithTag("more_item_App-Einstellungen").performClick(); waitFor("settings_overview")
        ui.onNodeWithTag("settings_row_gehirn").performScrollTo().performClick(); waitFor("gehirn_bank_rules")
        ui.onNodeWithTag("gehirn_bank_rules").performScrollTo().performClick(); waitFor("bank_rule_r1")
    }

    @Test fun sortingTurnsTheListAroundAndSurvivesRotation() {
        seed(); ui.onNodeWithText("Werkzeuge").assertDoesNotExist()
        ui.onNodeWithTag("bank_summary").assertTextEquals("6 Umsätze · +${NumberFormatter.format(500.0)} · ${NumberFormatter.format(-909.3)}")
            .assertContentDescriptionEquals("6 Umsätze, Eingänge ${NumberFormatter.format(500.0)}, Ausgänge ${NumberFormatter.format(-909.3)}")
        ui.onNodeWithText("Sonntag, 8. November 2026").assertExists()
        choose("bank_sort", "Älteste zuerst"); waitFor("bank_row_t1"); capture("handy-aelteste")
        fun top(id: String) = ui.onNodeWithTag("bank_row_$id").getUnclippedBoundsInRoot().top
        assertTrue(top("t1") < top("t2"))
        ui.activityRule.scenario.recreate(); waitFor("bank_row_t1")
        ui.onNodeWithTag("bank_sort").assertTextContains("Älteste zuerst"); assertTrue(top("t1") < top("t2"))
    }

    @Test fun filterSearchAndAccountNarrowTheListAndCanBeReset() {
        seed(); capture("handy-liste")
        toRow("t1"); capture("handy-liste-unten")
        ui.onNodeWithTag("bank_row_t1").assert(hasText("500,00 €", substring = true))
        // Die Liste nennt je Status die Anzahl und hakt die aktuelle Wahl ab.
        ui.onNodeWithTag("bank_filter").performClick(); waitFor("bank_filter_choices"); capture("handy-status")
        assertMenuBelow("bank_filter")
        ui.onNode(hasText("Teilweise") and isSelectable()).assertTextContains("1").assertIsNotSelected()
        ui.onNode(hasText("Alle") and isSelectable()).assertTextContains("6").assertIsSelected()
        ui.onNode(hasText("Alle") and isSelectable()).performClick(); ui.waitForIdle()
        choose("bank_filter", "Teilweise")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("bank_row_t6").fetchSemanticsNodes().isEmpty() }
        waitFor("bank_row_t4"); ui.onNodeWithTag("bank_filter").assertTextContains("Teilweise")
        ui.activityRule.scenario.recreate(); waitFor("bank_row_t4")
        ui.onNodeWithTag("bank_filter").assertTextContains("Teilweise")
        choose("bank_account", "Privat"); waitFor("bank_no_hit")
        ui.onNodeWithText("Filter zurücksetzen").performScrollTo().performClick(); waitFor("bank_row_t6")
        ui.onNodeWithTag("bank_search").performTextReplacement("Baumarkt")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("bank_row_t6").fetchSemanticsNodes().isEmpty() }
        toRow("t4"); ui.onNodeWithTag("bank_row_t4").performClick(); waitFor("bank_transaction_detail")
        back(); waitFor("bank_row_t4")
        assertEquals(payments.toSet(), runBlocking { db.bankDao().getAllTransactions() }.toSet())
        ui.onNodeWithTag("bank_transaction_list").performScrollToNode(hasTestTag("bank_back")); ui.onNodeWithTag("bank_back").performClick()
        ui.waitUntilAndroidState(15_000) { vm.currentScreen.value == AppScreen.DASHBOARD }
    }

    @Test fun longPressSelectsSeveralPaymentsForOneChange() {
        seed(); toRow("t1"); ui.onNodeWithTag("bank_row_t1").performTouchInput { longClick() }
        toRow("t2"); ui.onNodeWithTag("bank_row_t2").performClick()
        ui.onNodeWithText("2 ausgewählt").assertIsDisplayed(); capture("handy-auswahl")
        ui.onNodeWithTag("bank_actions").performClick(); capture("handy-auswahl-liste"); ui.onNodeWithTag("bank_actions").performClick()
        action("Als erledigt markieren")
        ui.onNodeWithText("Massenänderung prüfen").assertIsDisplayed()
        assertTrue(runBlocking { db.bankDao().getAllTransactions() }.none { it.reviewState == BankReviewState.DONE })
        ui.onNode(hasText("Ändern") or hasText("Nur unbelegte ändern")).performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.count { it.reviewState == BankReviewState.DONE } == 2 }
        assertEquals(setOf("t1", "t2"), vm.bankTransactions.value.filter { it.reviewState == BankReviewState.DONE }.map { it.transactionId }.toSet())
    }

    @Test fun selectAllTakesOnlyTheShownPayments() {
        seed()
        ui.onNodeWithTag("bank_account").performClick(); waitFor("bank_account_choices")
        ui.onNode(hasText("Vermietung") and isSelectable()).performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("bank_row_t6").fetchSemanticsNodes().isEmpty() }
        toRow("t1"); ui.onNodeWithTag("bank_row_t1").performTouchInput { longClick() }
        ui.onNodeWithTag("bank_select_all").assertTextContains("Alle 4").assertIsOff().performClick()
        ui.onNodeWithText("4 ausgewählt").assertExists(); capture("handy-alle-ausgewaehlt")
        ui.onNodeWithTag("bank_select_all").assertIsOn().performClick()
        ui.waitForIdle(); ui.onNodeWithTag("bank_selection").assertDoesNotExist()

        toRow("t1"); ui.onNodeWithTag("bank_row_t1").performTouchInput { longClick() }
        ui.onNodeWithTag("bank_select_all").performClick()
        action("Immobilie zuweisen"); ui.onNode(hasText("Haus A", substring = true) and hasClickAction()).performClick()
        ui.onNodeWithText("4 Bankbuchungen ausgewählt.").assertIsDisplayed()
        assertTrue("Erst nach der Prüfung wird gespeichert", runBlocking { db.bankDao().getAllTransactions() }.all { it.propertyId.isBlank() })
        ui.onNode(hasText("Ändern") or hasText("Nur unbelegte ändern")).performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.count { it.propertyId == "haus-a" } == 4 }
        assertEquals("Ausgeblendete Umsätze bleiben unberührt", setOf("t5", "t6"),
            vm.bankTransactions.value.filter { it.propertyId.isBlank() }.map { it.transactionId }.toSet())
    }

    @Test fun selectionBoxStaysWhileScrollingAndBackEndsOnlyTheSelection() {
        seed()
        runBlocking { db.bankDao().insertTransactions((10..60).map { BankTransaction("n$it", "k1", "2026-10-${10 + it % 10}", amount = -1.0 * it, counterparty = "Laden $it") }) }
        // Die Liste wird im Hintergrund berechnet; erst die Summenzeile zeigt, dass sie vollständig ist.
        ui.waitUntilAndroidState(15_000) { ui.onAllNodes(hasTestTag("bank_summary") and hasText("57 Umsätze", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        toRow("n30"); ui.onNodeWithTag("bank_row_n30").performTouchInput { longClick() }; ui.waitForIdle()
        ui.onNodeWithTag("bank_row_n30").assertIsDisplayed().assertIsSelected()
        val top = ui.onNodeWithTag("bank_selection").getUnclippedBoundsInRoot().top
        ui.onNodeWithTag("bank_filter").assertDoesNotExist()
        listOf("t6", "n10", "n59").forEach { id ->
            toRow(id); ui.onNodeWithTag("bank_row_$id").assertIsDisplayed()
            ui.onNodeWithTag("bank_selection").assertIsDisplayed(); assertEquals(top, ui.onNodeWithTag("bank_selection").getUnclippedBoundsInRoot().top)
            assertTrue(ui.onNodeWithTag("bank_transaction_list").getUnclippedBoundsInRoot().top >= ui.onNodeWithTag("bank_selection").getUnclippedBoundsInRoot().bottom)
        }
        ui.onNodeWithText("1 ausgewählt").assertIsDisplayed()
        back(); ui.onNodeWithTag("bank_selection").assertDoesNotExist(); assertEquals(AppScreen.BANK, vm.currentScreen.value)
        ui.onNodeWithTag("bank_row_n59").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w387dp-h844dp-port-320dpi") fun longNamesNeverMoveTheAmount() {
        seed()
        runBlocking { db.bankDao().insertTransactions(listOf(BankTransaction("lang", "k1", "2026-11-08", amount = 14097.4,
            counterparty = "Muster Abgaskomponenten und Metallverarbeitung GmbH & Co. KG", purpose = "Gehalt 10/26 mit sehr langem Verwendungszweck ohne Ende"))) }
        val model = vm
        var scale by mutableStateOf(1f)
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale)) { BankScreen(model) }
        } } }
        waitFor("bank_row_lang")
        for (value in listOf(1f, 1.15f, 1.3f)) {
            ui.runOnIdle { scale = value }; ui.waitForIdle(); toRow("lang")
            fun row(id: String) = ui.onNodeWithTag("bank_row_$id").getUnclippedBoundsInRoot()
            toRow("t6"); val normal = row("t6"); toRow("lang"); val long = row("lang")
            assertTrue("Schrift $value: gleich hoch, ${long.bottom - long.top}", abs((long.bottom - long.top).value - (normal.bottom - normal.top).value) <= 2f)
            val amount = ui.onNodeWithText("+${NumberFormatter.format(14097.4)}", useUnmergedTree = true)
            val bounds = amount.getUnclippedBoundsInRoot()
            assertTrue("Schrift $value: Betrag rechts", long.right - bounds.right <= 14.dp)
            val results = mutableListOf<TextLayoutResult>()
            amount.fetchSemanticsNode().let { node ->
                node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                assertTrue("Schrift $value: Betrag ganz lesbar", results.single().getLineRight(0) <= node.size.width + 1f)
            }
        }
        capture("handy-lang-130")
    }

    @Test fun categoryMenuOpensDirectlyBelowItsRow() {
        seed(); toRow("t1"); ui.onNodeWithTag("bank_row_t1").performClick(); waitFor("bank_transaction_detail")
        ui.onNodeWithTag("bank_detail_more").assertDoesNotExist()
        ui.onNodeWithTag("bank_detail_category").performScrollTo().performClick(); waitFor("bank_detail_more"); capture("handy-kategorie")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        val gap = bounds("bank_detail_more").top - bounds("bank_detail_category").bottom
        assertTrue("Direkt unter „Kategorie“, Abstand $gap", gap >= 0.dp && gap <= 16.dp)
        assertTrue(bounds("bank_detail_more").bottom <= bounds("bank_detail_pick_receipt").top)
        ui.onNodeWithTag("bank_detail_category").performClick(); ui.waitForIdle(); ui.onNodeWithTag("bank_detail_more").assertDoesNotExist()
    }

    /** Mit der Schriftvergrößerung des Geräts gerechnet, die kleine Schrift stärker vergrößert als große. */
    @Test @Config(qualifiers = "w387dp-h844dp-port-320dpi") fun titleStaysOnOneLineAtUsualFontSizes() {
        seed()
        val model = vm
        var density by mutableStateOf(Density(2f))
        var width by mutableStateOf(387.dp)
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme {
            CompositionLocalProvider(LocalDensity provides density) { Box(Modifier.width(width)) { BankScreen(model) } }
        } } }
        waitFor("bank_row_t6")
        for (scale in listOf(1f, 1.05f, 1.1f, 1.15f, 1.2f)) for (dp in 372..387 step 3) {
            val config = Configuration(ui.activity.resources.configuration).apply { fontScale = scale }
            ui.runOnIdle { density = Density(ui.activity.createConfigurationContext(config)); width = dp.dp }
            ui.waitForIdle()
            val title = ui.onNodeWithText("Bank & Kontoauszüge").fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            title.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
            assertEquals("Schrift $scale, Breite $dp", 1, results.single().lineCount)
            assertTrue("Schrift $scale, Breite $dp: abgeschnitten", results.single().getLineRight(0) <= title.size.width + 1f)
        }
    }

    @Test fun ruleIsCheckedBeforeItBecomesActive() {
        seed(); openRules(); capture("handy-regel")
        ui.onNodeWithText("Vermietung").assertExists(); ui.onNodeWithText("Haus A").assertExists(); ui.onNodeWithText("Alle Einheiten").assertExists()
        ui.onNodeWithText("Regel prüfen").performScrollTo().performClick(); ui.onNodeWithText("Regel übernehmen").assertIsDisplayed()
        assertEquals(BankRuleState.PROPOSED, vm.bankLearningRules.value.single().state)
        ui.onNodeWithText("Regel übernehmen").performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankLearningRules.value.single().let { it.state == BankRuleState.ACTIVE && it.enabled } }
        ui.onNodeWithTag("bank_rules_ACTIVE").performClick(); waitFor("bank_rule_r1")
        ui.onNodeWithText("Löschen").performScrollTo().performClick(); ui.onNodeWithText("Bankregel löschen?").assertIsDisplayed()
        ui.onNodeWithText("Abbrechen").performClick(); assertEquals(1, vm.bankLearningRules.value.size)
        ui.onNodeWithText("Deaktivieren").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { !vm.bankLearningRules.value.single().enabled }
        with(vm.bankLearningRules.value.single()) {
            assertEquals("Mieter WE02", counterpartyPattern); assertEquals("k1", accountId); assertEquals("haus-a", propertyId); assertEquals("Miete", receiptCategoryTarget)
        }
        back(); waitFor("gehirn"); back(); waitFor("settings_overview"); back(); waitFor("more_menu")
        assertEquals("Regeln ändern keine Buchung", payments.toSet(), runBlocking { db.bankDao().getAllTransactions() }.toSet())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun ruleScopeOpensBelowTheFieldAndResetsTheUnit() {
        seed()
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 72, propertyId = "haus-b", name = "Haus B"),
            listOf(WohneinheitStatus("WE07", "WE07", "Leer", "", 0.0, 40.0, "", "we-7"))) }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-b" } }
        openRules()
        ui.onNodeWithText("Bearbeiten").performScrollTo().performClick(); ui.mainClock.advanceTimeByFrame()
        // Der Dialog braucht unter Robolectric eine feste Fenstergröße, sonst wächst sein Inhalt endlos.
        ui.runOnUiThread { org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.setLayout(720, 1400) }
        waitFor("bank_rule_editor")
        fun pick(tag: String, option: String) {
            ui.onNodeWithTag(tag).performScrollTo().performClick(); waitFor("${tag}_choices"); assertMenuBelow(tag)
            ui.onNode(hasText(option) and hasAnyAncestor(hasTestTag("${tag}_choices"))).performScrollTo().performClick(); ui.waitForIdle()
            ui.onNodeWithTag(tag).assertTextContains(option)
        }
        ui.onNodeWithTag("bank_rule_property").performScrollTo().assertTextContains("Haus A")
        pick("bank_rule_property", "Haus B"); pick("bank_rule_unit", "WE07")
        pick("bank_rule_property", "Alle Immobilien"); ui.onNodeWithTag("bank_rule_unit").assertTextContains("Alle Einheiten")
        pick("bank_rule_account", "Alle Konten")
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsControlsNextToTheList() {
        seed(); capture("tablet-liste")
        ui.onNodeWithTag("bank_sort").performClick(); waitFor("bank_sort_choices"); capture("tablet-sortieren")
        ui.onNode(hasText("Neueste zuerst") and isSelectable()).performClick(); ui.waitForIdle()
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("bank_transaction_list").left >= bounds("bank_controls").right)
        openRules(); capture("tablet-regel")
        assertTrue(bounds("bank_rule_new").left >= bounds("bank_rule_r1").right)
    }

    /** Viele Geräte stehen ab Werk auf leicht vergrößerter Schrift; auch dann gilt die Anordnung der Vorlage. */
    @Test @Config(qualifiers = "w387dp-h844dp-port-320dpi") fun slightlyLargerFontKeepsTheTemplateLayout() {
        seed()
        runBlocking { db.bankDao().insertTransactions(listOf(BankTransaction("t7", "k1", "2026-11-09", amount = -8.4, purpose = "Abrechnung 30.10.2026"))) }
        val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.15f)) { BankScreen(model) }
        } } }
        waitFor("bank_row_t7"); capture("handy-115")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertEquals("Status und Sortierung stehen nebeneinander", bounds("bank_filter").top, bounds("bank_sort").top)
        val title = ui.onNodeWithText("Bank & Kontoauszüge").getUnclippedBoundsInRoot()
        assertTrue("Der Titel bleibt einzeilig: ${title.bottom - title.top}", title.bottom - title.top < 36.dp)
        ui.onNodeWithTag("bank_row_t7").assert(hasText("Abrechnung 30.10.2026") and hasText("Ohne Zahlungspartner"))
        ui.onNodeWithTag("bank_account").performClick(); waitFor("bank_account_choices"); capture("handy-115-konto")
        assertMenuBelow("bank_account")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed()
        val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { BankScreen(model) }
        } } }
        waitFor("bank_transaction_list"); capture("klein-dunkel-200")
        ui.onNodeWithTag("bank_transaction_list").performScrollToNode(hasTestTag("bank_filter"))
        ui.onNodeWithTag("bank_filter").performClick(); waitFor("bank_filter_choices"); capture("klein-dunkel-200-status")
        // Auch die letzte Möglichkeit ist bei großer Schrift erreichbar.
        ui.onNode(hasText("Erledigt") and isSelectable()).performScrollTo().assertIsDisplayed()
        ui.onNode(hasText("Alle") and isSelectable()).performScrollTo().performClick(); ui.waitForIdle()
        ui.waitUntilAndroidState(15_000) { runCatching { toRow("t4") }.isSuccess }; capture("klein-dunkel-200-liste")
        assertTrue(ui.onNodeWithTag("bank_row_t4").getUnclippedBoundsInRoot().right <= 320.dp)
    }
}
