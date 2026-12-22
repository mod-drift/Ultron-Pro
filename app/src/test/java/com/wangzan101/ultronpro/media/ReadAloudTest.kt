package com.wangzan101.ultronpro.media

import com.wangzan101.ultronpro.core.model.StreamingTtsModel
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.TtsModel
import com.wangzan101.ultronpro.core.model.TtsRequest
import com.wangzan101.ultronpro.core.model.TtsResponse
import com.wangzan101.ultronpro.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import com.wangzan101.ultronpro.settings.TtsProtocol
import com.wangzan101.ultronpro.settings.VoiceChoice
import com.wangzan101.ultronpro.settings.VoiceSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudTest {
    @Test fun disabledVoiceNeverResolvesAModelOrSynthesizes() = runTest {
        val prefs = MemoryPrefs()
        val settings = VoiceSettings(prefs)
        settings.setChoice(VoiceChoice("p", "m", TtsProtocol.OpenAiSpeech, "alloy"))
        settings.setAutoRead(true)
        settings.setEnabled(false)
        val restored = VoiceSettings(prefs)

        readAloud("answer", restored,
            model = { _, _ -> error("disabled voice must not resolve a provider") },
            play = { _, _, _ -> error("disabled voice must not play audio") },
        )
    }

    @Test fun enabledVoiceUsesSettingsAndDisablingBlocksTheNextCall() = runTest {
        val settings = VoiceSettings(MemoryPrefs())
        settings.setChoice(VoiceChoice("p", "m", TtsProtocol.OpenAiSpeech, "alloy", 1.2f))
        val requests = mutableListOf<TtsRequest>()
        var resolved = 0
        val streamingChoices = mutableListOf<Boolean>()
        val model = object : TtsModel {
            override val name = "test"
            override val capabilities = TtsCapabilities()
            override suspend fun synthesize(request: TtsRequest): TtsResponse {
                requests += request
                return TtsResponse(byteArrayOf(1, 2), "audio/wav")
            }
        }
        suspend fun speak() = readAloud("answer", settings,
            model = { _, _ -> resolved++; model },
            play = { selected, request, streaming ->
                selected.synthesize(request.single())
                streamingChoices += streaming
            },
        )

        speak()
        settings.setEnabled(false)
        speak()

        assertEquals(1, resolved)
        // It's not the same speed
        assertEquals(listOf(false), streamingChoices)
        assertEquals(listOf(TtsRequest("answer", "alloy", 1.2f, "wav")), requests)
    }

    @Test fun longStreamingReplyKeepsShortParagraphsAndCompleteListItemsTogether() = runTest {
        val intro = "Sentence".repeat(24) + "。\n\n"
        val firstItems = "- ${"Ace".repeat(30)}\n- ${"B".repeat(16)}\n"
        val remainingItems = "- ${"c".repeat(16)}\n- ${"Ding.".repeat(16)}\n\n"
        val closing = "${"End".repeat(18)}？"

        val requests = streamingRequests(intro + firstItems + remainingItems + closing)

        assertEquals(listOf(intro + firstItems, remainingItems + closing).map { TtsRequest(it, "alloy", 1f, "wav") }, requests)
    }

    @Test fun splittingPreservesWholeGraphemes() = runTest {
        val beforeEmoji = "Ace".repeat(75) + "aa"
        val first = beforeEmoji + "👩‍💻"
        val text = first + "B".repeat(77)

        val requests = streamingRequests(text)

        assertEquals(first, requests.first().text)
        assertEquals(text, requests.joinToString("") { it.text })
    }

    /** No word limit: no matter how long the answer is, it will be read in its entirety; models that cannot be streamed are also segmented, and each segment is within the length of a single request. */
    @Test fun longReplyIsReadInFullInSegmentsForEveryModel() = runTest {
        val text = ("It's a very common word for length.".repeat(4) + "\n\n").repeat(60) + "Plain English sentences follow here. ".repeat(80)
        for (model in listOf(streamingModel(), wholeModel())) {
            val requests = streamingRequests(text, model)
            assertTrue(text.length > 4000)
            assertTrue(requests.size > 10)
            assertEquals(text.replace(Regex("\\s+"), ""), requests.joinToString("") { it.text }.replace(Regex("\\s+"), ""))
            assertTrue(requests.all { it.text.length <= 228 })
        }
    }

    @Test fun longLatinReplySplitsBetweenWords() = runTest {
        val text = "ordinary words ".repeat(28)
        val requests = streamingRequests(text)

        assertEquals(text, requests.joinToString("") { it.text })
        assertEquals(true, requests.dropLast(1).all { it.text.endsWith(" ") })
        assertEquals(true, requests.all { it.text.trim().length <= 228 })
    }

    @Test fun blankTextAndWhitespaceBetweenParagraphsNeverBecomeRequests() = runTest {
        val text = "First paragraph. \n\n" + " ".repeat(400) + "Paragraph."

        assertEquals(emptyList<TtsRequest>(), streamingRequests(" \n\t "))
        assertEquals(listOf("First paragraph.", "Paragraph."), streamingRequests(text).map { it.text.trim() })
    }

    private fun streamingModel() = object : StreamingTtsModel {
        override val name = "test"
        override val capabilities = TtsCapabilities()
        override suspend fun synthesize(request: TtsRequest) = error("playback is injected")
        override fun streamAudio(request: TtsRequest) = error("playback is injected")
    }

    private fun wholeModel() = object : TtsModel {
        override val name = "whole"
        override val capabilities = TtsCapabilities()
        override suspend fun synthesize(request: TtsRequest) = error("playback is injected")
    }

    private suspend fun streamingRequests(text: String, model: TtsModel = streamingModel()): List<TtsRequest> {
        val settings = VoiceSettings(MemoryPrefs())
        settings.setChoice(VoiceChoice("p", "m", TtsProtocol.OpenAiSpeech, "alloy"))
        val requests = mutableListOf<List<TtsRequest>>()
        readAloud(text, settings,
            model = { _, _ -> model },
            play = { _, batch, streaming ->
                assertEquals(true, streaming)
                requests += batch
            },
        )
        return requests.flatten()
    }
}
