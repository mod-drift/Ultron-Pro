package com.wangzan101.ultronpro.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The text of the "Reading" page (`role_voice_what`, `voice_*`) and the speech, audio and video (`tool_speak`, `tool_audio_*`, `tool_share_audio`) is a new feature of the blog
 * There must be a translation in every non-English language: when the number of entries and placeholders are correct, but the content is the original English text, [StringResourcesTest] cannot be found,
 * The 9 language directories have been kept in English throughout the pages. Toolnames also appear in the list of models tools, not just in the settings.
 */
class ReadAloudPageTranslationTest {
    /** The items to be read aloud; the common abbreviation `voice_protocol` (API) and the product names `voice_protocol_openai` and `voice_protocol_gemini` are not among them. */
    private val names = setOf(
        "role_voice_what", "voice_enable", "voice_enable_note", "voice_name", "voice_speed", "voice_auto_read",
        "voice_speak_tool", "voice_speak_tool_note", "voice_test", "voice_testing", "voice_test_ok", "voice_test_failed",
        "voice_footer", "voice_playing", "voice_loading", "voice_play_failed", "read_aloud_hint", "read_aloud_off_note",
        "read_aloud_when", "voice_system_tts", "voice_try_reading", "tool_speak", "tool_audio_generate", "tool_audio_save", "tool_share_audio",
        "tool_audio_transcribe",
    )

    private val others = listOf(
        "values-zh" to Locale.SIMPLIFIED_CHINESE,
        "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
        "values-ja" to Locale.JAPANESE,
        "values-ko" to Locale.KOREAN,
        "values-es" to Locale.forLanguageTag("es"),
        "values-pt" to Locale.forLanguageTag("pt"),
        "values-ru" to Locale.forLanguageTag("ru"),
        "values-tr" to Locale.forLanguageTag("tr"),
        "values-ar" to Locale.forLanguageTag("ar"),
        "values-fa" to Locale.forLanguageTag("fa"),
        // Indonesian resource folders follow the old Andre's language code in
        "values-in" to Locale.forLanguageTag("id"),
        "values-vi" to Locale.forLanguageTag("vi"),
    )

    private val en = ResFileTexts.english

    @Test
    fun readAloudPageTextsAreTranslatedEverywhere() {
        assertTrue(names.all { it in en.strings })
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> texts.strings[name] == en.strings[name] }.map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
