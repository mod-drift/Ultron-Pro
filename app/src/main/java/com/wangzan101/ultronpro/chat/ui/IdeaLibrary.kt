package com.wangzan101.ultronpro.chat.ui

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Case library of empty dialogues (`assets/chat/empty_ideas.json`): a carefully selected list of storefronts; more is not always better. Each is based on the interface language:
 * The Chinese interface uses the same set as the domestic app (both Simplified and Traditional forms), Uyghur uses the same set from the domestic app, and other languages use the same set as the overseas app, with the text in that language.
 * Each package name is linked to a specific app, and only shows up when installed on the phone. Rules for picking: One sentence clearly shows they're helping you get things done in the app, can put down a line,
 * No gold coin check-in or similar items; Scenarios (Dining and Drinking, Shopping, Travel......) Separate and empty dialogues to complete three different scenes each time.
 */
internal object IdeaLibrary {
    private const val ASSET_PATH = "chat/empty_ideas.json"

    /** A case: scenario (food, drink, shopping...... used to separate similar items and pick icons), the package name that can be used (pick the first one installed in order), and this message. */
    data class Entry(val scene: String, val packages: List<String>, val text: String)

    @Volatile private var cached: JSONObject? = null

    private fun root(context: Context): JSONObject =
        cached ?: JSONObject(context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) }).also { cached = it }

    fun load(context: Context, locale: Locale): List<Entry> = runCatching {
        val root = root(context)
        val (set, key) = setFor(locale)
        val list = root.getJSONArray(set)
        (0 until list.length()).mapNotNull { i ->
            val e = list.getJSONObject(i)
            val texts = e.getJSONObject("text")
            val text = texts.optString(key).ifEmpty { texts.optString(if (set == "zh") "zh-Hans" else "en") }
            val pkgs = e.getJSONArray("packages").let { a -> (0 until a.length()).map(a::getString) }
            text.takeIf { it.isNotEmpty() }?.let { Entry(e.getString("scene"), pkgs, it) }
        }
    }.getOrDefault(emptyList())

    /** Interface language → (choose which set to use). Chinese is based on the writing system or the division of simplified and traditional characters; The old Indonesian spelling is in when id. */
    internal fun setFor(locale: Locale): Pair<String, String> {
        val lang = locale.language.let { if (it == "in") "id" else it }
        if (lang == "zh") {
            val hant = locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
            return "zh" to (if (hant) "zh-Hant" else "zh-Hans")
        }
        if (lang == "ug") return "zh" to (if (locale.script == "Latn") "ug-Latn" else "ug")
        return "intl" to lang
    }
}
