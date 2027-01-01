package com.example.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gehirn und KI bleiben getrennte Module: Die App kennt die KI nur über [KiAnschluss], das Gehirn kennt sie gar nicht. */
class ModulGrenzenTest {
    private val root = listOf("src/main/java/com/example", "app/src/main/java/com/example").map(::File).first(File::isDirectory)
    private val sources = root.walk().filter { it.extension == "kt" }.associate { it.relativeTo(root).path to it.readText() }
    /** Leer, wenn der Ordner entfernt ist. */
    private val assistent = listOf("../assistent/src", "assistent/src").map(::File).firstOrNull(File::isDirectory)?.let { ordner -> ordner.walk().filter { it.extension == "kt" }.associate { it.relativeTo(ordner).path to it.readText() } }.orEmpty()
    private fun offenders(pattern: String, files: (String) -> Boolean) = offenders(sources, pattern, files)
    private fun offenders(sources: Map<String, String>, pattern: String, files: (String) -> Boolean) = sources.filter { files(it.key) && Regex(pattern).containsMatchIn(it.value) }.keys.toList()

    @Test fun onlyTheConnectionPointKnowsTheAiModule() {
        assertEquals(listOf("ui/KiAnschluss.kt"), offenders("""com\.example\.ki\b""") { !it.startsWith("ki/") })
        assertEquals(1, Regex("""com\.example\.ki\b""").findAll(sources.getValue("ui/KiAnschluss.kt")).count())
    }

    @Test fun providersStayInsideTheAiModule() = assertEquals(emptyList<String>(),
        offenders("""\b(GeminiClient|OpenAiClient|ClaudeClient|GrokClient|CloudClient|GeminiProvider|CloudProvider|GeminiAnalysisException|CloudAnalysisException)\b""") { !it.startsWith("ki/") })

    @Test fun brainDoesNotKnowTheAi() {
        val brain = sources.keys.filter { it.startsWith("app/gehirn/") } + listOf("data/GehirnPrefsSpeicher.kt", "data/LearnedVendorRuleCodec.kt", "ui/GehirnScreen.kt", "ui/WiederkehrendScreen.kt", "ui/NotizenScreen.kt")
        assertTrue(sources.keys.containsAll(brain) && brain.size > 4)
        assertEquals(emptyList<String>(), offenders("""com\.example\.(ki|api)\b|\bKiAnschluss\b|\bAiProvider""") { it in brain })
    }

    /** Andere Bereiche öffnen Dokumente nur über den Eingang des Moduls; die Regeln kennen weder Oberfläche noch KI. */
    @Test fun documentsAreReachedOnlyThroughTheirEntrance() {
        val inside = setOf("DokumenteModul", "DocumentFeature", "DocumentsScreen", "DocumentDetails", "DocumentPages").map { "ui/$it.kt" }
        assertTrue(sources.keys.containsAll(inside))
        assertEquals(emptyList<String>(), offenders("""\b(DocumentManagementScreen|DocumentDetail(Route|Pane|Layout)|DocumentEditRoute|DocumentTrashScreen|DocumentOverview)\b""") { it !in inside })
        val rules = sources.keys.filter { it.startsWith("app/dokumente/") }
        assertEquals(3, rules.size)
        assertEquals(emptyList<String>(), offenders("""com\.example\.(ui|ki|api)\b|\bKiAnschluss\b""") { it in rules })
    }

    /** Verstehen darf mit einer KI, rechnen und nachsehen nie. */
    @Test fun assistantAnswersWithoutAiAndWithoutTheSurface() {
        val rules = assistent.keys.filter { "/regeln/" in it }
        if (assistent.isNotEmpty()) assertEquals(11, rules.size)
        assertEquals(emptyList<String>(), offenders(assistent, """com\.example\.(ki|api|ui)\b|\bandroidx?\.|\bKiAnschluss\b""") { it in rules })
    }

    @Test fun onlyTheConnectionPointKnowsTheAssistant() {
        assertEquals(listOf("ui/AssistentAnschluss.kt"), offenders("""com\.example\.(app\.)?assistent\b|\bAssistentModul\b""") { true })
        // Die App fragt immer nach, ob es ihn gibt.
        assertEquals(emptyList<String>(), offenders("""AssistentAnschluss\.modul!!|assistentSitzung!!""") { true })
        assertEquals(emptyList<String>(), offenders(assistent, """com\.example\.ki\b""") { true })
    }

    @Test fun aiReachesTheBrainOnlyThroughTheApp() = assertEquals(emptyList<String>(), offenders("""\bgehirn\b|GehirnEintrag|GehirnPrefs""") { it.startsWith("ki/") })

    @Test fun onlyTheConnectionPointKnowsTheTestModule() = assertEquals(listOf("ui/VerbesserungenAnschluss.kt"), offenders("""com\.example\.verbesserungen\b""") { true })

    @Test fun onlyTheConnectionPointKnowsTheLocalAi() = assertEquals(listOf("api/LokaleKi.kt"), offenders("""com\.example\.lokaleki\b|litertlm""") { true })

    @Test fun ordinaryBuildsRecordNothing() {
        assertFalse(com.example.BuildConfig.TEST_APP)
        assertNull(VerbesserungenAnschluss.modul); assertNull(com.example.util.DiagnosticLog.beiFehler)
    }

    /** Fehlermeldungen des Protokolls liest in der Test-App das Modul „Verbesserungen“ mit; sie dürfen keine Daten enthalten. */
    @Test fun diagnosticMessagesAreFixedTexts() {
        val calls = (sources + assistent).filterKeys { it != "util/DiagnosticLog.kt" }.flatMap { (file, text) -> Regex("""DiagnosticLog\.e\((.*)""").findAll(text).map { file to it.groupValues[1] } }
        assertTrue(calls.size > 50)
        assertEquals(emptyList<Pair<String, String>>(), calls.filterNot { Regex("""^(TAG|"\w+"), "[^"$]*"\).*""").matches(it.second) })
    }
}
