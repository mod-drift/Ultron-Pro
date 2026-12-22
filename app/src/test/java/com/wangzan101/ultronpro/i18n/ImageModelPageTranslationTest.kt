package com.wangzan101.ultronpro.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The text of the Photo Model page (`role_image*`, `image_*`, `tool_image*`, `tool_share_image`) is translated in every language other than English:
 * When the number of entries and placeholders are correct, but the content is in the original English text, [StringResourcesTest] cannot find out that the entire page of the 9 language directories has been left in English.
 * Entries with inherently the same spelling in each language are listed in [sameSpelling].
 */
class ImageModelPageTranslationTest {
    /** The entries that you want to turn on the image model page (and the video page shared by "Can’t succeed with /" and the subheading "Additional service provider" are also in it). */
    private val names = setOf(
        "role_image", "image_hint", "image_none", "image_none_sub", "image_service_delete",
        "image_try", "image_trying", "image_test_failed", "image_none_connected",
        "media_test_ok", "media_test_failed", "media_add_provider_sub",
        "tool_image_generate", "tool_image_edit", "tool_image_save", "tool_share_image",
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

    /** Entry name to language folder that can be spelled the same as English. */
    private val sameSpelling = mapOf<String, Set<String>>()

    private val en = ResFileTexts.english

    @Test
    fun imageModelPageTextsAreTranslatedEverywhere() {
        assertTrue(names.all { it in en.strings })
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> folder !in sameSpelling.getOrElse(name) { emptySet() } && texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
