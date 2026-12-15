package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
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
        onView(isRoot()).captureRoboImage("build/reports/backup-screens/14-Wiederherstellung.png")
        ui.runOnIdle { failed.value = true; scale.value = 1.5f }
        ui.onNodeWithTag("offline_restore_progress").assertDoesNotExist()
        val retry = ui.onNodeWithTag("offline_restore_retry").performScrollTo().assertIsDisplayed()
        onView(isRoot()).captureRoboImage("build/reports/backup-screens/15-Wiederherstellung.png")
        retry.performClick()
        ui.onNodeWithTag("offline_restore_progress").assertIsDisplayed()
    }
}
