package com.wangzan101.ultronpro.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages from the self-built Fun-ASR real-time service; the sample is taken from the response of the real service (said a sentence in Chinese). */
class FunAsrProtocolTest {
    @Test fun openingAndClosingAreThePlainTextCommands() {
        val p = FunAsrProtocol()
        assertEquals(listOf("START"), p.opening())
        assertEquals(listOf("STOP"), p.closing())
        assertEquals(0L, p.packetGapMs)
    }

    // LANGUAGE (service-end hint in Chinese) is first sent when the language is specified, then START is sent; automatically, no more
    @Test fun languageIsSentBeforeStart() {
        assertEquals(listOf("LANGUAGE: Chinese", "START"), FunAsrProtocol(AsrLanguage.Chinese).opening())
        assertEquals(listOf("LANGUAGE: English", "START"), FunAsrProtocol(AsrLanguage.English).opening())
        assertEquals(listOf("LANGUAGE: Quill", "START"), FunAsrProtocol(AsrLanguage.Cantonese).opening())
        assertEquals(listOf("START"), FunAsrProtocol(AsrLanguage.Auto).opening())
        // Service confirmation for LANGUAGE is ahead of started, not beginning
        assertEquals(LiveAsrUpdate.None, FunAsrProtocol(AsrLanguage.Chinese).read(""""event": "language_set", "language": "Chinese""""))
    }

    @Test fun snapshotsReplaceTheWholeTextAndFinalWaitsForStopped() {
        val p = FunAsrProtocol()
        assertEquals(LiveAsrUpdate.Started, p.read("""{"event": "started"}"""))
        assertEquals(LiveAsrUpdate.Text("", ""), p.read("""{"sentences": [], "partial": "", "partial_start_ms": 0, "duration_ms": 500, "is_final": false}"""))
        assertEquals(LiveAsrUpdate.Text("", "Hello, help."), p.read(""""sentences": [ Chuckles ], "partial": "Hello, help.", "partial_start_ms": 0, "duration_ms": 1000, "is_final": false}"""))
        assertEquals(
            LiveAsrUpdate.Text("Open the wi-twilight first.", "Send a message to Chang San"),
            p.read("""{"sentences": [{"text": "Open the wi-twilight first.", "start": 0, "end": 1800, "spk": 0}], "partial": "Send a message to Chang San", "partial_start_ms": 1800, "duration_ms": 3000, "is_final": false}"""),
        )
        val final = """{"sentences": [{"text": "Open the wi-twilight first.", "start": 0, "end": 1800}, {"text": "Send a message to Chang San.", "start": 1800, "end": 6867}], "partial": "", "partial_start_ms": 0, "duration_ms": 6867, "is_final": true}"""
        assertEquals(LiveAsrUpdate.Text("Open the text. Send a message to three.", ""), p.read(final))
        assertEquals(LiveAsrUpdate.Ended("Open the text. Send a message to three."), p.read("""{"event": "stopped"}"""))
    }

    // When a sentence is long and the sentence has not been cut, the server only interprets the last 15 seconds: the words moved out of the window remain in the preview and are not deleted; how to access PartialStitchTest
    @Test fun textThatSlidesOutOfThePartialWindowIsKept() {
        val p = FunAsrProtocol()
        fun partial(text: String, start: Long, duration: Long) =
            p.read("""{"sentences": [], "partial": "$text", "partial_start_ms": $start, "duration_ms": $duration, "is_final": false}""")
        assertEquals(LiveAsrUpdate.Text("", "Today we talk about voice recognition, first we need to open the settings."), partial("Today we talk about voice recognition, first we need to open the settings.", 0, 15000))
        // Window moved: new one starts with "we"; overlapping the beginnings follow what already appears, and change to the same place
        assertEquals(
            LiveAsrUpdate.Text("We'll talk about the voice today", "Other Organiser"),
            partial("Let's talk about voice recognition. First we need to open the settings, then we need to get to the right", 1000, 16000),
        )
        assertEquals(
            LiveAsrUpdate.Text("Today we're talking about voice recognition", "First you need to open the settings page, then you need to find them"),
            partial("Talk about voice recognition. First you need to open the settings page and then find", 2000, 17000),
        )
        // The window was unscrew and the same cut was unsolved: the one that stayed, the other followed the new one
        assertEquals(
            LiveAsrUpdate.Text("Today we're talking about voice recognition", "First you need to open the settings page and then find the model"),
            partial("Talk about voice recognition, first you need to open the settings, then you need to find the model", 2000, 17500),
        )
        // The whole paragraph is to be used to replace the text left by sentences:, with only the service sentence; the next paragraph is to be used from the beginning and not aligned with the previous paragraph
        val whole = "Today we talk about voice recognition, first we need to open the settings and then we need to find the models."
        assertEquals(
            LiveAsrUpdate.Text(whole, ""),
            p.read("""{"sentences": [{"text": "$whole", "start": 0, "end": 17800}], "partial": "", "partial_start_ms": 18000, "duration_ms": 18500, "is_final": false}"""),
        )
        assertEquals(
            LiveAsrUpdate.Text(whole, "Second paragraph"),
            p.read(""""sentences": ["text": "$whole", "start": 0, "end": 17800"], "partial": "Second paragraph", "partial_start_ms": 19000, "duration_ms": 20000, "is_final": false""""),
        )
    }

    // Untie when you keep the word out: the end result is only a whole resolved sentence from the service, not the one left
    @Test fun finalIgnoresCarriedText() {
        val p = FunAsrProtocol()
        p.read(""""sentences": [ Chuckles ], "partial": "Today we'll talk about it," "partial_start_ms": "0", "duration_ms": 15000, "is_final": false}""")
        assertEquals(
            LiveAsrUpdate.Text("Today", "Let's talk about the voice"),
            p.read(""""sentences": [ Chuckles ], "partial": "We're talking to you," "partial_start_ms": "1000," "duration_ms": 16000, "is_final": false}"""),
        )
        assertEquals(
            LiveAsrUpdate.Text("Today we're talking about voice recognition.", ""),
            p.read(""""sentences": ["text": "Today we talk about voice recognition.", "start": 0, "end": 16500": "partial": "partial_start_ms": "0", "duration_ms": 16500, "is_final": true""""),
        )
        assertEquals(LiveAsrUpdate.Ended("Today we're talking about voice recognition."), p.read("""{"event": "stopped"}"""))
    }

    // The window moved, but this one was empty
    @Test fun emptyPartialKeepsCarriedText() {
        val p = FunAsrProtocol()
        p.read(""""sentences": [ Chuckles ], "partial": "Today we'll talk about it," "partial_start_ms": "0", "duration_ms": 15000, "is_final": false}""")
        p.read(""""sentences": [ Chuckles ], "partial": "We're talking to you," "partial_start_ms": "1000," "duration_ms": 16000, "is_final": false}""")
        assertEquals(
            LiveAsrUpdate.Text("Today", ""),
            p.read("""{"sentences": [], "partial": "", "partial_start_ms": 16500, "duration_ms": 16500, "is_final": false}"""),
        )
    }

    // Real service response to a 40-span-span-span-span (phone recording): Before the service end, every preview drops the mark and starts with the final result --
    // No words re-created at the seams, no words solved at the beginning of the window; only service-end sentences after finalization and end result
    @Test fun recordedLongUtterancePreviewNeverStraysFromTheFinalText() {
        val lines = FunAsrProtocolTest::class.java.getResource("/voice/funasr-long-utterance.jsonl")!!.readText().trim().lines()
        fun letters(text: String) = text.filter(Char::isLetterOrDigit).lowercase()
        val final = (FunAsrProtocol().read(lines.last()) as LiveAsrUpdate.Text).stable
        val p = FunAsrProtocol()
        var stitched = 0
        for (line in lines.dropLast(1)) {
            val locked = "\"sentences\": []" !in line
            val text = p.read(line) as LiveAsrUpdate.Text
            if (locked) { assertTrue(text.stable, final.startsWith(text.stable.take(20))); continue }
            if (text.stable.isEmpty()) continue
            stitched++
            assertTrue("${text.stable}|${text.tail}", letters(final).startsWith(letters(text.stable + text.tail)))
        }
        assertEquals(18, stitched)
        assertEquals(LiveAsrUpdate.Text(final, ""), p.read(lines.last()))
        assertEquals(LiveAsrUpdate.Ended(final), p.read("""{"event": "stopped"}"""))
    }

    // Setup page "Show notes" opens this document in the repository: moved documents to change together
    @Test fun deployGuidePointsAtADocInThisRepo() {
        val path = FunAsrProtocol.DEPLOY_GUIDE.substringAfter("/blob/main/", "")
        assertTrue(path, path.isNotEmpty() && java.io.File("..", path).isFile)
    }

    // When no audio (or too short) is sent, the service does not give the final result. Go straight back to stopped: and do not hear it
    @Test fun stoppedWithoutFinalIsEmpty() {
        assertEquals(LiveAsrUpdate.Ended(""), FunAsrProtocol().read("""{"event": "stopped"}"""))
    }

    @Test fun acknowledgementsDoNotChangeText() {
        val p = FunAsrProtocol()
        assertEquals(LiveAsrUpdate.None, p.read("""{"event": "hotwords_set", "hotwords": ["ULTRON-PRO"]}"""))
        assertEquals(LiveAsrUpdate.None, p.read(""""event": "language_set", "language": "Chinese""""))
    }

    @Test fun latinSentencesAreJoinedWithASpace() {
        val p = FunAsrProtocol()
        val update = p.read("""{"sentences": [{"text": "Open WeChat"}, {"text": "and send a message"}], "partial": "", "is_final": true}""")
        assertEquals(LiveAsrUpdate.Text("Open WeChat and send a message", ""), update)
    }

    @Test fun addressesAreNormalized() {
        assertEquals("ws://192.168.1.10:10095", FunAsrProtocol.normalize("192.168.1.10"))
        assertEquals("ws://192.168.1.10:10095", FunAsrProtocol.normalize(" 192.168.1.10:10095 "))
        assertEquals("ws://asr.lan", FunAsrProtocol.normalize("ws://asr.lan/"))
        assertEquals("ws://asr.lan:8080/asr", FunAsrProtocol.normalize("http://asr.lan:8080/asr/"))
        assertEquals("wss://asr.example.com/ws?room=1", FunAsrProtocol.normalize("https://asr.example.com/ws?room=1"))
        assertEquals("ws://[fd00::5]:10095", FunAsrProtocol.normalize("ws://[fd00::5]:10095"))
        // We'll fix it again
        for (url in listOf("ws://192.168.1.10:10095", "wss://asr.example.com/ws?room=1", "ws://[fd00::5]:10095")) {
            assertEquals(url, FunAsrProtocol.normalize(url))
        }
    }

    @Test fun badAddressesAreRejected() {
        for (bad in listOf("", "  ", "ftp://host", "ws://", "ws://user:pass@host:10095", "two words", "ws://host:port")) {
            assertNull(bad, FunAsrProtocol.normalize(bad))
        }
    }

    @Test fun hostOfDropsPathAndQuery() {
        assertEquals("192.168.1.10:10095", FunAsrProtocol.hostOf("ws://192.168.1.10:10095"))
        assertEquals("asr.example.com", FunAsrProtocol.hostOf("wss://asr.example.com/ws?token=x"))
    }
}
