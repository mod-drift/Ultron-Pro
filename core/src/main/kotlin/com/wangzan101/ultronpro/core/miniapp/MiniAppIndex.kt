package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import java.util.concurrent.ConcurrentHashMap

/**
 * Index of small applications in the starting context (Design Draft §10.2): one row per small application `id · Name · forUltronPro (60 words captured) · Number of rows, Number of rows,
 * Let the model not tune the tool to identify small applications; Actions and parameters are not listed; the time required is miniapp_open.
 *
 * Sorting: This time, the name is mentioned: → those used in the last 7 days (the closer the more used), → others (the more recent the more used), and the rest (the more recent the more advanced). In the same file, you can type by id.
 * Someone else's (imported) article starts a new paragraph, with the paragraph header marked as reference only, and the entire paragraph marked as unreliable. The entire portion must not exceed [BUDGET_TOKENS]:
 * Arrange them in the order above, line by row; if you can't put them down, stop. At the end, write how many are still missing. The budget is calculated as it was sent out (with the shell provided by the requester),
 * So with this section, the request would at most be this much more than the budget.
 */
object MiniAppIndex {
    const val BUDGET_TOKENS = 600

    /** The front desk's budget: it redraws every reply before each sentence, as long as the name and purpose are recognized. */
    const val DESK_BUDGET_TOKENS = 300
    const val FOR_ULTRONPRO_CHARS = 60
    private const val RECENT_MS = 7L * 24 * 3600 * 1000
    private val SPACES = Regex("\\s+")

    /**
     * No small app is null. [bound] is the small app bound to this conversation: its business card is appended by the app after the index, but that's not the case here
     * (Parameters retained, consistent with the interface in Design Draft §10.2). [wrap] is the shell that was applied when sent to the model (the label in the starting context),
     * Budget and shell counted together; The opening is `ContextBuilder.miniAppIndex`, which is already set.
     */
    fun render(
        apps: List<IndexApp>,
        task: String,
        nowMs: Long,
        budgetTokens: Int = BUDGET_TOKENS,
        @Suppress("UNUSED_PARAMETER") bound: String? = null,
        wrap: (String) -> String = { it },
    ): String? {
        return fit(apps, task, nowMs, budgetTokens, wrap) { kept, dropped -> text(kept, dropped, ::line, "miniapp.index_more") }
    }

    /**
     * The portion for the front desk (the front desk only speaks, does not adjust small tools): each line 'Name · forUltronPro`, without ID or line number; Sorting, starting a new paragraph from someone else's work,
     * There are still a few things I can't put down to write, all just like [render], just not mentioning miniapp_open. No small app is null.
     */
    fun desk(apps: List<IndexApp>, said: String, nowMs: Long, budgetTokens: Int = DESK_BUDGET_TOKENS): String? =
        fit(apps, said, nowMs, budgetTokens, { it }) { kept, dropped -> text(kept, dropped, ::deskLine, "miniapp.desk_index_more") }

    private fun fit(apps: List<IndexApp>, task: String, nowMs: Long, budgetTokens: Int, wrap: (String) -> String,
        text: (List<IndexApp>, Int) -> String): String? {
        if (apps.isEmpty()) return null
        val ordered = apps.sortedWith(order(task, nowMs))
        val kept = mutableListOf<IndexApp>()
        // If you exceed the budget, don't add lines (don't skip to find shorter ones): the ones you put in are always the ones at the very top
        for (app in ordered) {
            val trial = kept + app
            if (TokenEstimate.of(wrap(text(trial, ordered.size - trial.size))) > budgetTokens) break
            kept += app
        }
        return text(kept, ordered.size - kept.size)
    }

    private fun order(said: String, nowMs: Long): Comparator<IndexApp> {
        val task = PageValues.plain(said)
        fun rank(a: IndexApp) = when {
            a.name.isNotBlank() && task.contains(a.name.trim(), ignoreCase = true) -> 0
            a.usedMs > 0 && nowMs - a.usedMs <= RECENT_MS -> 1
            else -> 2
        }
        // In the same tier, the order is: used items are based on usage time, others are updated by update time, newer and older; The words mentioned are not as long as time
        fun recency(a: IndexApp) = when (rank(a)) {
            1 -> -a.usedMs
            2 -> -a.updatedMs
            else -> 0L
        }
        return compareBy<IndexApp>({ rank(it) }, { recency(it) }, { it.id })
    }

    /** Taking the lead in one's own way; Someone else writes a new paragraph; [dropped] is the total number not dropped in the two segments. */
    private fun text(kept: List<IndexApp>, dropped: Int, line: (IndexApp) -> String, moreKey: String): String {
        val foreign = kept.filter { it.foreign }.map(line)
        return buildList {
            addAll(kept.filterNot { it.foreign }.map(line))
            if (foreign.isNotEmpty()) {
                add(Feedback["miniapp.index_foreign"])
                add(Untrusted.wrap(foreign.joinToString("\n")))
            }
            if (dropped > 0) add(Feedback.format(moreKey, "count" to dropped))
        }.joinToString("\n")
    }

    /** A small application on one line: the name and the line break in forUltronPro are combined into a space; Leave empty paragraphs unwritten. */
    private fun line(app: IndexApp): String {
        val tables = app.tables.entries.joinToString(", ") { (t, n) -> "$t $n" }
        return listOf(app.id, flat(app.name), clip(flat(app.forUltronPro)), tables).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** The line at the front desk: the name and the truncated forUltronPro. */
    private fun deskLine(app: IndexApp): String =
        listOf(flat(app.name), clip(flat(app.forUltronPro))).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun flat(s: String) = s.replace(SPACES, " ").trim()

    /** Cut [FOR_ULTRONPRO_CHARS] by the number of characters (code points), then add ellipses; Do not split the proxy pair. */
    private fun clip(s: String): String {
        if (s.codePointCount(0, s.length) <= FOR_ULTRONPRO_CHARS) return s
        return s.substring(0, s.offsetByCodePoints(0, FOR_ULTRONPRO_CHARS)) + "…"
    }
}

/**
 * The list of small applications ([MiniAppIndex.desk]) needed before each model adjustment in the front end is retrieved from here: register and read each time, then see it next time you create, rename, delete, or change versions;
 * For each small app, forUltronPro is remembered by pressing "id + current version"—the saved version directory will not be changed, and the same version does not need to be reread every time.
 * Don't memorize what you can't read, read it next time; Forget what is missing from the register.
 */
class DeskApps(private val store: MiniAppStore) {
    private val forUltronPro = ConcurrentHashMap<Pair<String, Int>, String>()

    fun list(): List<IndexApp> {
        val entries = store.list()
        forUltronPro.keys.retainAll(entries.mapTo(HashSet()) { it.id to it.version })
        return entries.map { e ->
            val key = e.id to e.version
            val note = forUltronPro[key]
                ?: runCatching { store.manifest(e.id, e.version).forUltronPro }.getOrNull()?.also { forUltronPro[key] = it }
            IndexApp(e.id, e.name, note.orEmpty(), emptyMap(), e.usedMs, e.updatedMs, foreign = e.origin != AppOrigin.Own)
        }
    }
}
