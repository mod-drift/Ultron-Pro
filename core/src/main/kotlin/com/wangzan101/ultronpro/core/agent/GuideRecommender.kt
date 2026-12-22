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
/** The description of each skill in the index is cut to this length first; the full description skill_search and skill_read are still used. */
internal const val INDEX_DESCRIPTION_CHARS = 200
/** Budget (words) for the skill index when the context size is not known. */
internal const val INDEX_DEFAULT_BUDGET = 8000
private const val INDEX_MIN_DESCRIPTION = 60

/**
 * Index at the beginning of the task (write it once in the start context and do not change it in the middle):
 *App/site knowledge is searched according to the task text, and the original method is used (the first 3 items are taken together with the skills, and only the knowledge is left);
 * Skills are not selected, as shown in the budget - the top-up, the ULTRON-PRO's own personal skills are in the second place, the plugin skills, the imported skills are in the last place, each line (id, display name, description),
 * Whether to use it and which copy to use will be determined by the model according to the description. If you want to use it, use skill_read to read the full text.
 * Budget ([budget]) only takes care of this first layer: the description is first cut off to [INDEX_DESCRIPTION_CHARS] characters; if it exceeds, it will be truncated proportionally; if it exceeds, it will be kept in the above order.
 * Write a sentence at the end. There are still a few that are not listed. Use skill_search to find them. The original text marked that import skills that can only be called manually will not be indexed.
 */
internal object GuideRecommender {
    fun id(info: GuideInfo) = "${info.kind}:${info.name}"
    fun line(info: GuideInfo) = "- ${id(info)}(${info.display}):${info.description}"

    /** Knowledge and skills are each listed under their own heading; neither is null. Personal skills are only in use and trial (see [GuideCatalog.items]). */
    fun index(catalog: GuideCatalog, task: String, contextTokens: Int? = null): String? {
        val knowledge = catalog.find(task, limit = RECOMMEND_COUNT, minScore = RECOMMEND_MIN_SCORE).filter { it.kind in KNOWLEDGE_KINDS }
        val skills = catalog.items.filter { it.kind in SKILL_KINDS && it.indexed }.sortedWith(compareBy({ rank(it) }, { it.name }))
        val parts = listOfNotNull(
            knowledge.takeIf { it.isNotEmpty() }?.let { KNOWLEDGE_INDEX_HEADER + "\n" + it.joinToString("\n", transform = ::line) },
            skills.takeIf { it.isNotEmpty() }?.let { SKILL_INDEX_HEADER + "\n" + skillLines(it, budget(contextTokens)) },
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** Budget of skill index (words): about 2% of the context (about 3 words per token), when the context is not known [INDEX_DEFAULT_BUDGET]. */
    fun budget(contextTokens: Int?): Int =
        contextTokens?.takeIf { it > 0 }?.let { (it * 0.02 * 3).toInt().coerceAtLeast(4000) } ?: INDEX_DEFAULT_BUDGET

    /** Built-in > ULTRON-PRO own personal skills > Plug-in skills > Imported skills. */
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
        return "- ${id(info)}(${info.display}):" + if (d.length > limit) d.takeWhole(limit - 1) + "…" else d
    }

    /** skill_read gives the skill name when a personal skill is successfully read. */
    fun viewedPersonal(verb: Verb?, content: JsonObject): String? {
        if (verb != Verb.SkillRead || content["ok"] != JsonPrimitive(true)) return null
        if ((content["kind"] as? JsonPrimitive)?.contentOrNull != PERSONAL_KIND) return null
        return (content["name"] as? JsonPrimitive)?.contentOrNull
    }
}
