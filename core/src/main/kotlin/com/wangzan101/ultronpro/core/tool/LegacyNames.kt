package com.wangzan101.ultronpro.core.tool

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The tool name before the name change → the current name, generated from the registered tool according to the rules (no handwritten comparison table):
 * The name of the tool is `<Capacity>_<Other>`;The verbs on several screens used to be a name without a prefix.(`tap`),Now one screen for each.;
 * There is only one screen, the previous name is the old prefix of the capability in [formerPrefix] plus the rest (the mobile phone has no prefix, `launch_app`; the web page is `browser_`);
 * The rest of the parts are also changed and written in [renamed] (current name → previous name);
 * [retired] is the old name that has been removed and has no replacement tool (old name → what to do now), rewritten into that sentence.
 * [moved] does not follow the above rules and the entire name is changed (old name → current name; one is divided into several).
 *
 * Only used to read old things: saved experience routes, display of running records, personal skills and practices of loading context, and prompts when the model calls the old name.
 * Tools calling the old name will not be quietly replaced with the new name for execution.
 */
class LegacyNames(
    private val index: ToolIndex,
    formerPrefix: Map<String, String>,
    renamed: Map<String, String> = emptyMap(),
    private val retired: Map<String, String> = emptyMap(),
    moved: Map<String, List<String>> = emptyMap(),
) {
    private val table: Map<String, List<String>>

    init {
        val infos = index.names.mapNotNull { index[it] }
        val out = LinkedHashMap<String, MutableList<String>>()
        for (t in infos) {
            // The new cell phone command does not have a prefixed historical name.
            if (t.verb in setOf(Verb.Query, Verb.Collect, Verb.PhoneRun, Verb.PhoneFind, Verb.PhoneExtract,
                    Verb.PhoneDialog, Verb.PhoneEvent, Verb.PhoneGesture, Verb.PhoneCommand)) continue
            val cap = t.capability ?: continue
            val prefix = formerPrefix[cap] ?: continue
            if (!t.name.startsWith("${cap}_")) continue
            val rest = t.name.removePrefix("${cap}_")
            // The other screens have the same verb, the same rest: a common name without prefixes
            val shared = infos.any { o -> o !== t && o.capability != cap && o.capability in formerPrefix && o.verb == t.verb && o.name == "${o.capability}_$rest" }
            val old = renamed[t.name] ?: if (shared) rest else prefix + rest
            if (old != t.name && old !in index.names) out.getOrPut(old) { mutableListOf() } += t.name
        }
        for ((old, news) in moved) news.filter { it in index.names }.takeIf { it.isNotEmpty() }?.let { out.getOrPut(old) { mutableListOf() } += it }
        table = out
    }

    /** The current name corresponding to the old name (how many verbs are available on several screens); the old name is not empty. */
    fun replacements(old: String): List<String> =
        table[old].orEmpty()

    /**
     * The new name that should be prompted when the model calls the old name [old]: one is split into knowledge and skills. Select the corresponding one according to the kind in the parameter (or the `kind:` prefix of the name).
     * Give both if you can’t tell.
     */
    fun replacements(old: String, args: JsonObject): List<String> {
        val all = replacements(old)
        if (all.size < 2) return all
        val kind = args.text("kind") ?: args.text("name")?.substringBefore(':', "")
        val verbs = when (kind) {
            "app", "site" -> setOf(Verb.KnowledgeSearch, Verb.KnowledgeRead)
            "skill", "personal" -> setOf(Verb.SkillSearch, Verb.SkillRead)
            else -> return all
        }
        return all.filter { index.verb(it) in verbs }.ifEmpty { all }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** What to do now with the old name that has been removed and has no replacement tool; not this old name is null. */
    fun retiredAs(old: String): String? = retired[old]

    /** Old names registered one by one. */
    val names: Set<String> get() = table.keys

    /** The new name of the old name in [accept] (for example, only the one that can be recorded in the route); if it is not the old name, or there is no suitable one, it is null. */
    fun resolve(old: String, accept: (String) -> Boolean = { true }): String? = replacements(old).firstOrNull(accept)

    /**
     * The old tool names mentioned in the text are replaced with the current ones: the old underlined names (`launch_app`, `browser_navigate`) are replaced everywhere;
     * It's in English.(`tap`、`back`)Only in the inverted quotation. Several screens are written in "`phone_tap` / `web_tap`」。
     */
    fun rewrite(text: String): String = renamedIn(retiredIn(text))

    /**
     * The old name that was removed was replaced by the one that was now used, along with the action "calling / 1KT" in front: the counter-quotation is changed everywhere
     * No inverted quotations.(It could be an English word.)Only change where it's a toolname.:Stay close to Call / call"And behind it,,Or in Chinese.
     */
    private fun retiredIn(text: String): String {
        var out = text
        for ((old, instead) in retired) {
            val name = Regex.escape(old)
            out = Regex("(?((((((?i:call) \\K2KT+| calling \\sK5KT)) ? `$name`").replace(out, instead)
            out = Regex("(?:(?i:call)\\s+|Call\\s*)(?<![A-Za-z0-9_])$name(?![A-Za-z0-9_])").replace(out, instead)
            out = Regex("(?<=[\\u4e00-\\u9fff])\\s*$name(?![A-Za-z0-9_])|(?<![A-Za-z0-9_])$name\\s*(?=[\\u4e00-\\u9fff])").replace(out) { " $instead " }
        }
        return out
    }

    private fun renamedIn(text: String): String {
        if (table.isEmpty()) return text
        fun joined(news: List<String>, tick: Boolean): String {
            fun t(s: String) = if (tick) "`$s`" else s
            return news.joinToString(" / ") { t(it) }
        }
        val ticked = TICKED.replace(text) { m -> replacements(m.groupValues[1]).takeIf { it.isNotEmpty() }?.let { joined(it, true) } ?: m.value }
        return WORD.replace(ticked) { m ->
            val w = m.value
            if ('_' !in w) w else replacements(w).takeIf { it.isNotEmpty() }?.let { joined(it, false) } ?: w
        }
    }

    private companion object {
        val TICKED = Regex("`([a-z][a-z0-9_]*)`")
        val WORD = Regex("(?<![A-Za-z0-9_`])[a-z][a-z0-9]*(?:_[a-z0-9]+)+(?![A-Za-z0-9_`])")
    }
}
