package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import kotlinx.serialization.json.JsonPrimitive

/**
 * ULTRON-PRO proactively proposed improvements (Design Draft §11.5): small applications and tools were used to record signals for tasks where the user was present (`rejected_params` parameters were rejected,
 * `raw_sql` uses read-only SQL) and uses a lightweight model to draft a suggestion in the background after submitting the answer. Just the rules here:
 * Which signals should be drafted, tips for the model, how to receive replies, and how many messages should be left in the registration.
 */
object Suggestions {
    /** Each small application can leave at most a few unprocessed suggestions. */
    const val MAX = 3

    /** How long does it take for the same signal to be drafted again? */
    const val WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    /** The maximum number of words in the sentence that can be read to others. */
    const val TEXT_MAX = 40

    /** The maximum number of words in the sentence when iterating the target. */
    const val GOAL_MAX = 120

    /**
     * What should be drafted this time in [signals]: none will be drafted when the unprocessed ones have reached [MAX];
     * 7 has been drafting the same signal out of the day - see [MiniAppEntry.drafted] (and then "no" after it was deleted) and still the proposal.
     */
    fun shouldDraft(entry: MiniAppEntry, signals: Set<String>, nowMs: Long): Set<String> {
        if (entry.suggestions.size >= MAX) return emptySet()
        fun recent(atMs: Long) = nowMs - atMs < WINDOW_MS
        return signals.filterTo(linkedSetOf()) { signal ->
            entry.drafted[signal]?.let(::recent) != true && entry.suggestions.none { it.signal == signal && recent(it.atMs) }
        }
    }

    /**
     * Tips for lightweight models (`roles/miniapp_suggest.md`): signal, mini-app’s business card [card], user’s words this time [userWords].
     * Business cards and user messages are wrapped in untrusted; when business cards are empty (port not retrieved), use the name and description of [m] on the list.
     */
    fun prompt(m: MiniAppManifest, card: String, signals: Set<String>, userWords: String): String {
        val shown = card.trim().ifEmpty { listOf(m.name, m.description).filter { it.isNotBlank() }.joinToString("\n") }
        return Prompts.fill(
            Prompts.role("miniapp_suggest"),
            mapOf(
                "signals" to signals.sorted().joinToString(", "),
                "card" to Untrusted.wrap(shown, "miniapp"),
                "words" to Untrusted.wrap(userWords.trim(), "user"),
                "text_max" to TEXT_MAX,
                "goal_max" to GOAL_MAX,
            ),
        )
    }

    /**
     * `{"text":"…","goal":"…"}` in the model reply (which may be wrapped in a description or code block) becomes a suggestion;
     * After removing the leading and trailing blanks, if text is empty or exceeds [TEXT_MAX] words, goal is empty or exceeds [GOAL_MAX] words, and is not a string, all are null.
     */
    fun parse(reply: String, signal: String, nowMs: Long, id: String): Suggestion? {
        val obj = firstJsonObject(reply) ?: return null
        fun field(name: String, max: Int): String? =
            (obj[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.length <= max }
        val text = field("text", TEXT_MAX) ?: return null
        val goal = field("goal", GOAL_MAX) ?: return null
        return Suggestion(id, text, goal, signal, nowMs)
    }

    /** Add [s] to the registration: only keep the latest [MAX] entries according to time, the latest first (replacement with the same id); [MiniAppEntry.drafted] record the time when this signal was drafted (only move back). */
    fun add(entry: MiniAppEntry, s: Suggestion): MiniAppEntry {
        val kept = (entry.suggestions.filter { it.id != s.id } + s).sortedByDescending { it.atMs }.take(MAX)
        val at = maxOf(entry.drafted[s.signal] ?: s.atMs, s.atMs)
        return entry.copy(suggestions = kept, drafted = entry.drafted + (s.signal to at))
    }
}
