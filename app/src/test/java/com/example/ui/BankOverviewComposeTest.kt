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
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun toRow(id: String) = ui.onNodeWithTag("bank_transaction_list").performScrollToNode(hasTestTag("bank_row_$id"))
    private fun choose(tag: String, option: String) {
        ui.onNodeWithTag("bank_transaction_list").performScrollToNode(hasTestTag(tag))
        ui.onNodeWithTag(tag).performClick(); ui.onNode(hasText(option) and hasAnyAncestor(isPopup())).performScrollTo().performClick(); ui.waitForIdle()
    }

    /** Die Regeln stehen nur noch an einer Stelle: Mehr → KI & Regeln. */
    private fun openRules() {
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; waitFor("more_menu")
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_Gelernte Regeln"))
        ui.onNodeWithTag("more_item_Gelernte Regeln").performClick(); waitFor("bank_rule_r1")
    }

    @Test fun sortingTurnsTheListAroundAndSurvivesRotation() {
        seed(); ui.onNodeWithText("Werkzeuge").assertDoesNotExist()
        ui.onNodeWithTag("bank_summary").assertTextEquals("6 Umsätze · Eingänge ${NumberFormatter.format(500.0)} · Ausgänge ${NumberFormatter.format(-909.3)}")
        ui.onNodeWithText("November 2026").assertExists()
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
        choose("bank_filter", "Teilweise (1)")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("bank_row_t6").fetchSemanticsNodes().isEmpty() }
        waitFor("bank_row_t4"); ui.onNodeWithTag("bank_filter").assertTextContains("Teilweise (1)")
        ui.activityRule.scenario.recreate(); waitFor("bank_row_t4")
        ui.onNodeWithTag("bank_filter").assertTextContains("Teilweise (1)")
        choose("bank_account", "Privat • ${maskedIban("")}"); waitFor("bank_no_hit")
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
        ui.onNodeWithTag("bank_transaction_list").performScrollToNode(hasTestTag("bank_selection")); capture("handy-auswahl")
        ui.onNodeWithText("2 ausgewählt").assertExists(); ui.onNodeWithText("Erledigt").performScrollTo().performClick()
        ui.onNodeWithText("Massenänderung prüfen").assertIsDisplayed()
        assertTrue(runBlocking { db.bankDao().getAllTransactions() }.none { it.reviewState == BankReviewState.DONE })
        ui.onNode(hasText("Ändern") or hasText("Nur unbelegte ändern")).performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.count { it.reviewState == BankReviewState.DONE } == 2 }
        assertEquals(setOf("t1", "t2"), vm.bankTransactions.value.filter { it.reviewState == BankReviewState.DONE }.map { it.transactionId }.toSet())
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
        back(); waitFor("more_menu")
        assertEquals("Regeln ändern keine Buchung", payments.toSet(), runBlocking { db.bankDao().getAllTransactions() }.toSet())
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsControlsNextToTheList() {
        seed(); capture("tablet-liste")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("bank_transaction_list").left >= bounds("bank_controls").right)
        openRules(); capture("tablet-regel")
        assertTrue(bounds("bank_rule_new").left >= bounds("bank_rule_r1").right)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed()
        val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { BankScreen(model) }
        } } }
        waitFor("bank_transaction_list"); capture("klein-dunkel-200")
        ui.waitUntilAndroidState(15_000) { runCatching { toRow("t4") }.isSuccess }; capture("klein-dunkel-200-liste")
        assertTrue(ui.onNodeWithTag("bank_row_t4").getUnclippedBoundsInRoot().right <= 320.dp)
    }
}
