package com.example.lokaleki.anschluss

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.MainActivity
import com.example.api.AiProvider
import com.example.api.LokaleKiAnschluss
import com.example.api.LokaleKiStand
import com.example.api.LokaleKiVertrag
import com.example.api.ReceiptAnalysisProvider
import com.example.ui.IsolatedAndroidApplicationRule
import com.example.ui.ReceiptViewModel
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class LokaleKiSeiteComposeTest {
    private class Ersatz : LokaleKiVertrag {
        val stand = MutableStateFlow<LokaleKiStand>(LokaleKiStand.NichtGeladen())
        override val downloadGroesse = Gemma.GROESSE
        override fun stand(context: Context) = stand
        override fun laden(context: Context) { stand.value = LokaleKiStand.WartetAufWlan() }
        override fun entfernen(context: Context) { stand.value = LokaleKiStand.NichtGeladen() }
        override fun anbieter(context: Context): AiProvider = error("nicht gebraucht")
        override suspend fun formulieren(context: Context, auftrag: String): String? = null
    }
    private val ki = Ersatz()
    @get:Rule(order = 0) val applicationIsolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val einbau = object : ExternalResource() {
        private val vorher = LokaleKiAnschluss.modul
        override fun before() { LokaleKiAnschluss.modul = ki }
        override fun after() { LokaleKiAnschluss.modul = vorher }
    }
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun zeile(seite: String, name: String) {
        ui.onNodeWithTag("settings_$seite").performScrollToNode(hasTestTag("settings_row_$name")); ui.onNodeWithTag("settings_row_$name").performClick(); ui.waitForIdle()
    }
    private fun oeffnen() {
        ui.onNodeWithTag("nav_item_more").performClick()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen")); ui.onNodeWithTag("more_item_App-Einstellungen").performClick()
        zeile("overview", "ki"); zeile("ki", "selection"); ui.onNodeWithTag("add_ki").performClick()
    }
    private fun stand(neu: LokaleKiStand) { ui.runOnIdle { ki.stand.value = neu }; ui.waitForIdle() }
    private fun zurueck() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun bild(name: String) { ui.mainClock.advanceTimeBy(300); ui.waitForIdle(); captureScreenRoboImage("build/reports/lokale-ki/$name.png") }

    @Test fun loadingMakesItSelectableAndDeletingRemovesIt() {
        oeffnen(); bild("handy-hinzufuegen")
        ui.onNodeWithTag("settings_row_add_LOKAL").assertTextContains("Ohne Schlüssel · 2,6 GB Download")
        zeile("selection", "add_LOKAL"); bild("handy-laden")
        ui.onNodeWithTag("local_load").performClick(); ui.onNodeWithTag("local_state").assertTextContains("Wartet auf WLAN")
        stand(LokaleKiStand.Laedt(1_164_000_000L, Gemma.GROESSE)); ui.onNodeWithTag("local_state").assertTextContains("1,2 GB von 2,6 GB geladen"); bild("handy-laedt")
        assertFalse(vm.aiProviderState.value.ready)
        stand(LokaleKiStand.WirdGeprueft); stand(LokaleKiStand.Bereit)
        assertEquals(ReceiptAnalysisProvider.LOKAL, vm.aiProviderState.value.provider); assertTrue(vm.aiProviderState.value.ready); bild("handy-bereit")
        zurueck(); ui.onNodeWithTag("select_LOKAL").assertIsSelected(); ui.onNodeWithTag("settings_row_add_LOKAL").assertDoesNotExist(); bild("handy-ausgewaehlt")
        zurueck(); ui.onNodeWithTag("settings_row_selection").assertTextContains("Aktiv: Lokale KI"); bild("handy-ki-einstellungen")
        zeile("ki", "local"); ui.onNodeWithTag("local_delete").performClick(); ui.onNodeWithTag("confirm_local_delete").performClick()
        ui.onNodeWithTag("local_state").assertTextContains("Noch nicht geladen"); assertFalse(vm.aiProviderState.value.ready)
        zurueck(); ui.onNodeWithTag("settings_row_local").assertDoesNotExist()
    }

    @Test fun cancelAndErrorsAreOfferedOnThePage() {
        oeffnen(); zeile("selection", "add_LOKAL")
        ui.onNodeWithTag("local_load").performClick(); ui.onNodeWithTag("local_cancel").performClick(); ui.onNodeWithTag("local_load").assertIsDisplayed()
        stand(LokaleKiStand.NichtGeladen("Zu wenig Speicherplatz: Es fehlen noch 1,2 GB.", 900_000_000L))
        ui.onNodeWithTag("settings_error").assertIsDisplayed(); ui.onNodeWithText("Weiter laden").assertIsDisplayed()
        stand(LokaleKiStand.NichtMoeglich("Dieses Gerät hat zu wenig Arbeitsspeicher.")); ui.onNodeWithTag("local_load").assertDoesNotExist()
        zurueck(); ui.onNodeWithTag("settings_row_add_LOKAL").assertTextContains("Auf diesem Gerät nicht möglich")
    }

    @Test fun withoutTheModuleNothingPointsToIt() {
        LokaleKiAnschluss.modul = null
        oeffnen(); ui.onNodeWithTag("settings_row_add_LOKAL").assertDoesNotExist(); ui.onNodeWithTag("settings_row_add_GEMINI").assertIsDisplayed()
    }

    @Test @Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-240dpi") fun tablet() {
        oeffnen(); bild("tablet-hinzufuegen"); zeile("selection", "add_LOKAL"); bild("tablet-laden")
        ui.onNodeWithTag("local_load").assertIsDisplayed()
    }

    @Test @Config(sdk = [35], qualifiers = "w360dp-h800dp-night-320dpi", fontScale = 1.5f) fun darkWithLargeText() {
        oeffnen(); zeile("selection", "add_LOKAL"); stand(LokaleKiStand.Bereit); bild("dunkel-gross")
        ui.onNodeWithTag("local_delete").assertExists()
    }
}
