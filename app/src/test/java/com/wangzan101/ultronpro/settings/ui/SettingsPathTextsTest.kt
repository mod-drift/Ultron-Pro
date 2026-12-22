package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.ResFileTexts
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * If the "Settings of the Zoan..." in the interface text is a real path in the setting: each section is the page name in the language, and the text is the one that you can use to use
 * The order is consistent with the registered position of [SettingsSearchIndex] (the group name on the homepage does not count as a layer and is not written).
 * If the settings change the grouping or the name but the prompt text does not keep up, it will fail here. Check in 15 languages.
 */
class SettingsPathTextsTest {
    @Test
    fun settingsPathsInUiTextsLeadToRealPages() {
        val problems = mutableListOf<String>()
        for ((folder, locale) in LANGUAGES) {
            val texts = ResFileTexts(folder, locale)
            val label = { id: Int -> texts.string(id, emptyArray()) }
            val pageTitles = SettingsSearchIndex.entries.map { it.title }.toSet()
            // Page name for each entry from the set-up of the first page point (group names are not pages, skipping)
            val routes = SettingsSearchIndex.entries.map { e -> (e.path.filter { it in pageTitles } + e.title).map(label) }.toSet()
            val known = routes.flatten().toSet().sortedByDescending { it.length }
            val root = label(R.string.settings_title) + SEP
            val spaced = folder !in GLUED_LANGUAGES
            for ((name, text) in texts.strings) {
                if (name in SYSTEM_SETTINGS_PATHS) continue
                var start = text.indexOf(root)
                while (start >= 0) {
                    var pos = start + root.length
                    val segments = mutableListOf<String>()
                    var problem: String? = null
                    while (true) {
                        if (text.startsWith("%", pos)) { segments.clear(); break } // The name is filled in by code, not here
                        val hit = known.firstOrNull { text.startsWith(it, pos) }
                        if (hit == null) { problem = "${text.substring(pos).take(20)} is not a page name in the settings"; break }
                        segments += hit
                        pos += hit.length
                        if (text.startsWith(SEP, pos)) pos += SEP.length else break
                    }
                    if (problem == null && spaced && pos < text.length && text[pos].isLetterOrDigit()) {
                        problem = "\"${segments.last()}${text.substring(pos).takeWhile { it.isLetterOrDigit() }}\" is not the page name in the settings"
                    }
                    if (problem == null && segments.isNotEmpty() && segments !in routes) {
                        problem = "${segments.joinToString(SEP)} is not the path in the settings"
                    }
                    if (problem != null) problems += "$folder/$name: $problem"
                    start = text.indexOf(root, pos)
                }
            }
        }
        assertTrue("The settings path and settings in the prompt text are not consistent: \n" + problems.joinToString("\n"), problems.isEmpty())
    }

    private companion object {
        const val SEP = " › "

        /** These are the paths in the Andreau System Settings, not the ULTRON-PRO settings. */
        val SYSTEM_SETTINGS_PATHS = setOf("notif_footer", "heads_up_path", "phone_step_dev_body", "phone_trouble_dev")

        /** Languages that can be followed by words immediately after the page name: Chinese and Japanese do not have spaces between words, Korean and Turkish put particles/suffixes directly after the name. */
        val GLUED_LANGUAGES = setOf("values-zh", "values-b+zh+Hant", "values-ja", "values-ko", "values-tr")

        val LANGUAGES = listOf(
            "values" to Locale.ENGLISH,
            "values-zh" to Locale.SIMPLIFIED_CHINESE,
            "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
            "values-ja" to Locale.JAPANESE,
            "values-ko" to Locale.KOREAN,
            "values-es" to Locale("es"),
            "values-pt" to Locale("pt"),
            "values-ru" to Locale("ru"),
            "values-tr" to Locale("tr"),
            "values-vi" to Locale("vi"),
            "values-in" to Locale("in"),
            "values-ar" to Locale("ar"),
            "values-fa" to Locale("fa"),
            "values-ug" to Locale("ug"),
            "values-b+ug+Latn" to Locale.forLanguageTag("ug-Latn"),
        )
    }
}
