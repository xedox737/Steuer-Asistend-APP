package com.example.ui

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.api.ReceiptAnalysisProvider
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Beim Auswerten steht der Anbieter da, der wirklich liest, und kein erfundener Fortschritt. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AiAnalysisLoadingComposeTest {
    @get:Rule val ui = createComposeRule()

    private fun check(provider: ReceiptAnalysisProvider, name: String = provider.name) {
        ui.mainClock.autoAdvance = false
        ui.setContent { MyApplicationTheme { AiAnalysisLoadingContent(provider) } }
        for ((wait, text) in listOf(0L to "Läuft seit 0 Sek.", 5_100L to "Läuft seit 5 Sek.", 70_000L to "Läuft seit 1 Min. 15 Sek.")) {
            ui.mainClock.advanceTimeBy(wait); ui.onNodeWithTag("ai_analysis_time").assertTextEquals(text)
            ui.onNodeWithText("${provider.titel} liest deinen Beleg …").assertExists()
            ui.onNodeWithTag("ai_analysis_running").assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
            ui.onAllNodesWithText("%", substring = true).assertCountEquals(0)
            ReceiptAnalysisProvider.entries.filter { it != provider }.forEach { ui.onAllNodesWithText(it.titel, substring = true, ignoreCase = true).assertCountEquals(0) }
            // Nur an einen Cloud-Anbieter wird etwas gesendet.
            val local = provider == ReceiptAnalysisProvider.LOKAL
            ui.onAllNodesWithText("gesendet", substring = true).assertCountEquals(if (local) 0 else 1)
            ui.onAllNodesWithText("bleibt auf dem Gerät", substring = true).assertCountEquals(if (local) 1 else 0)
        }
        ui.onRoot().captureRoboImage("build/reports/assistant-ki/beleganalyse-$name.png")
    }

    @Test fun localAi() = check(ReceiptAnalysisProvider.LOKAL)
    @Test fun gemini() = check(ReceiptAnalysisProvider.GEMINI)
    @Test fun openAi() = check(ReceiptAnalysisProvider.OPENAI)
    @Test fun claude() = check(ReceiptAnalysisProvider.CLAUDE)
    @Test fun grok() = check(ReceiptAnalysisProvider.GROK)
    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun darkLargeFont() = check(ReceiptAnalysisProvider.LOKAL, "dunkel-gross")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tablet() = check(ReceiptAnalysisProvider.LOKAL, "tablet")
}
