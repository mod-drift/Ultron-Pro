package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import kotlinx.serialization.json.JsonPrimitive

/**
 * ULTRON-PRO proactive improvement proposal (Design Draft §11.5): User-present tasks use a small app, tool records signal (`rejected_params` parameter rejected,
 * `raw_sql` After using read-only SQL), after submitting the answer, I drafted a suggestion in the backend using a lightweight model. Here, just follow the rules:
 * Which signals should be drafted, prompts given to the model, how to receive replies, and how many entries to leave in the register.
 */
object Suggestions {
    /** Each small app can leave up to a few unhandled suggestions. */
    const val MAX = 3

    /** How long should the same signal be repeated without redrafting? */
    const val WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    /** The sentence shown to people is at most a few words. */
    const val TEXT_MAX = 40

    /** When iterating the goal, the phrase is at most a few words. */
    const val GOAL_MAX = 120

    /**
     * [signals] The items that should be drafted this time: unprocessed items are full [MAX] when none are drafted;
     * Drafted removal of the same signal within 7 days—look at [MiniAppEntry.drafted] (suggestion to remember after being deleted by 'don't need') and suggestions that still exist.
     */
    fun shouldDraft(entry: MiniAppEntry, signals: Set<String>, nowMs: Long): Set<String> {
        if (entry.suggestions.size >= MAX) return emptySet()
        fun recent(atMs: Long) = nowMs - atMs < WINDOW_MS
        return signals.filterTo(linkedSetOf()) { signal ->
            entry.drafted[signal]?.let(::recent) != true && entry.suggestions.none { it.signal == signal && recent(it.atMs) }
        }
    }

    /**
     * Tips for lightweight models (`roles/miniapp_suggest.md`): signals, business cards for small applications [card], user messages this time [userWords].
     * Business cards and user messages are all packaged under Untrusted; If the business card is empty (port not retrieved), use the name and description [m] at the top of the list.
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
     * The `{"text":"…","goal":"…"}` in the model replies (possibly included in the description or code block) becomes a suggestion;
     * After removing the leading and trailing spaces, text is empty or exceeds [TEXT_MAX] characters; goal is empty or exceeds [[GOAL_MAX] characters; if not a string, all are null.
     */
    fun parse(reply: String, signal: String, nowMs: Long, id: String): Suggestion? {
        val obj = firstJsonObject(reply) ?: return null
        fun field(name: String, max: Int): String? =
            (obj[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.length <= max }
        val text = field("text", TEXT_MAX) ?: return null
        val goal = field("goal", GOAL_MAX) ?: return null
        return Suggestion(id, text, goal, signal, nowMs)
    }

    /** Add [s] to the registry: keep only the most recent [MAX] entry by time, with the newest before (replace with the same ID); [MiniAppEntry.drafted] Note the time when this signal was drafted (only moved backward). */
    fun add(entry: MiniAppEntry, s: Suggestion): MiniAppEntry {
        val kept = (entry.suggestions.filter { it.id != s.id } + s).sortedByDescending { it.atMs }.take(MAX)
        val at = maxOf(entry.drafted[s.signal] ?: s.atMs, s.atMs)
        return entry.copy(suggestions = kept, drafted = entry.drafted + (s.signal to at))
    }
}
