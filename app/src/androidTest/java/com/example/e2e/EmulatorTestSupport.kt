package com.example.e2e

import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.example.BuildConfig
import com.example.MainActivity
import com.example.data.AppDatabase
import com.example.data.PersistentPreferenceInventory
import com.example.data.PropertyMetadata
import com.example.ui.AppScreen
import com.example.ui.ReceiptViewModel
import com.example.ui.WohneinheitStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File

private const val DEVICE_ARTIFACTS = "/sdcard/Download/immopilot-emulator-e2e"
private val databaseScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
).bufferedReader().use { it.readText().trim() }

/** Only clears data in an explicitly permitted, disposable debug emulator. */
class EmulatorEnvironmentRule(private val fontScale: () -> Float) : ExternalResource() {
    private var originalFontScale: String? = null

    override fun before() {
        check(BuildConfig.DEBUG && Build.HARDWARE in setOf("ranchu", "goldfish")) {
            "Diese Tests dürfen ausschließlich auf einem isolierten Debug-Emulator laufen."
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.aistudio.steuerassistent.vnhqkp")
        check(InstrumentationRegistry.getArguments().getString("immopilotDisposableEmulator") == "true") {
            "Testdatenbereinigung benötigt -Pandroid.testInstrumentationRunnerArguments.immopilotDisposableEmulator=true"
        }
        runBlocking(Dispatchers.IO) {
            AppDatabase.getDatabase(context, databaseScope).clearAllTables()
        }
        PersistentPreferenceInventory.stores.forEach {
            check(context.getSharedPreferences(it.name, 0).edit().clear().commit())
        }
        originalFontScale = shell("settings get system font_scale")
        shell("mkdir -p $DEVICE_ARTIFACTS")
        // CI initializes the system launcher once before instrumentation starts.
        // Never kill Quickstep during ActivityScenario's return-to-home transition:
        // API 35 can retain its recents input consumer and stop delivering focus.
    }

    fun prepareFontScale(ui: ComposeTestRule) {
        val original = checkNotNull(originalFontScale) { "Die geschützte Emulator-Vorbereitung muss zuerst laufen." }
        val priorScale = if (original == "null") 1.0f else requireNotNull(original.toFloatOrNull())
        // settings put returns before WindowManager applies the configuration. CI observed
        // a previous test's reset to 1.0 arriving after the next 1.5 test had already launched.
        // Settle that reset first, then wait for both the setting and real system configuration.
        val deadline = android.os.SystemClock.uptimeMillis() + 10_000
        fun awaitApplied(scale: Float, reassertLostWrite: Boolean = false) {
            ui.waitUntil((deadline - android.os.SystemClock.uptimeMillis()).coerceAtLeast(1)) {
                val stored = shell("settings get system font_scale")
                if (reassertLostWrite && stored.toFloatOrNull() != scale) {
                    // Android may persist the previous configuration after its WindowManager
                    // state is already visible. Reassert the fixture only if the write was lost.
                    shell("settings put system font_scale $scale")
                    false
                } else {
                    fontScaleIsApplied(scale, stored)
                }
            }
        }
        awaitApplied(priorScale)
        val requested = fontScale()
        shell("settings put system font_scale $requested")
        awaitApplied(requested, reassertLostWrite = true)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    private fun fontScaleIsApplied(expected: Float, storedSetting: String): Boolean {
        val stored = (if (storedSetting == "null") 1.0f else storedSetting.toFloatOrNull())
            ?: return false
        val applied = Regex("(?m)^\\s*mGlobalConfiguration=\\{([0-9]+(?:\\.[0-9]+)?)\\s")
            .find(shell("dumpsys window"))?.groupValues?.get(1)?.toFloatOrNull() ?: return false
        return kotlin.math.abs(stored - expected) < .01f && kotlin.math.abs(applied - expected) < .01f
    }

    override fun after() {
        originalFontScale?.let {
            if (it == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale $it")
        }
    }
}

/** Real MainActivity and production Room/preferences; no alternate app or navigation host. */
abstract class EmulatorTestSupport {
    protected open val fontScale = 1.0f
    @get:Rule(order = 0) val environment = EmulatorEnvironmentRule { fontScale }
    @get:Rule(order = 1) val ui = createEmptyComposeRule()
    protected lateinit var scenario: ActivityScenario<MainActivity>
    protected val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    protected val db get() = AppDatabase.getDatabase(context, databaseScope)
    protected val vm: ReceiptViewModel
        get() {
            var result: ReceiptViewModel? = null
            scenario.onActivity { result = ViewModelProvider(it)[ReceiptViewModel::class.java] }
            return requireNotNull(result)
        }

    // Launch after Compose has registered its roots; close after failure diagnostics.
    @get:Rule(order = 2) val activityLifecycle = object : ExternalResource() {
        override fun before() {
            // The Compose rule is initialized here, and the Activity must not launch with
            // a still-pending font configuration from the previous disposable test.
            try { environment.prepareFontScale(ui) }
            catch (failure: Throwable) {
                runCatching { saveWindowState("font-setup-$fontScale-failure") }
                throw failure
            }
            scenario = ActivityScenario.launch(MainActivity::class.java)
            ui.onNodeWithTag("dashboard").assertIsDisplayed()
            // Semantics can remain readable behind another Android window. Real key
            // input requires the launched activity to own focus, not just Compose roots.
            try {
                ui.waitUntil(10_000) {
                    var focused = false
                    scenario.onActivity { focused = it.window.decorView.hasWindowFocus() }
                    focused
                }
            } catch (failure: Throwable) {
                runCatching { saveWindowState("activity-start-font-$fontScale-failure") }
                // ExternalResource.after is not called when before throws.
                runCatching { scenario.close() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
            val resources = context.resources
            saveText("environment-font-${fontScale}.txt", buildString {
                appendLine("api=${Build.VERSION.SDK_INT}; android=${Build.VERSION.RELEASE}")
                appendLine("width_px=${resources.displayMetrics.widthPixels}; height_px=${resources.displayMetrics.heightPixels}")
                appendLine("density_dpi=${resources.displayMetrics.densityDpi}; density=${resources.displayMetrics.density}")
                appendLine("width_dp=${resources.configuration.screenWidthDp}; height_dp=${resources.configuration.screenHeightDp}")
                appendLine("font_scale=${resources.configuration.fontScale}")
            })
        }
        override fun after() { if (::scenario.isInitialized) scenario.close() }
    }
    @get:Rule(order = 3) val failureDiagnostics = object : TestWatcher() {
        override fun failed(error: Throwable, description: Description) {
            val name = "${description.testClass.simpleName}-${description.methodName}-failure"
            runCatching { saveWindowState(name) }
            // Diagnostics must not replace the original assertion/exception.
            runCatching { capture(name) }.onFailure {
                // A failing popup/missing Compose root still gets a device image.
                runCatching { saveBitmap(name, requireNotNull(
                    InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                )) }
            }
            runCatching { saveText("$name.txt", ui.onRoot(useUnmergedTree = true).printToString()) }
        }
    }

    private fun saveWindowState(name: String) {
        val windows = shell("dumpsys window")
        saveText("$name-windows.txt", windows)
        val input = shell("dumpsys input")
        saveText("$name-input.txt", input)
        input.lineSequence().filter { "Focused" in it || "InputConsumer" in it }
            .forEach { android.util.Log.e("EmulatorInput", it) }
        windows.lineSequence().filter { line ->
            listOf("mCurrentFocus", "mFocusedApp", "mTopFocusedDisplayId", "mKeyguard", "Window #")
                .any(line::contains)
        }.forEach { android.util.Log.e("EmulatorWindow", it) }
    }

    protected fun capture(name: String) {
        ui.waitForIdle()
        // PixelCopy waits for a committed Android window frame. A device-wide
        // screenshot can otherwise capture the frame before a recent UI change.
        val target = if (ui.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()) {
            ui.onNode(isDialog())
        } else ui.onRoot()
        saveBitmap(name, target.captureToImage().asAndroidBitmap())
    }

    protected fun capture(name: String, target: SemanticsNodeInteraction) {
        ui.waitForIdle()
        saveBitmap(name, target.captureToImage().asAndroidBitmap())
    }

    private fun saveBitmap(name: String, bitmap: Bitmap) {
        val file = File(requireNotNull(context.getExternalFilesDir(null)), "$name.png")
        try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { bitmap.recycle() }
        copyDiagnostic(file)
    }

    private fun saveText(name: String, text: String) {
        val file = File(requireNotNull(context.getExternalFilesDir(null)), name)
        file.writeText(text)
        copyDiagnostic(file)
    }

    protected fun saveArtifact(name: String, bytes: ByteArray) {
        val file = File(requireNotNull(context.getExternalFilesDir(null)), name)
        file.writeBytes(bytes)
        copyDiagnostic(file)
    }

    private fun copyDiagnostic(file: File) {
        // Shared shell-owned output survives AGP uninstalling the APK after tests.
        // UiAutomation executes argv directly, without shell quotes or &&.
        // These generated package/file paths have no whitespace.
        val destination = "$DEVICE_ARTIFACTS/${file.name}"
        shell("cp ${file.absolutePath} $destination")
        val copiedBytes = shell("stat -c %s $destination").toLongOrNull()
        check(copiedBytes == file.length()) {
            "Diagnoseartefakt konnte nicht gesichert werden: ${file.name}; bytes=$copiedBytes/${file.length()}"
        }
    }

    protected fun clickTab(screen: AppScreen) {
        ui.onNodeWithTag("nav_item_${screen.name.lowercase()}").assertIsDisplayed().performClick()
        ui.onNodeWithTag("nav_item_${screen.name.lowercase()}").assertIsSelected()
        assertEquals(screen, vm.currentScreen.value)
    }

    protected fun clickMore(label: String) {
        clickTab(AppScreen.MORE)
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_$label"))
        ui.onNodeWithTag("more_item_$label").assertIsDisplayed().performClick()
    }

    protected fun systemBack() {
        // Keep Espresso's real key injection and main-thread synchronization, but select
        // the actually focused window instead of a cached Activity behind a modal dialog.
        Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isRoot()).inRoot(focusedAndroidWindow())
            .perform(androidx.test.espresso.action.ViewActions.pressBack())
        ui.waitForIdle()
    }

    private fun focusedAndroidWindow() = object : org.hamcrest.TypeSafeMatcher<androidx.test.espresso.Root>() {
            override fun matchesSafely(root: androidx.test.espresso.Root): Boolean = root.decorView.hasWindowFocus()
            override fun describeTo(description: org.hamcrest.Description) { description.appendText("focused Android window") }
    }

    protected fun seedProperty(id: String = "e2e-property", name: String = "Testobjekt", rented: Boolean = false): PropertyMetadata {
        val model = vm
        val property = PropertyMetadata(propertyId = id, name = name, adresse = "Beispielstraße 1", wohneinheiten = "WE 01")
        val unit = WohneinheitStatus(name = "WE 01", label = "Testwohnung", status = if (rented) "Vermietet" else "Leerstand",
            mieter = if (rented) "Testmieter Alt" else "", kaltmiete = if (rented) 600.0 else 0.0,
            wohnflaeche = 41.25, mietvertragsstart = if (rented) "2021-04-01" else "", unitId = "$id-unit")
        // Prepared navigation/accounting fixtures need fully persisted state.
        // Publish the Room row only after its preferences exist, so reactive
        // readers cannot generate and write a competing fallback unit identity.
        // PropertyPersistenceEmulatorTest separately exercises the real UI wizard.
        runBlocking(Dispatchers.IO) {
            val prefix = "property_${id}_unit_${unit.name}_"
            check(context.getSharedPreferences("wohneinheiten_prefs", 0).edit()
                .putString(prefix + "id", unit.unitId)
                .putString(prefix + "label", unit.label)
                .putString(prefix + "status", unit.status)
                .putString(prefix + "mieter", unit.mieter)
                .putFloat(prefix + "rent", unit.kaltmiete.toFloat())
                .putFloat(prefix + "area", unit.wohnflaeche.toFloat())
                .putString(prefix + "start", unit.mietvertragsstart)
                .putString("property_${id}_unit_id_index_0", unit.unitId)
                .commit())
            db.propertyDao().insertPropertyMetadata(property.copy(id = db.propertyDao().nextPropertyId()))
        }
        ui.waitUntil(10_000) { model.properties.value.any { it.propertyId == id } }
        ui.runOnIdle { model.selectProperty(id) }
        ui.waitUntil(10_000) { model.propertyMetadata.value?.propertyId == id &&
            model.wohneinheitenStatus.value.singleOrNull() == unit }
        return model.properties.value.single { it.propertyId == id }
    }

    /**
     * Breiter als sein Feld ist ein Text nur, wenn eine gesetzte Zeile hinausragt. `didOverflowWidth` vergleicht
     * dagegen mit der größtmöglichen Absatzbreite und meldet jeden Text, der nur so breit wie sein Inhalt ist.
     */
    protected fun textExceedsWidth(layout: androidx.compose.ui.text.TextLayoutResult): Boolean =
        (0 until layout.lineCount).any { layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1f }

    protected fun openUnits(propertyId: String) {
        clickTab(AppScreen.PROPERTIES)
        ui.onNodeWithTag("property_card_$propertyId").performScrollTo().performClick()
        ui.onNode(hasText("Einheiten") and hasClickAction()).performScrollTo().performClick()
        ui.onNodeWithTag("property_units_overview").assertIsDisplayed()
    }

    protected fun input(label: String, value: String, scroll: Boolean = true) {
        val node = ui.onNode(hasText(label) and hasSetTextAction())
        if (scroll) node.performScrollTo()
        node.performTextReplacement(value)
        // Close the real IME without using BACK (which is separately asserted).
        closeFocusedSoftKeyboard()
    }
    protected fun selectCalendarDate(tag: String, german: String, day: String, scroll: Boolean = true) {
        val field = ui.onNodeWithTag(tag)
        if (scroll) field.performScrollTo()
        field.assertIsDisplayed().performTextReplacement(german)
        closeFocusedSoftKeyboard()
        ui.onNodeWithTag(tag).performClick()
        ui.onNodeWithTag("app_date_picker").assertExists()
        ui.onNode(SemanticsMatcher("Kalendertag $day") { node ->
            (node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).any {
                Regex("(^|\\D)$day(\\D|$)").containsMatchIn(it)
            } && node.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) != null
        }, useUnmergedTree = true).performClick()
        ui.onNodeWithTag("app_date_apply").performClick()
        ui.onNodeWithTag(tag).assertTextContains(german)
    }

    private fun closeFocusedSoftKeyboard() {
        // Being a dialog does not imply current Android focus: an older editor
        // or a calendar window can remain registered during a window transition.
        Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isRoot())
            .inRoot(focusedAndroidWindow())
            .perform(androidx.test.espresso.action.ViewActions.closeSoftKeyboard())
    }

}
