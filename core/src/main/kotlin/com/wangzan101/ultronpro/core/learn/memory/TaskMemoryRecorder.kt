package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.PACKAGE_NAME_RE

/**
 * Compress a single run event into a cross-session summary. Pure function, no model requested: [label] replace the tool name with the interface description, [appLabel] replace the package name with the app name.
 * Fragment tasks that only read a few screens and do no action are not remembered ([record] returns null). Storing package names in apps and hosting names on websites is a stable fact, and filtering and tracing them can be done according to them.
 */
object TaskMemoryRecorder {

    fun record(
        goal: String,
        events: List<RunEvent>,
        now: Long,
        id: String,
        label: (String) -> String = { it },
        appLabel: (String) -> String = { it },
    ): TaskMemory? {
        val acts = events.filterIsInstance<RunEvent.Activity>()
        // No actions have been performed (control actions have been excluded during recording), or they just glanced at it briefly: not memorized
        if (acts.none { it.kind != "observe" } && acts.size < 2) return null

        val reads = events.filterIsInstance<RunEvent.Observed>().filter { it.kind == ObsKind.Read.wire && it.text.isNotBlank() }
        val readByStep: Map<Int, String> = reads.groupBy { it.step }.mapValues { (_, xs) -> xs.joinToString("\n") { it.text } }

        val steps = mutableListOf<TaskMemoryStep>()
        var lastObserve: String? = null
        for (a in acts.sortedBy { it.step }) {
            val what = listOfNotNull(label(a.label), where(a.target, appLabel), a.title?.takeIf(String::isNotBlank)).joinToString(" · ")
            val tags = listOfNotNull("Issued to the public".takeIf { a.outward && !a.failed }, "It didn't work".takeIf { a.failed })
            val line = "Step [${a.step} $what" + if (tags.isEmpty()) "" else "(${tags.joinToString("、")})"
            // Read the same passage consecutively but record one line
            if (a.kind == "observe" && line == lastObserve) continue
            lastObserve = if (a.kind == "observe") line else null
            steps += TaskMemoryStep(a.atMs, line.clip(LABEL_MAX), readByStep[a.step].orEmpty().clip(DETAIL_MAX))
        }
        if (steps.isEmpty()) return null

        return TaskMemory(
            id = id,
            // Store as is (keep the tags for the app's page values, see PageValues): When searching by word, TaskMemoryIndex compares the original characters by itself
            goal = goal.clip(GOAL_MAX),
            conclusion = conclusion(events).clip(CONCLUSION_MAX),
            apps = apps(events, acts),
            sites = sites(events, acts),
            createdAt = now,
            steps = steps.take(STEP_MAX),
        )
    }

    /**
     * Just the word 'ending' ('accomplished', 'completed', 'failed'...) without any answer or reason. Most replies in the answer are tasks that relay what others have written
     * (If you have read the notification, see [com.wangzan101.ultronpro.core.proactive.NoticeRuns]): The summary will be found by future tasks, and that paragraph will not be left behind.
     */
    fun outcome(events: List<RunEvent>): String = conclusion(events, text = false)

    /** One-sentence conclusion: first look at the ending where you answer and then judge, not the ending where you return to the task itself. If [text] is false, only the ending word is left. */
    private fun conclusion(events: List<RunEvent>, text: Boolean = true): String {
        events.filterIsInstance<RunEvent.OutcomeJudged>().lastOrNull()?.let { j ->
            val word = when (j.outcome) {
                "done" -> "Completed"
                "partial" -> "Only part of it was completed"
                "not_possible" -> "Failed to accomplish it"
                else -> ""
            }
            return listOf(word, j.reason.takeIf { text }.orEmpty()).filter { it.isNotBlank() }.joinToString("：")
        }
        events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()?.let { e ->
            val word = when (e.outcome) {
                "succeeded" -> "Done"
                "unverified" -> "Completed (unverified)"
                "failed" -> "Failed"
                "cancelled" -> "Canceled"
                "error" -> "Error"
                else -> ""
            }
            return listOf(word, e.answerOrReason.takeIf { text }.orEmpty()).filter { it.isNotBlank() }.joinToString("：")
        }
        return ""
    }

    private fun apps(events: List<RunEvent>, acts: List<RunEvent.Activity>): List<String> =
        (acts.mapNotNull { it.target }.filter { PACKAGE_NAME_RE.matches(it) } +
            events.filterIsInstance<RunEvent.Observed>().mapNotNull { it.place?.takeIf { p -> p.kind == PlaceKind.App }?.name })
            .distinct().take(APP_MAX)

    private fun sites(events: List<RunEvent>, acts: List<RunEvent.Activity>): List<String> =
        (acts.mapNotNull { it.target }.filter { it.startsWith(SITE_PREFIX) }.map { it.removePrefix(SITE_PREFIX).trim() } +
            events.filterIsInstance<RunEvent.Observed>().mapNotNull { it.place?.takeIf { p -> p.kind == PlaceKind.Site }?.name })
            .distinct().take(SITE_MAX)

    /** The description for the event target: "Website Domain Name" only retains the domain name, the package name is changed to the App name, and everything else (URL, query keyword) remains the same; Empty is null. */
    private fun where(target: String?, appLabel: (String) -> String): String? = target?.let {
        when {
            it.isBlank() -> null
            it.startsWith(SITE_PREFIX) -> it.removePrefix(SITE_PREFIX).trim()
            PACKAGE_NAME_RE.matches(it) -> appLabel(it)
            else -> it
        }
    }

    /** The object on the web page in the running record is written as "website <domain name>". */
    private const val SITE_PREFIX = "website "

    private const val GOAL_MAX = 120
    private const val CONCLUSION_MAX = 200
    private const val LABEL_MAX = 200
    private const val DETAIL_MAX = 800
    private const val STEP_MAX = 60
    private const val APP_MAX = 8
    private const val SITE_MAX = 8

    private fun String.clip(max: Int): String = if (length <= max) this else takeWhole(max) + "…"
}
