package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.learn.knowledge.KNOWLEDGE_KINDS
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeIndex
import com.wangzan101.ultronpro.core.learn.knowledge.PERSONAL_KIND
import com.wangzan101.ultronpro.core.learn.knowledge.RECOMMEND_MIN_SCORE
import com.wangzan101.ultronpro.core.learn.knowledge.SKILL_KINDS
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.knowledge.GuideInfo
import com.wangzan101.ultronpro.core.learn.skills.PLUGIN_KIND
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.wangzan101.ultronpro.core.tool.Verb

internal const val SKILL_INDEX_HEADER = "All skills you have, one line each (when one fits this task, read its full text with skill_read before acting on it):"
internal const val KNOWLEDGE_INDEX_HEADER = "App and website knowledge you can refer to (read the full text with knowledge_read when needed):"
private const val RECOMMEND_COUNT = 3
/** Each skill description in the index is cut down to this length; Full descriptions skill_search and skill_read are still used. */
internal const val INDEX_DESCRIPTION_CHARS = 200
/** I don't know how much of the context the skill index budget (word). */
internal const val INDEX_DEFAULT_BUDGET = 8000
private const val INDEX_MIN_DESCRIPTION = 60

/**
 * Index at the start of the task (written once in the context at the start, not changed midway):
 * App/site knowledge is searched by task text, following the original method (selecting the first 3 items together with skills, leaving only knowledge);
 * Skills are not picky, listed by budget—built-in first, ULTRON-PRO's personal skills second, plugin skills, imported skills, and last, each by name, one line per file (ID, display name, description).
 * Whether to use it and which copy to use is determined by the model based on the description; if needed, read the full text yourself in skill_read.
 * Budget ([budget]) only covers this first layer: the description should first be cut off to the word [INDEX_DESCRIPTION_CHARS]; If exceeded, cut the length proportionally; Still super players are left in the order above,
 * At the end, write a sentence about how many copies are still unlisted, use skill_search to find them. The original text marked import skills that can only be called manually and are not indexed.
 */
internal object GuideRecommender {
    fun id(info: GuideInfo) = "${info.kind}:${info.name}"
    fun line(info: GuideInfo) = "- ${id(info)}(${info.display}):${info.description}"

    /** Knowledge and skills are listed under their respective headings; Neither is null. Personal skills are only in use and trial (see [GuideCatalog.items]). */
    fun index(catalog: GuideCatalog, task: String, contextTokens: Int? = null): String? {
        val knowledge = catalog.find(task, limit = RECOMMEND_COUNT, minScore = RECOMMEND_MIN_SCORE).filter { it.kind in KNOWLEDGE_KINDS }
        val skills = catalog.items.filter { it.kind in SKILL_KINDS && it.indexed }.sortedWith(compareBy({ rank(it) }, { it.name }))
        val parts = listOfNotNull(
            knowledge.takeIf { it.isNotEmpty() }?.let { KNOWLEDGE_INDEX_HEADER + "\n" + it.joinToString("\n", transform = ::line) },
            skills.takeIf { it.isNotEmpty() }?.let { SKILL_INDEX_HEADER + "\n" + skillLines(it, budget(contextTokens)) },
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** Skill index budget (words): about 2% of the context (about 3 words per token), if the context is unknown [INDEX_DEFAULT_BUDGET]. */
    fun budget(contextTokens: Int?): Int =
        contextTokens?.takeIf { it > 0 }?.let { (it * 0.02 * 3).toInt().coerceAtLeast(4000) } ?: INDEX_DEFAULT_BUDGET

    /** Built-in > ULTRON-PRO's own personal skills > plugin skills > imported skills. */
    private fun rank(info: GuideInfo): Int = when {
        info.kind == KnowledgeIndex.SKILL -> 0
        info.kind == PERSONAL_KIND && !info.imported -> 1
        info.kind == PLUGIN_KIND -> 2
        else -> 3
    }

    internal fun skillLines(skills: List<GuideInfo>, budget: Int): String {
        fun render(limit: Int) = skills.map { line(it, limit) }
        var lines = render(INDEX_DESCRIPTION_CHARS)
        val total = lines.sumOf { it.length + 1 }
        if (total > budget) lines = render((INDEX_DESCRIPTION_CHARS * budget / total).coerceAtLeast(INDEX_MIN_DESCRIPTION))
        if (lines.sumOf { it.length + 1 } <= budget) return lines.joinToString("\n")
        val kept = mutableListOf<String>()
        var used = 0
        for (l in lines) {
            if (used + l.length + 1 > budget) break
            kept += l; used += l.length + 1
        }
        val more = lines.size - kept.size
        return (kept + "($more more skills are not listed here; find them with skill_search by what the task needs.)").joinToString("\n")
    }

    private fun line(info: GuideInfo, limit: Int): String {
        val d = info.description.replace(Regex("\\s+"), " ").trim()
        return "- ${id(info)}(${info.display}):" + if (d.length > limit) d.takeWhole(limit - 1) + "\u2026" else d
    }

    /** skill_read When successfully reading a personal skill, the skill name is given. */
    fun viewedPersonal(verb: Verb?, content: JsonObject): String? {
        if (verb != Verb.SkillRead || content["ok"] != JsonPrimitive(true)) return null
        if ((content["kind"] as? JsonPrimitive)?.contentOrNull != PERSONAL_KIND) return null
        return (content["name"] as? JsonPrimitive)?.contentOrNull
    }
}
