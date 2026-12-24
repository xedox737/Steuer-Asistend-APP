package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-420dpi")
class Ui2ComponentsComposeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val clicks = mutableListOf<String>()

    private fun render(name: String, dark: Boolean = false, scale: Float = 1f) {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MyApplicationTheme(darkTheme = dark) {
                    Column(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(Ui2.screenPadding),
                        verticalArrangement = Arrangement.spacedBy(Ui2.spacing)
                    ) {
                        Text("Mehr", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                        Ui2Section("Verwaltung") {
                            Ui2ListRow("Dokumente", Modifier.testTag("row_click"), "Verträge, Schriftverkehr, Vorlagen",
                                Icons.Default.Folder, onClick = { clicks += "row" })
                            Ui2RowDivider()
                            Ui2ListRow("Daten & Sicherung", Modifier.testTag("row_static"), "Sicherung, Zeitplan",
                                Icons.Default.Shield, Ui2Tone.Warning)
                            Ui2Tone.entries.forEach { Ui2ListRow(it.name, icon = Icons.Default.Info, tone = it) }
                        }
                        Ui2Destination("Gelerntes KI-Wissen", "Händler-Zuordnungen verwalten", Icons.Default.Build) { clicks += "destination" }
                        Ui2ActionGrid(listOf(
                            Ui2Action("Import", "CAMT-Datei", Icons.Default.Upload) { clicks += "action" },
                            Ui2Action("Regeln", "3 aktiv", Icons.Default.Rule, EmeraldGreen) {}
                        ))
                        Row(horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                            Ui2SecondaryButton("Abbrechen", { clicks += "secondary" }, Modifier.weight(1f))
                            Ui2PrimaryButton("Speichern", { clicks += "primary" }, Modifier.weight(1f), icon = Icons.Default.Check)
                        }
                        Ui2PrimaryButton("Gesperrt", { clicks += "disabled" }, Modifier.fillMaxWidth(), enabled = false)
                    }
                }
            }
        }
        ui.waitForIdle()
        ui.onRoot().captureRoboImage("build/reports/ui2-components/$name.png")
    }

    private fun verify() {
        ui.onNodeWithTag("row_click").assertHasClickAction().assertHeightIsAtLeast(48.dp).performClick()
        ui.onNodeWithTag("row_static").assertHasNoClickAction().assertHeightIsAtLeast(48.dp)
        ui.onNodeWithText("Gelerntes KI-Wissen").performClick()
        ui.onNodeWithText("Import").performClick()
        ui.onNodeWithText("Abbrechen").assertHeightIsAtLeast(46.dp).performClick()
        ui.onNodeWithText("Speichern").assertHeightIsAtLeast(46.dp).performClick()
        ui.onNodeWithText("Gesperrt").assertIsNotEnabled().performClick()
        assertEquals(listOf("row", "destination", "action", "secondary", "primary"), clicks)
    }

    @Test fun phoneLight() { render("handy-hell"); verify() }
    @Test fun phoneDark() { render("handy-dunkel", dark = true); verify() }
    @Test @Config(qualifiers = "w390dp-h1400dp-420dpi") fun phoneLargeFont() { render("handy-schrift-150", scale = 1.5f); verify() }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun tabletLight() { render("tablet-hell"); verify() }
}
