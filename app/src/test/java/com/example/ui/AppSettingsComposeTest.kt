package com.example.ui

import android.content.Context
import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.api.ReceiptAnalysisProvider
import com.example.api.TestAndroidKeyStore
import com.example.api.AiProviderSettings
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class AppSettingsComposeTest {
    @get:Rule(order = 0) val applicationIsolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val keyContext get() = vm.getApplication<Application>()
    private val prefs get() = keyContext.getSharedPreferences("ai_provider_settings", Context.MODE_PRIVATE)
    @Before fun clear() { TestAndroidKeyStore.register(); prefs.edit().clear().commit(); refresh() }
    @After fun cleanup() { prefs.edit().clear().commit(); refresh(); TestAndroidKeyStore.remove() }
    private fun refresh() { ui.runOnIdle { runBlocking { vm.refreshPreferencesAfterRestore() } }; ui.mainClock.advanceTimeByFrame(); ui.waitForIdle() }
    // Synthetic, valid-format test keys stored through the unchanged production encryption path.
    private fun configured() {
        ui.runOnIdle {
            AiProviderSettings.storeOpenAiKey(keyContext, ("sk-" + "x".repeat(30)).toCharArray())
            AiProviderSettings.storeGeminiKey(keyContext, ("test-only-" + "z".repeat(30)).toCharArray())
            AiProviderSettings.storeGoogleRoutesKey(keyContext, ("test-routes-" + "y".repeat(30)).toCharArray())
            AiProviderSettings.storeClaudeKey(keyContext, ("test-claude-" + "c".repeat(30)).toCharArray()); AiProviderSettings.storeGrokKey(keyContext, ("test-grok-" + "g".repeat(30)).toCharArray())
            AiProviderSettings.saveSelection(keyContext, ReceiptAnalysisProvider.OPENAI, "gpt-5.6")
        }
        refresh()
    }
    private fun open() {
        ui.onNodeWithTag("nav_item_more").performClick()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen"))
        ui.onNodeWithTag("more_item_App-Einstellungen").performClick()
        ui.onNodeWithTag("settings_overview").assertIsDisplayed()
    }
    private fun row(tag: String, page: String = "overview") {
        ui.onNodeWithTag("settings_$page").performScrollToNode(hasTestTag("settings_row_$tag"))
        ui.onNodeWithTag("settings_row_$tag").performClick(); ui.waitForIdle()
    }
    /** KI-Dienste stehen unter KI-Einstellungen → API-Schlüssel, Google Routes direkt in den Einstellungen. */
    private fun provider(provider: SettingsProvider) {
        if (provider == SettingsProvider.ROUTES) return row("ROUTES")
        row("ki"); row("keys", "ki"); row(provider.name, "keys")
    }
    /** Von der Seite eines Dienstes zurück zur Übersicht. */
    private fun backFrom(provider: SettingsProvider) { repeat(if (provider == SettingsProvider.ROUTES) 1 else 3) { back() }; ui.onNodeWithTag("settings_overview").assertIsDisplayed() }
    private fun shell() {
        ui.onNode(hasText("ImmoPilot") and !hasAnyAncestor(hasTestTag("settings_info"))).assertIsDisplayed()
        ui.onNodeWithText("Immobilien. Finanzen. Steuern.").assertIsDisplayed()
        ui.onNodeWithTag("bottom_navigation").assertIsDisplayed()
        ui.onNodeWithTag("nav_item_more").assertIsSelected()
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun capture(name: String) {
        ui.runOnIdle {
            fun redraw(view: android.view.View) {
                if (view.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView") view.javaClass.getMethod("invalidateDescendants").invoke(view)
                view.requestLayout(); view.invalidate()
                if (view is android.view.ViewGroup) for (i in 0 until view.childCount) redraw(view.getChildAt(i))
            }
            redraw(ui.activity.window.decorView)
        }
        ui.mainClock.advanceTimeBy(300); ui.waitForIdle()
        val path = "build/reports/app-settings/$name.png"
        onView(isRoot()).captureRoboImage(path)
        val bitmap = android.graphics.BitmapFactory.decodeFile(path)
        val density = ui.activity.resources.displayMetrics.density
        fun bluePixels(top: Int, bottom: Int): Int {
            var count = 0
            for (y in top.coerceAtLeast(0) until bottom.coerceAtMost(bitmap.height)) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (android.graphics.Color.blue(pixel) > 150 && android.graphics.Color.red(pixel) < 100 && android.graphics.Color.green(pixel) < 160) count++
            }
            return count
        }
        assertTrue("Recorded screenshot must include the ImmoPilot header", bluePixels(0, (56 * density).toInt()) > 100)
        assertTrue("Recorded screenshot must include bottom navigation", bluePixels(bitmap.height - (88 * density).toInt(), bitmap.height) > 100)
        bitmap.recycle()
    }
    @Test fun overviewUsesRealStatusesAndHasNoInventedSettingsOrDuplicateEntries() {
        open(); shell()
        fun status(tag: String, text: String) = ui.onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag("settings_row_$tag")), useUnmergedTree = true).assertExists()
        status("ROUTES", "Nicht eingerichtet"); status("ki", "Noch keine KI eingerichtet"); status("gehirn", "Gelerntes, eigene Regeln")
        listOf("Backup & Cloud", "Gelernte Regeln", "Benachrichtigungen", "Standard-Objekt", "Sprache").forEach { ui.onNodeWithText(it).assertDoesNotExist() }
        listOf("OPENAI", "GEMINI", "keys", "selection").forEach { ui.onNodeWithTag("settings_row_$it").assertDoesNotExist() }
        configured()
        status("ROUTES", "Eingerichtet"); status("ki", "Aktiv: OpenAI · gpt-5.6")
        row("ki"); row("keys", "ki"); status("OPENAI", "Eingerichtet"); status("GEMINI", "Eingerichtet"); back()
        ui.onNodeWithTag("settings_row_keys").assertTextContains("OpenAI, Gemini, Claude, Grok hinterlegt"); shell(); capture("393-ki"); back()
        // Capture a fresh root after also asserting live status updates above.
        open(); shell()
        capture("393-overview")
        ui.onNodeWithTag("settings_overview").performScrollToNode(hasText("Allgemein")); shell()
        ui.onNodeWithText("Sicherheit").assertExists(); ui.onNodeWithText("Allgemein").assertExists()
        capture("393-overview-end")
    }
    @Test fun providerPagesShowMaskModelAndRealEmptyStateAndReturnByBothBackActions() {
        configured(); open()
        SettingsProvider.entries.forEach { provider ->
            provider(provider); shell()
            ui.onNodeWithTag("provider_key_mask").assertTextEquals("••••••••••••••••")
            ui.onNodeWithText("sk-" + "x".repeat(30)).assertDoesNotExist()
            if (provider == SettingsProvider.OPENAI) {
                ui.onNodeWithText("gpt-5.6").assertExists()
                capture("393-openai")
                ui.onNodeWithTag("settings_provider").performScrollToNode(hasText("Verwendung")); shell(); capture("393-openai-end")
            }
            val previous = if (provider == SettingsProvider.ROUTES) "overview" else "keys"
            back(); ui.onNodeWithTag("settings_$previous").assertIsDisplayed()
            row(provider.name, previous); ui.onNodeWithContentDescription("Zurück").performClick()
            ui.onNodeWithTag("settings_$previous").assertIsDisplayed()
            if (previous == "keys") { back(); back() }; ui.onNodeWithTag("settings_overview").assertIsDisplayed()
        }
        ui.runOnIdle { vm.deleteOpenAiKey() }
        provider(SettingsProvider.OPENAI); ui.onNodeWithTag("provider_key_mask").assertTextEquals("Nicht eingerichtet")
        ui.onNodeWithText("Jetzt einrichten").assertIsDisplayed()
        assertEquals("gpt-5.6", vm.aiProviderState.value.openAiModel)
    }
    @Test fun keyOverviewReturnsToOriginAndKeepsProviderSelectionAndModel() {
        configured(); open(); row("ki"); row("keys", "ki")
        row("GEMINI", "keys"); back(); ui.onNodeWithTag("settings_keys").assertIsDisplayed(); back()
        row("selection", "ki"); ui.onNodeWithTag("select_GEMINI").performClick()
        assertEquals(ReceiptAnalysisProvider.GEMINI, vm.aiProviderState.value.provider)
        assertEquals("gpt-5.6", vm.aiProviderState.value.openAiModel)
        back(); row("keys", "ki"); row("OPENAI", "keys"); row("model", "provider")
        ui.onNodeWithTag("openai_model_input").performTextReplacement("custom-model")
        ui.onNodeWithTag("save_openai_model").performClick()
        assertEquals("custom-model", vm.aiProviderState.value.openAiModel)
        assertTrue(vm.aiProviderState.value.hasOpenAiKey); assertTrue(vm.aiProviderState.value.hasGeminiKey)
    }
    @Test fun invalidKeysAreRejectedWithoutReplacingStoredKeysAndFormIsDisposed() {
        configured(); open()
        SettingsProvider.entries.forEach { provider ->
            provider(provider); ui.onNodeWithTag("edit_provider_key").performClick()
            ui.onNodeWithTag("provider_api_key_input").performTextInput("invalid")
            ui.onNodeWithTag("save_provider_key").assertIsNotEnabled()
            ui.onNodeWithTag("private_device_confirmation").performClick()
            ui.onNodeWithTag("save_provider_key").performClick()
            ui.onNodeWithTag("settings_save_error").assertExists()
            assertTrue(vm.aiProviderState.value.hasOpenAiKey); assertTrue(vm.aiProviderState.value.hasGeminiKey); assertTrue(vm.aiProviderState.value.hasGoogleRoutesKey)
            back(); ui.onNodeWithTag("edit_provider_key").performClick()
            assertEquals("", ui.onNodeWithTag("provider_api_key_input").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            back(); backFrom(provider)
        }
    }
    @Test fun removalRequiresConfirmationAndRemovesOnlyCorrespondingSecret() {
        configured(); open()
        SettingsProvider.entries.forEach { provider ->
            provider(provider)
            ui.onNodeWithTag("remove_provider_key").performClick()
            ui.onNodeWithText("${provider.title}-Schlüssel entfernen?").assertIsDisplayed()
            ui.onNodeWithText("Abbrechen").performClick()
            assertTrue(provider.configured(vm.aiProviderState.value))
            val before = prefs.all.toMap()
            ui.onNodeWithTag("remove_provider_key").performClick()
            ui.onNodeWithTag("confirm_remove_key").performClick()
            assertFalse(provider.configured(vm.aiProviderState.value))
            val prefix = when (provider) { SettingsProvider.OPENAI -> "openai_key"; SettingsProvider.GEMINI -> "gemini_key"; SettingsProvider.CLAUDE -> "claude_key"; SettingsProvider.GROK -> "grok_key"; SettingsProvider.ROUTES -> "google_routes_key" }
            before.filterKeys { !it.startsWith(prefix) && it != "receipt_analysis_provider" }.forEach { (name, value) -> assertEquals(name, value, prefs.all[name]) }
            assertEquals("gpt-5.6", vm.aiProviderState.value.openAiModel)
            backFrom(provider)
        }
    }
    @Test fun keyChangesUseExistingEncryptedStorageAndPreserveOpenAiModel() {
        open()
        SettingsProvider.entries.forEach { provider ->
            provider(provider); ui.onNodeWithTag("edit_provider_key").performClick()
            val synthetic = if (provider == SettingsProvider.OPENAI) "sk-" + "x".repeat(30) else "test-only-" + "z".repeat(30)
            ui.onNodeWithTag("provider_api_key_input").performTextInput(synthetic)
            ui.onNodeWithTag("private_device_confirmation").performClick()
            ui.onNodeWithTag("save_provider_key").performClick()
            ui.onNodeWithTag("settings_provider").assertIsDisplayed()
            ui.onNodeWithTag("provider_key_mask").assertTextEquals("••••••••••••••••")
            assertTrue(provider.configured(vm.aiProviderState.value))
            assertEquals(ReceiptAnalysisProvider.OPENAI, vm.aiProviderState.value.provider)
            assertFalse(prefs.all.values.any { it.toString().contains(synthetic) })
            assertFalse(org.robolectric.shadows.ShadowLog.getLogs().any { it.msg.contains(synthetic) })
            val recovered = when (provider) {
                SettingsProvider.OPENAI -> AiProviderSettings.getOpenAiKey(keyContext)
                SettingsProvider.GEMINI -> AiProviderSettings.getGeminiKey(keyContext)
                SettingsProvider.CLAUDE -> AiProviderSettings.getClaudeKey(keyContext)
                SettingsProvider.GROK -> AiProviderSettings.getGrokKey(keyContext)
                SettingsProvider.ROUTES -> AiProviderSettings.getGoogleRoutesKey(keyContext)
            }
            assertEquals(synthetic, recovered!!.concatToString()); recovered.fill('\u0000')
            assertEquals("gpt-5.6", vm.aiProviderState.value.openAiModel)
            backFrom(provider)
        }
    }
    @Test fun storageFailureIsShownWithoutLosingExistingConfiguration() {
        configured(); open(); provider(SettingsProvider.OPENAI); ui.onNodeWithTag("edit_provider_key").performClick()
        ui.onNodeWithTag("provider_api_key_input").performTextInput("sk-" + "x".repeat(30))
        ui.onNodeWithTag("private_device_confirmation").performClick()
        val originalCiphertext = prefs.getString("openai_key_ciphertext", null)
        TestAndroidKeyStore.remove()
        ui.onNodeWithTag("save_provider_key").performClick()
        ui.onNodeWithTag("settings_save_error").assertTextEquals("Der API-Schlüssel konnte auf diesem Gerät nicht sicher gespeichert werden.")
        assertEquals(originalCiphertext, prefs.getString("openai_key_ciphertext", null))
        assertTrue(vm.aiProviderState.value.hasOpenAiKey)
        TestAndroidKeyStore.register()
    }
    @Test fun generalInformationAndSecurityPagesReturnToSettingsByBothBackActions() {
        open()
        listOf("gehirn", "ki", "ROUTES", "privacy", "addresses", "management", "display", "app_reset").forEach { destination ->
            row(destination); back(); ui.onNodeWithTag("settings_overview").assertIsDisplayed()
            row(destination); ui.onNodeWithContentDescription("Zurück").performClick()
            ui.onNodeWithTag("settings_overview").assertIsDisplayed()
        }
        row("ki")
        listOf("keys", "selection").forEach { destination ->
            row(destination, "ki"); back(); ui.onNodeWithTag("settings_ki").assertIsDisplayed()
            row(destination, "ki"); ui.onNodeWithContentDescription("Zurück").performClick(); ui.onNodeWithTag("settings_ki").assertIsDisplayed()
        }
        back(); back(); ui.onNodeWithTag("more_menu").assertIsDisplayed()
    }
    @Test fun onlySetUpProvidersCanBeChosenAndOthersUnfoldBelow() {
        open(); row("ki"); row("selection", "ki")
        ui.onNodeWithText("Noch keine KI eingerichtet.").assertIsDisplayed()
        ui.onNodeWithTag("select_GEMINI").assertDoesNotExist(); ui.onNodeWithTag("settings_row_add_GEMINI").assertDoesNotExist()
        ui.onNodeWithTag("add_ki").performClick(); capture("393-ki-hinzufuegen")
        listOf("OPENAI", "CLAUDE", "GROK").forEach { ui.onNodeWithTag("settings_row_add_$it").assertExists() }
        ui.onNodeWithTag("settings_row_add_GEMINI").performClick(); ui.onNodeWithTag("settings_provider").assertIsDisplayed()
        ui.onNodeWithTag("edit_provider_key").performClick()
        ui.onNodeWithTag("provider_api_key_input").performTextInput("test-only-" + "z".repeat(30))
        ui.onNodeWithTag("private_device_confirmation").performClick(); ui.onNodeWithTag("save_provider_key").performClick()
        back(); ui.onNodeWithTag("settings_selection").assertIsDisplayed()
        ui.onNodeWithTag("select_GEMINI").assertIsSelected(); ui.onNodeWithTag("select_OPENAI").assertDoesNotExist()
        back(); ui.onNodeWithTag("settings_row_selection").assertTextContains("Aktiv: Gemini"); back()
        ui.onNodeWithTag("settings_row_ki").assertTextContains("Aktiv: Gemini")
    }
    @Test fun switchingAiOffShowsInOverviewAndKeepsKeys() {
        configured(); open(); row("ki"); ui.onNodeWithTag("ai_enabled").performClick()
        assertFalse(vm.aiProviderState.value.aiEnabled); assertTrue(vm.aiProviderState.value.hasGeminiKey); back()
        ui.onNodeWithTag("settings_row_ki").assertTextContains("Ausgeschaltet")
    }
    @Test fun everySettingsPageAllowsAllFiveRealBottomNavigationClicksWithoutReturningToOldPage() {
        val sources = listOf("overview", "gehirn", "ki", "OPENAI", "GEMINI", "ROUTES", "keys", "privacy", "addresses", "management", "selection", "display", "key", "model")
        val targets = listOf(AppScreen.DASHBOARD, AppScreen.RECEIPTS_LIST, AppScreen.ADD_RECEIPT, AppScreen.PROPERTIES, AppScreen.MORE)
        configured()
        sources.forEach { source -> targets.forEach { target ->
            open()
            when (source) {
                "overview" -> Unit
                "OPENAI", "GEMINI" -> provider(SettingsProvider.valueOf(source))
                "keys", "selection" -> { row("ki"); row(source, "ki") }
                "key", "model" -> { provider(SettingsProvider.OPENAI); if (source == "key") ui.onNodeWithTag("edit_provider_key").performClick() else row("model", "provider") }
                else -> row(source)
            }
            shell()
            ui.onNodeWithTag("nav_item_${target.name.lowercase()}").performClick(); ui.waitForIdle()
            assertEquals("$source → $target", target, vm.currentScreen.value)
            ui.onNodeWithTag("settings_overview").assertDoesNotExist(); ui.onNodeWithTag("settings_provider").assertDoesNotExist()
            if (target == AppScreen.MORE) ui.onNodeWithTag("more_menu").assertIsDisplayed()
            if (target != AppScreen.DASHBOARD) { back(); assertEquals(AppScreen.DASHBOARD, vm.currentScreen.value) }
        } }
    }

    @Test fun claudeCanBeChosenAndIsShownEverywhere() {
        configured(); open(); row("ki"); row("selection", "ki")
        ui.onNodeWithTag("select_CLAUDE").performScrollTo().performClick(); ui.onNodeWithTag("select_CLAUDE").assertIsSelected(); capture("393-ki-auswaehlen-alle")
        assertEquals(ReceiptAnalysisProvider.CLAUDE, vm.aiProviderState.value.provider); assertTrue(vm.aiProviderState.value.ready)
        // Fragen stellt nur der Assistent; ohne ihn darf keine KI welche bekommen.
        assertEquals(if (AssistentAnschluss.vorhanden) ReceiptAnalysisProvider.CLAUDE else null, KiAnschluss.cloudFuerFragen(vm.aiProviderState.value))
        back(); ui.onNodeWithTag("settings_row_selection").assertTextContains("Aktiv: Claude"); back(); ui.onNodeWithTag("settings_row_ki").assertTextContains("Aktiv: Claude")
        provider(SettingsProvider.CLAUDE); capture("393-claude")
    }
}
