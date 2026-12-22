package com.wangzan101.ultronpro.chat.ui

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Empty dialogue case library (`assets/chat/empty_ideas.json`): A list of facades that I have chosen. The more, the better. One set for each interface language:
 * The Chinese interface uses the set of the domestic app (simplified and traditional writing), Uyghur also uses the set of the domestic app, and other languages use the set of the overseas app, and the text is in that language.
 * Each package name bound to a specific App will only be displayed after it is installed on the phone. Rules for choosing: It can be seen in one sentence that I am entering the app for you to do things, and one line can be accommodated.
 * There is no need to collect gold coins and sign in; the scenes (eating, drinking, shopping, traveling...) are separated, and empty dialogues are made up of three different scenes each time.
 */
internal object IdeaLibrary {
    private const val ASSET_PATH = "chat/empty_ideas.json"

    /** A case: scene (eating, drinking, shopping..., used to stagger similar categories and select icons), the name of the package that can receive it (take the first installed one in order), and this sentence. */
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

    /** Interface language → (which set to use, which text to use). Chinese looks at the writing system or distinguishes between simplified and traditional; the old way of writing Indonesian is in when id. */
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
