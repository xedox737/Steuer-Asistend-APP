package com.example.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.MainActivity
import com.example.data.PersistentPreferenceInventory
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Die App ohne den Baustein „Assistent“: nichts bleibt übrig, nichts geht verloren. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class OhneAssistentComposeTest {
    @get:Rule(order = 0) val without = object : ExternalResource() {
        private val before = AssistentAnschluss.modul
        override fun before() { AssistentAnschluss.modul = null }
        override fun after() { AssistentAnschluss.modul = before }
    }
    @get:Rule(order = 1) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 2) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 3) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private fun shown(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { shown(tag) }; ui.waitForIdle() }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(600); ui.waitForIdle(); captureScreenRoboImage("build/reports/assistant/$name.png") }

    @Test fun buttonSwitchAndLogDisappear() {
        assertNull(vm.assistentSitzung); ui.waitForIdle(); assertFalse(shown("assistant_button")); capture("ohne-start")
        ui.runOnIdle { vm.openSettingsPage("overview") }; waitFor("settings_overview"); capture("ohne-einstellungen"); assertFalse(shown("display_assistant"))
        ui.runOnIdle { vm.openSettingsPage("ki") }; waitFor("settings_ki"); assertFalse(shown("settings_row_protocol")); assertFalse(shown("settings_row_autonomy")); ui.onAllNodesWithText("Assistent", substring = true).assertCountEquals(0); capture("ohne-ki")
    }

    @Test fun storedLogStaysInTheBackupAndIsResetWithTheReceipts() {
        val prefs = PersistentPreferenceInventory.open(ui.activity, "ki_learned_rules_prefs"); prefs.edit().putString("protokoll_x", "{}").commit()
        val payload = JSONObject().also { PersistentPreferenceInventory.writePayload(ui.activity, it) }; PersistentPreferenceInventory.validatePayload(payload)
        assertTrue(payload.getJSONObject("learnedRulePrefs").has("protokoll_x"))
        ui.runOnIdle { vm.resetLocalReceiptData() }; ui.waitUntilAndroidState(15_000) { !prefs.contains("protokoll_x") }
    }
}
