package com.wangzan101.ultronpro.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The audio cards generated in this round of chat (`chat_audio`, `chat_audio_play`, `chat_audio_stop`) and the stop button of the audio page audition/test in progress
 * The copy (reusing `chat_audio_stop`) must have a translation in every non-English language: when the number of entries and placeholders are correct, but the content is the original English text,
 * [StringResourcesTest] cannot find out that 9 language directories have Audio / Play / Stop. Entries that are inherently identical to the English spelling are listed in [sameSpelling].
 */
class ChatAudioCardTranslationTest {
    private val names = listOf("chat_audio", "chat_audio_play", "chat_audio_stop")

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

    /** Language folder/entry name: The spelling in this language is inherently the same as English (Audio in Spanish, Indonesian). */
    private val sameSpelling = setOf(
        "values-es/chat_audio",
        "values-in/chat_audio",
    )

    private val en = ResFileTexts.english

    @Test
    fun chatAudioCardTextsAreTranslatedEverywhere() {
        assertTrue(names.all { it in en.strings })
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> "$folder/$name" !in sameSpelling && texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
