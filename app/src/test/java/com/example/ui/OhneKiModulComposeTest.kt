package com.example.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.MainActivity
import com.example.api.AiDisabledException
import com.example.data.Receipt
import com.example.app.gehirn.GehirnEintrag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Die App läuft ohne eingebautes KI-Modul: Kein KI-Eintrag bleibt stehen, das Gehirn arbeitet weiter. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class OhneKiModulComposeTest {
    @get:Rule(order = 0) val applicationIsolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val withoutAi = object : ExternalResource() {
        private val modul = KiAnschluss.modul
        override fun before() { KiAnschluss.modul = null }
        override fun after() { KiAnschluss.modul = modul }
    }
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }

    @Test fun settingsShowBrainButNoAi() {
        ui.onNodeWithTag("nav_item_more").performClick()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen"))
        ui.onNodeWithTag("more_item_App-Einstellungen").performClick()
        ui.onNodeWithTag("settings_row_ki").assertDoesNotExist()
        ui.onNodeWithTag("settings_row_gehirn").performClick(); ui.onNodeWithText("Im Gedächtnis suchen").assertIsDisplayed()
        back(); ui.onNodeWithTag("settings_overview").performScrollToNode(hasTestTag("settings_row_ROUTES"))
        ui.onNodeWithTag("settings_row_ROUTES").performClick(); ui.onNodeWithTag("edit_provider_key").assertIsDisplayed()
    }

    @Test fun receiptsAreSearchedWithoutAi() {
        ui.runOnIdle { vm.setScreen(AppScreen.RECEIPTS_LIST) }; ui.waitForIdle()
        ui.onNodeWithTag("search_field").assertIsDisplayed(); ui.onNodeWithTag("receipts_ai").assertDoesNotExist()
        ui.onNodeWithTag("ai_search_card").assertDoesNotExist()
    }

    @Test fun nothingIsSentAndTheBrainKeepsLearning() {
        val error = runCatching { runBlocking { KiAnschluss.lesen(ui.activity).readReceipt("Text", emptyList(), null) } }.exceptionOrNull()
        assertTrue(error is AiDisabledException)
        assertNull(runBlocking { KiAnschluss.auswerten(ui.activity).answerQuestion("Wie viel?", emptyList<Receipt>()) })
        ui.runOnIdle { vm.gehirnSpeichern(GehirnEintrag("Musterbau GmbH", "Erhaltungsaufwand", "Reparaturen", "", eigene = true), true) {} }
        ui.waitUntilAndroidState(5_000) { vm.learnedRules.value.any { it.aussteller == "Musterbau GmbH" && it.eigene } }
    }
}
