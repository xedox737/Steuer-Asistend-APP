package com.example.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gehirn und KI bleiben getrennte Module: Die App kennt die KI nur über [KiAnschluss], das Gehirn kennt sie gar nicht. */
class ModulGrenzenTest {
    private val root = listOf("src/main/java/com/example", "app/src/main/java/com/example").map(::File).first(File::isDirectory)
    private val sources = root.walk().filter { it.extension == "kt" }.associate { it.relativeTo(root).path to it.readText() }
    private fun offenders(pattern: String, files: (String) -> Boolean) = sources.filter { files(it.key) && Regex(pattern).containsMatchIn(it.value) }.keys.toList()

    @Test fun onlyTheConnectionPointKnowsTheAiModule() {
        assertEquals(listOf("ui/KiAnschluss.kt"), offenders("""com\.example\.ki\b""") { !it.startsWith("ki/") })
        assertEquals(1, Regex("""com\.example\.ki\b""").findAll(sources.getValue("ui/KiAnschluss.kt")).count())
    }

    @Test fun providersStayInsideTheAiModule() = assertEquals(emptyList<String>(),
        offenders("""\b(GeminiClient|OpenAiClient|GeminiProvider|OpenAiProvider|GeminiAnalysisException|OpenAiAnalysisException)\b""") { !it.startsWith("ki/") })

    @Test fun brainDoesNotKnowTheAi() {
        val brain = sources.keys.filter { it.startsWith("app/gehirn/") } + listOf("data/GehirnPrefsSpeicher.kt", "data/LearnedVendorRuleCodec.kt", "ui/GehirnScreen.kt")
        assertTrue(sources.keys.containsAll(brain) && brain.size > 4)
        assertEquals(emptyList<String>(), offenders("""com\.example\.(ki|api)\b|\bKiAnschluss\b|\bAiProvider""") { it in brain })
    }

    @Test fun aiReachesTheBrainOnlyThroughTheApp() = assertEquals(emptyList<String>(), offenders("""\bgehirn\b|GehirnEintrag|GehirnPrefs""") { it.startsWith("ki/") })
}
