package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.takeWhole

/**
 * When a user asks ULTRON-PRO on the page they are looking at in the ULTRON-PRO browser, how to write this sentence: the first paragraph explains which page it is (fixed English, the model is easy to understand at a glance;
 * On chat pages and cards, recognize this paragraph), leave a blank line and show what the user said this time (as is). For example
 * ```
 * [Web page I'm viewing in ULTRON-PRO's browser. It is attached to this task as your current web tab.]
 * Title: Noise-Cancelling Headphones - Search Results
 * URL: https://shop.example.com/s?k=Noise-cancelling headphones
 * Selected text:
 * | In-ear noise-cancelling headphones B2 Pro
 * [End of page]
 *
 * Pick one within 700 on this page
 * ```
 * This sentence is stored in the dialogue and handed over to the task; this is what the model sees; Bring it when starting from the browser page, and also when inserting a newly selected word in the interstitial.
 * Language prompts, language checks for answers, and memory quotes only recognize the words typed by the user after the explanation ([words]).
 * Selected words are marked with "|" on each line The beginning should be separated from the rest of the instructions; Page titles and selected words will be truncated.
 */
object AttachedPage {
    const val HEADER = "[Web page I'm viewing in ULTRON-PRO's browser. It is attached to this task as your current web tab.]"
    const val END = "[End of page]"
    private const val TITLE = "Title: "
    private const val URL = "URL: "
    private const val SELECTED = "Selected text:"
    private const val SELECTED_LINE = "| "

    /** The page title can be this many words at most. */
    const val MAX_TITLE = 200

    /** The selected characters can be assigned to the model at most; if you have more, cut it off and add "..." at the end. */
    const val MAX_SELECTION = 2000

    /** The website is at most this long (very long trace parameters are not fully included). */
    const val MAX_URL = 1000

    /** The page you're looking at: [selection] is a character selected by the user, not null. */
    data class Page(val url: String, val title: String, val selection: String? = null)

    /** A broken sentence: [page] is that page (not marked as null), [words] is what the user said this time (if not included, it is the original word). */
    data class Parsed(val page: Page?, val words: String)

    /** Explanation first, words after; When words are empty, only explanations remain. */
    fun compose(page: Page, words: String): String {
        val lines = mutableListOf(HEADER)
        oneLine(page.title).takeWhole(MAX_TITLE).takeIf(String::isNotEmpty)?.let { lines += TITLE + it }
        lines += URL + oneLine(page.url).takeWhole(MAX_URL)
        clip(page.selection)?.let { sel ->
            lines += SELECTED
            sel.lines().forEach { lines += SELECTED_LINE + it }
        }
        lines += END
        val block = lines.joinToString("\n")
        val w = words.trim()
        return if (w.isEmpty()) block else "$block\n\n$w"
    }

    fun parse(text: String): Parsed {
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != HEADER) return Parsed(null, text)
        val end = lines.indexOfFirst { it.trim() == END }
        if (end < 0) return Parsed(null, text)
        var title = ""
        var url = ""
        val selected = mutableListOf<String>()
        var inSelection = false
        for (l in lines.subList(1, end)) {
            when {
                inSelection && l.startsWith(SELECTED_LINE.trimEnd()) -> selected += l.removePrefix(SELECTED_LINE.trimEnd()).removePrefix(" ")
                l.startsWith(TITLE) -> title = l.removePrefix(TITLE)
                l.startsWith(URL) -> url = l.removePrefix(URL)
                l.trim() == SELECTED -> inSelection = true
            }
        }
        val selection = selected.joinToString("\n").trim().ifEmpty { null }
        return Parsed(Page(url.trim(), title.trim(), selection), lines.drop(end + 1).joinToString("\n").trim())
    }

    /** After removing the page descriptions; Return the unbeaten ones as they are. */
    fun words(text: String): String = parse(text).words

    /** This sentence is accompanied by a page description. */
    fun has(text: String): Boolean = text.lineSequence().firstOrNull()?.trim() == HEADER

    /** Selected words: remove the leading and trailing spaces, remove the ending spaces for each line, and add "..." when exceeding [MAX_SELECTION] is truncated; Empty is null. The end line of the description will not appear inside. */
    fun clip(selection: String?): String? {
        val t = selection?.lines()?.joinToString("\n") { it.trimEnd() }?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val cut = if (t.length <= MAX_SELECTION) t else t.takeWhole(MAX_SELECTION).trimEnd() + "…"
        return cut.replace(END, "[End]")
    }

    private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
