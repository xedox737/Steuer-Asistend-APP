package com.example.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.api.ReceiptAnalysisProvider
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Beim Auswerten steht der Anbieter da, der wirklich liest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AiAnalysisLoadingComposeTest {
    @get:Rule val ui = createComposeRule()

    private fun check(provider: ReceiptAnalysisProvider) {
        ui.mainClock.autoAdvance = false
        ui.setContent { MyApplicationTheme { AiAnalysisLoadingContent(provider) } }
        repeat(3) { step ->
            ui.onNodeWithText("${provider.titel} liest Betrag, Datum und Aussteller").assertExists()
            ReceiptAnalysisProvider.entries.filter { it != provider }.forEach { ui.onAllNodesWithText(it.titel, substring = true, ignoreCase = true).assertCountEquals(0) }
            // Nur an einen Cloud-Anbieter wird etwas gesendet.
            val sends = ui.onAllNodesWithText("senden", substring = true).fetchSemanticsNodes().size
            assertEquals("Schritt $step", if (provider == ReceiptAnalysisProvider.LOKAL) 0 else 1, sends)
            if (step == 1) ui.onRoot().captureRoboImage("build/reports/assistant-ki/beleganalyse-${provider.name}.png")
            ui.mainClock.advanceTimeBy(1300)
        }
    }

    @Test fun localAi() = check(ReceiptAnalysisProvider.LOKAL)
    @Test fun gemini() = check(ReceiptAnalysisProvider.GEMINI)
    @Test fun openAi() = check(ReceiptAnalysisProvider.OPENAI)
    @Test fun claude() = check(ReceiptAnalysisProvider.CLAUDE)
    @Test fun grok() = check(ReceiptAnalysisProvider.GROK)
}
