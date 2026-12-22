package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.ResFileTexts
import com.wangzan101.ultronpro.i18n.UiText
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CallMsgTest {
    private val folders = listOf(
        "values" to "en", "values-zh" to "zh", "values-b+zh+Hant" to "zh-Hant", "values-ja" to "ja", "values-ko" to "ko",
        "values-es" to "es", "values-pt" to "pt", "values-ru" to "ru", "values-ar" to "ar", "values-fa" to "fa",
        "values-tr" to "tr", "values-in" to "in", "values-vi" to "vi",
    )
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }

    private fun <T> withTexts(folder: String, tag: String, block: (ResFileTexts) -> T): T {
        val previous = UiText.source
        val texts = ResFileTexts(folder, Locale.forLanguageTag(tag))
        UiText.source = texts
        try { return block(texts) } finally { UiText.source = previous }
    }

    @Test fun everyCodeHasItsOwnTextWithItsArgumentsInEveryLanguage() {
        folders.forEach { (folder, tag) ->
            withTexts(folder, tag) { texts ->
                CallMsg.entries.forEach { msg ->
                    val name = names.getValue(msg.res)
                    assertTrue("$folder lacks $name", texts.strings.containsKey(name))
                    val args = Regex("""%(\d+)\$""").findAll(msg.zh).map { "ArgQ${it.groupValues[1]}" }.distinct().toList()
                    val shown = CallText(msg, args.map(CallText::raw)).display()
                    assertTrue("$folder $msg", shown.isNotBlank())
                    assertFalse("$folder $msg: $shown", Regex("""%\d*\$?[sd]""").containsMatchIn(shown))
                    args.forEach { assertTrue("$folder $msg lacks $it: $shown", shown.contains(it)) }
                }
            }
        }
    }

    @Test fun recordsKeepTheCodeAndShowInTheCurrentLanguage() {
        val text = CallMsg.AUDIO_RESTORE_UNCONFIRMED(CallMsg.USER_HANGUP())
        val record = CallRecord("id", null, CallDirection.OUTGOING, 1, 2, text.model, emptyList(), resultText = text)
        val decoded = Json.decodeFromString<CallRecord>(Json.encodeToString(record))
        assertEquals(text, decoded.resultText)
        val english = withTexts("values", "en") { decoded.resultDisplay() }
        val japanese = withTexts("values-ja", "ja") { decoded.resultDisplay() }
        assertTrue(english, english.contains("Hung up by you"))
        assertFalse(english.contains("User Hangup"))
        assertTrue(japanese != english && japanese.isNotBlank())
    }

    @Test fun oldRecordsStillDisplay() {
        val known = CallRecord("id", null, CallDirection.INCOMING, 1, 2, "The other one's out of line. The call is over", emptyList())
        val unknown = CallRecord("id", null, CallDirection.INCOMING, 1, 2, "An old saying without code", emptyList())
        assertNull(known.resultText)
        withTexts("values", "en") {
            assertEquals("Line busy · call ended", known.resultDisplay())
            assertEquals("An old saying without code", unknown.resultDisplay())
        }
        // Every code without parameters, it's recognized in the original Chinese
        CallMsg.entries.filter { '%' !in it.zh }.forEach {
            assertEquals(it.zh, CallText.legacy(it.zh).code?.zh)
        }
    }

    @Test fun modelTextStaysChineseAndFillsArguments() {
        assertEquals("The other one's out of line. The call is over", CallMsg.BUSY().model)
        val dtmf = CallMsg.READBACK_MISMATCH("12")
        assertTrue(dtmf.model.contains("12"))
        assertEquals(dtmf.model, CallInvalid(dtmf).message)
        assertEquals(dtmf, CallInvalid(dtmf).callText())
        assertEquals(CallText.raw("x"), IllegalStateException("x").callText())
    }
}
