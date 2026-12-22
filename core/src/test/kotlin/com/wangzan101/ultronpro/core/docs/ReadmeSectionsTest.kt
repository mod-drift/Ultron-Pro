package com.wangzan101.ultronpro.core.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** README.md、docs/readme/README.zh-CN.md paragraphs generated in(Inline knowledge、Service provider preset)Same as source.;Run if you don't agree. `./gradlew updateReadme`。 */
class ReadmeSectionsTest {
    private val root = File("..").canonicalFile

    @Test fun readmeMatchesGenerated() {
        val readme = File(root, ReadmeSections.README).readText()
        val expected = ReadmeSections.render(readme, ReadmeSections.sections(root, english = true))
        assertEquals("README.md The paragraphs that were generated expired.,Run ./gradlew updateReadme", expected, readme)
    }

    @Test fun chineseReadmeMatchesGenerated() {
        val readme = File(root, ReadmeSections.README_ZH).readText()
        val expected = ReadmeSections.render(readme, ReadmeSections.sections(root, english = false))
        assertEquals("${ReadmeSections.README_ZH} The paragraphs that were generated expired.,Run ./gradlew updateReadme", expected, readme)
    }

    @Test fun renderReplacesOnlyBetweenMarkers() {
        val text = "Front\n${ReadmeSections.start("x")}\nOld\n${ReadmeSections.end("x")}\nBack\n"
        assertEquals(
            "Front\n${ReadmeSections.start("x")}\nNew\n${ReadmeSections.end("x")}\nBack\n",
            ReadmeSections.render(text, mapOf("x" to "New")),
        )
    }

    @Test fun missingMarkerFails() {
        val e = assertThrows(IllegalStateException::class.java) { ReadmeSections.render("No tag", mapOf("x" to "New")) }
        assertTrue(e.message.orEmpty(), "Missing" in e.message.orEmpty())
    }

    @Test fun readsPresetsFromSource() {
        val src = """
            ProviderPreset("Ace", ProviderConfig.Kind.OpenAiCompat, "https://a.example/v1", caps()),
            ProviderPreset("B", ProviderConfig.Kind.Gemini, "https://b.example", caps(vision = true)),
            ProviderPreset("Custom", ProviderConfig.Kind.OpenAiCompat, "", caps()),
        """.trimIndent()
        assertEquals(
            listOf(
                ReadmeSections.Preset("Ace", "OpenAiCompat", "https://a.example/v1"),
                ReadmeSections.Preset("B", "Gemini", "https://b.example"),
                ReadmeSections.Preset("Custom", "OpenAiCompat", ""),
            ),
            ReadmeSections.presets(src),
        )
    }

    /** Customly connectable interfaces also write Responses,I'm at the end.(Same order as on interface),Not according to the order of appearance in the preset。 */
    @Test fun customKindsListResponsesLast() {
        val presets = listOf(
            ReadmeSections.Preset("Ace", "OpenAiCompat", "https://a.example/v1"),
            ReadmeSections.Preset("B", "OpenAiResponses", "https://b.example/v1"),
            ReadmeSections.Preset("c", "Gemini", "https://c.example"),
            ReadmeSections.Preset("Custom", "OpenAiCompat", ""),
        )
        assertTrue(ReadmeSections.providers(presets).endsWith("Internal Ace、B、c Waiting for service provider presets；Selection of other service providers「Custom」，OpenAI Compatibility、Gemini、OpenAI Responses I can get the interface.。"))
        assertTrue(ReadmeSections.providersEn(presets).endsWith("which takes any OpenAI-compatible, Gemini or OpenAI Responses endpoint."))
    }
}
