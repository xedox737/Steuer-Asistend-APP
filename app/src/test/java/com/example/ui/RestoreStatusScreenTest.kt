package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import com.example.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-320dpi")
class RestoreStatusScreenTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun completionCanBeDismissed() {
        val visible = mutableStateOf(true)
        ui.setContent {
            MyApplicationTheme {
                if (visible.value) RestoreStatusDialog(RestoreNotice("Daten wiederhergestellt",
                    "Die Wiederherstellung ist abgeschlossen.\n\n1 Immobilie · 2 Belege\n\nDie automatische Drive-Synchronisierung bleibt aus."),
                    close = { visible.value = false })
            }
        }
        ui.onNodeWithText("Fertig").assertIsDisplayed()
        ui.runOnUiThread { captureBackupDialog("16-Abschluss") }
        ui.onNodeWithText("Fertig").performClick()
        ui.onNodeWithText("Daten wiederhergestellt").assertDoesNotExist()
    }

    @Test fun progressAndRetryAtLargeFont() {
        val failed = mutableStateOf(false)
        val scale = mutableStateOf(1f)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale.value)) {
                MyApplicationTheme { RestoreStatusScreen(failed.value) { failed.value = false } }
            }
        }
        ui.onNodeWithTag("offline_restore_progress").assertIsDisplayed()
        ui.onNodeWithTag("offline_restore_retry").assertDoesNotExist()
        ui.runOnUiThread { captureBackupDialog("14-Wiederherstellung") }
        ui.runOnIdle { failed.value = true; scale.value = 1.5f }
        ui.onNodeWithTag("offline_restore_progress").assertDoesNotExist()
        val retry = ui.onNodeWithTag("offline_restore_retry").assertIsDisplayed()
        ui.runOnUiThread { captureBackupDialog("15-Wiederherstellung") }
        retry.performClick()
        ui.onNodeWithTag("offline_restore_progress").assertIsDisplayed()
    }
}
