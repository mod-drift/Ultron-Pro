package com.wangzan101.ultronpro.settings.ui

import androidx.annotation.StringRes
import java.text.Normalizer

/** Search for the model subpage to jump to. */
enum class SettingsModelRoute { Usage, Speech, Voice, CallMode, VoiceServices, Image, Video }

/** Where to go after opening search results: a subpage in Settings (optionally to a specific item on the page), or open pages and pop-ups outside Settings. */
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

/** An entrance that only appears when a certain ability or switch is present; Corresponding one-to-one to the display conditions for the corresponding row in the settings. */
internal enum class SettingsRequirement {
    /** The system version is sufficient for built-in assistants ("Recovery and Repair" and "Compatibility Self-Check"). */
    Recovery,
    /** This phone supports file and computing environments. */
    Sandbox,
    /** External MCP server setup has been connected. */
    McpServers,
    /** Su on the phone. */
    Root,
    /** Developer options available only in the debug and performance test versions. */
    Developer,
    /** "Set Personal Assistant as Home Screen" was open. */
    Personas,
    /** The memory page and skills page have been connected. */
    Memory,
    /** Subpage routing under the model has been integrated. */
    ModelSubPages,
}

/**
 * A search entry: a stable [id], a clicked [[destination], a title and its location (group name, parent page) string resources,
 * and auxiliary matching synonym option resources ([aliases]). Only the resource number is stored; characters are selected according to the current interface language when displayed and matched, so no need to rebuild when changing languages.
 */
internal data class SettingsSearchEntry(
    val id: String,
    val destination: SettingsDestination,
    @StringRes val title: Int,
    val path: List<Int> = emptyList(),
    val requires: SettingsRequirement? = null,
    val aliases: List<Int> = emptyList(),
)

/** An entry in the current language looks like: [path] is a row connected from the parent page (the homepage does not include group names, and the homepage page has no path). */
internal data class SettingsSearchItem(
    val entry: SettingsSearchEntry,
    val title: String,
    val path: String,
    val aliases: List<String> = emptyList(),
)

/** A hit: the range in the title and position that should be highlighted (subscript points to the original text). */
internal data class SettingsSearchHit(
    val item: SettingsSearchItem,
    val titleMatches: List<IntRange>,
    val pathMatches: List<IntRange>,
)

/**
 * Matching and sorting: Queries are cut into words by space, each appearing in the title, position, or synonym.
 * Sort by where each word is placed: at the beginning of the title, at the beginning of a word in the title, in the middle, only in position, only in synonyms, and so on;
 * The shorter title in the same time-sharing is listed first, followed by the order of registration.
 * Before comparison, remove the diacritics from the uppercase and lowercase letters and Latin letters (which can be found without tone in Vietnamese, Turkish, and Spanish-Portuguese), and compare other scripts as is.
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

    /** [words] Wherever [[text] appears, overlapping or joining into a segment. */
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

    /** Fold letters into lowercase letters and remove Latin letter diacritics; The length remains unchanged, and the hit subscript can be used directly in the original text. */
    fun fold(text: String): String = buildString(text.length) { for (c in text) append(foldChar(c)) }

    private fun foldChar(c: Char): Char {
        if (c == '\u0111' || c == '\u0110') return 'd'
        if (c == '\u0131') return 'i'
        val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
        val stripped = if (base.length > 1 && base[0].code < LATIN_END && base.drop(1).all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) base[0] else c
        return stripped.lowercaseChar()
    }

    private const val LATIN_END = 0x0250
    private val WHITESPACE = Regex("\\s+")
}
