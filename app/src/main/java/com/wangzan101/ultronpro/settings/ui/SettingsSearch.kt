package com.wangzan101.ultronpro.settings.ui

import androidx.annotation.StringRes
import java.text.Normalizer

/** Search the model subpage to jump to. */
enum class SettingsModelRoute { Usage, Speech, Voice, CallMode, VoiceServices, Image, Video }

/** Where to go after clicking on the search results: a subpage in the settings (optional to locate an item within the page), or a page and pop-up window opened outside the settings. */
internal sealed interface SettingsDestination {
    data class Page(val page: SettingsPage, val item: String? = null) : SettingsDestination
    data object Models : SettingsDestination
    data class ModelRoute(val route: SettingsModelRoute) : SettingsDestination
    data object Plans : SettingsDestination
    data object Files : SettingsDestination
    data object MiniApps : SettingsDestination
    data object Personas : SettingsDestination
    data object Memory : SettingsDestination
    data object Skills : SettingsDestination
    data object Proxy : SettingsDestination
    data object About : SettingsDestination
}

/** An entrance that only appears when a certain ability or switch is on; corresponds to the display condition of the corresponding row in the settings. */
internal enum class SettingsRequirement {
    /** The system version is enough for the built-in assistant (Recovery and Restoration, "Compatibility Self-check"). */
    Recovery,
    /** This phone supports file and computing environments. */
    Sandbox,
    /** External MCP server settings picked up. */
    McpServers,
    /** There is su on the phone. */
    Root,
    /** Developer options only available for debug version and performance test version. */
    Developer,
    /** The "Personal Assistant is the First Screen" is open. */
    Personas,
    /** The memory page and skill page are connected. */
    Memory,
    /** Accesses the subpage routing under the model. */
    ModelSubPages,
}

/**
 * A search item: stable [id], clicked [destination], title and string resource of its location (group name, parent page),
 * and synonymous option resources ([aliases]) for auxiliary matching. Only the resource number is saved, and the words are fetched according to the current interface language when they are displayed and matched. There is no need to rebuild when changing languages.
 */
internal data class SettingsSearchEntry(
    val id: String,
    val destination: SettingsDestination,
    @StringRes val title: Int,
    val path: List<Int> = emptyList(),
    val requires: SettingsRequirement? = null,
    val aliases: List<Int> = emptyList(),
)

/** What an entry looks like after changing to the current language: [path] is a line connected to the upper-level pages (the group name is not written on the home page, and there is no path on the line on the home page). */
internal data class SettingsSearchItem(
    val entry: SettingsSearchEntry,
    val title: String,
    val path: String,
    val aliases: List<String> = emptyList(),
)

/** A hit: the interval to be highlighted in the title and position (the subscript points to the original text). */
internal data class SettingsSearchHit(
    val item: SettingsSearchItem,
    val titleMatches: List<IntRange>,
    val pathMatches: List<IntRange>,
)

/**
 * Matching and sorting: The query is divided into words by blanks, and each word must appear in the title, position or synonyms.
 * Sort to see where each word falls: at the beginning of the title, at the beginning of a word in the title, in the middle of the title, only in position, only in synonyms, and so on;
 * At the same time, the shortest title comes first, and then follow the registration order.
 * Remove the additional symbols on uppercase and lowercase letters and Latin letters before comparison (you can also find them in Vietnamese, Turkish, and Spanish-Portuguese without tones), and compare other texts as they are.
 */
internal object SettingsSearch {
    fun search(items: List<SettingsSearchItem>, query: String): List<SettingsSearchHit> {
        val words = fold(query).split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return items.mapNotNull { item -> score(item, words) }
            .sortedWith(compareBy<Pair<SettingsSearchHit, Int>> { it.second }.thenBy { it.first.item.title.length })
            .map { it.first }
    }

    private fun score(item: SettingsSearchItem, words: List<String>): Pair<SettingsSearchHit, Int>? {
        val title = fold(item.title)
        val path = fold(item.path)
        val aliases = item.aliases.map(::fold)
        var total = 0
        for (w in words) {
            val at = title.indexOf(w)
            total += when {
                at == 0 -> 0
                at > 0 && wordStartIn(title, w) -> 1
                at > 0 -> 2
                path.contains(w) -> 3
                aliases.any { it.contains(w) } -> 4
                else -> return null
            }
        }
        return SettingsSearchHit(item, ranges(title, words), ranges(path, words)) to total
    }

    private fun wordStartIn(text: String, word: String): Boolean {
        var at = text.indexOf(word)
        while (at >= 0) {
            if (at == 0 || !text[at - 1].isLetterOrDigit()) return true
            at = text.indexOf(word, at + 1)
        }
        return false
    }

    /** Every occurrence of [words] in [text], overlapping or connected, is merged into a paragraph. */
    private fun ranges(text: String, words: List<String>): List<IntRange> {
        val found = buildList {
            for (w in words) {
                var at = text.indexOf(w)
                while (at >= 0) {
                    add(at until at + w.length)
                    at = text.indexOf(w, at + 1)
                }
            }
        }.sortedBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (r in found) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        return merged
    }

    /** Fold word by word into lowercase and remove the additional symbols of Latin letters; the length remains unchanged, and the hit subscript can be used directly on the original text. */
    fun fold(text: String): String = buildString(text.length) { for (c in text) append(foldChar(c)) }

    private fun foldChar(c: Char): Char {
        if (c == 'đ' || c == 'Đ') return 'd'
        if (c == 'ı') return 'i'
        val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
        val stripped = if (base.length > 1 && base[0].code < LATIN_END && base.drop(1).all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) base[0] else c
        return stripped.lowercaseChar()
    }

    private const val LATIN_END = 0x0250
    private val WHITESPACE = Regex("\\s+")
}
