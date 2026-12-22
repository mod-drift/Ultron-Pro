package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import java.util.concurrent.ConcurrentHashMap

/**
 * A small application index in the context of the opening of the game (design draft) §10.2: one line for each small application `id · Name · forUltronPro(Crunch) 60 The word. Table Lines, Table Lines`，
 * Let the model know which mini-applications are available without adjusting the tool; actions and parameters are not listed, so use miniapp_open.
 *
 * Sorting: Names mentioned in this sentence → those used in the last 7 days (the more recently used, the earlier) → the rest (the more recently updated, the earlier), press id in the same file.
 * If written by someone else (imported), start a new paragraph. The beginning of the paragraph should be marked as reference only, and the entire paragraph should be marked as untrustworthy. No more than [BUDGET_TOKENS] in entirety:
 * Place rows one by one in the order above, stop if you can’t place them, and write at the end how many are left. The budget is calculated as it is sent out (put on the shell given by the caller),
 * So with this paragraph, the maximum amount requested is this much more budget.
 */
object MiniAppIndex {
    const val BUDGET_TOKENS = 600

    /** The front desk budget: it's redrawn before the reply, if it recognizes the name and the usefulness. */
    const val DESK_BUDGET_TOKENS = 300
    const val FOR_ULTRONPRO_CHARS = 60
    private const val RECENT_MS = 7L * 24 * 3600 * 1000
    private val SPACES = Regex("\\s+")

    /**
     * null if there are no applet. [bound] is the small application bound to this conversation: its business card is connected behind the index by the App, and it is not ignored here.
     * (The parameters are retained and are consistent with the interface in §10.2 of the design draft). [wrap] is the shell (the label of the opening context) when this paragraph is sent to the model.
     * The budget is calculated together with the shell; the `ContextBuilder.miniAppIndex` is used at the beginning and has been set up.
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
     * The one for the reception desk (only talking, no small app tools): `Name · forUltronPro`No, I'm not. id and lines; sorting, other than writing,
     * There are a few more that I can’t bear to write down. They are all the same as [render], but miniapp_open is not mentioned. No applet is null.
     */
    fun desk(apps: List<IndexApp>, said: String, nowMs: Long, budgetTokens: Int = DESK_BUDGET_TOKENS): String? =
        fit(apps, said, nowMs, budgetTokens, { it }) { kept, dropped -> text(kept, dropped, ::deskLine, "miniapp.desk_index_more") }

    private fun fit(apps: List<IndexApp>, task: String, nowMs: Long, budgetTokens: Int, wrap: (String) -> String,
        text: (List<IndexApp>, Int) -> String): String? {
        if (apps.isEmpty()) return null
        val ordered = apps.sortedWith(order(task, nowMs))
        val kept = mutableListOf<IndexApp>()
        // No more extra lines (no jump past to find shorter ones): the ones that are always in the top line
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
        // Order in the same tranche: used time, remaining time by update, forward; no time between words
        fun recency(a: IndexApp) = when (rank(a)) {
            1 -> -a.usedMs
            2 -> -a.updatedMs
            else -> 0L
        }
        return compareBy<IndexApp>({ rank(it) }, { recency(it) }, { it.id })
    }

    /** Your own comes first; another paragraph is written by someone else; [dropped] is the total number of items that have not been dropped in the two paragraphs. */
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

    /** One small application per line: the name and line breaks in forUltronPro are combined into spaces; empty sections are not written. */
    private fun line(app: IndexApp): String {
        val tables = app.tables.entries.joinToString(", ") { (t, n) -> "$t $n" }
        return listOf(app.id, flat(app.name), clip(flat(app.forUltronPro)), tables).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** One line from the front copy: name and truncated forUltronPro. */
    private fun deskLine(app: IndexApp): String =
        listOf(flat(app.name), clip(flat(app.forUltronPro))).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun flat(s: String) = s.replace(SPACES, " ").trim()

    /** Truncated to [FOR_ULTRONPRO_CHARS] by number of characters (code points), truncated and followed by ellipses; no surrogate pairs are split. */
    private fun clip(s: String): String {
        if (s.codePointCount(0, s.length) <= FOR_ULTRONPRO_CHARS) return s
        return s.substring(0, s.offsetByCodePoints(0, FOR_ULTRONPRO_CHARS)) + "…"
    }
}

/**
 * The list of mini-applications ([MiniAppIndex.desk]) required by the front desk before adjusting the model each time is taken from here: the registration is read every time, and the new, renamed, deleted, and version changes are visible next time;
 * forUltronPro for each small application by pressing "id + Current Version" -- the stored version of the directory is not changed, and the same version does not require a list of every reread.
 * Read it again the next time, and forget all that is not in the register.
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
