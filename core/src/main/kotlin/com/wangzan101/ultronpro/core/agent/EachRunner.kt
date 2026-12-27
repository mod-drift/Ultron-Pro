package com.wangzan101.ultronpro.core.agent

import kotlinx.serialization.json.JsonObject

/**
 * Q3+Q4 prototype: `do_each` loop actuator (unwired). Wrap the "Position/Scroll/Deduplicate" of [ScrollCursor],
 * Add the 'do one' failure semantics (stop/skip) and a compact summary. `read`/`scroll`/`doItem` are all callbacks—in the actual implementation
 * It's suspend + ActionExecutor, where a pure callback is used to pin the semantics clearly.
 *
 * Q3 Conclusion: In-place looping (not opening the entry, changing state/removal on site) and "open→ do→ return" is ** no different for the executor**—
 * The actuator only cares about whether this is done; When removing in place, the list moves upward but the contentKey remains unchanged, and the cursor continues to deduplicate as usual.
 *
 * Q4 Conclusion: Failure semantics = Stop (Stop, safe default, retry allowed) or skip and continue (Skip, commonly used in delivery classes,
 * Failure is also recorded as done to avoid running into the same line again in the next round).
 */
internal class EachRunner(
    private val role: String?,
    private val text: String?,
    private val onError: OnError,
) {
    enum class OnError { Stop, Skip }

    data class Outcome(val contentKey: String, val ok: Boolean)

    /** A compact summary of a single cycle—exactly what the N wheel returns to the model when pressed into a single round. */
    data class Summary(
        val done: Int,          // The number of strips produced
        val failed: Int,        // Number of failed entries made
        val stoppedAt: String?, // Which bar to stop on in Stop mode (contentKey); Finish as null
        val perItem: List<Outcome>,
    )

    /** [doItem] returns true=done, false=failed. Stop mode fails and stops (that one is not marked as done); Skip mode fails as done and continues. */
    suspend fun run(
        read: suspend () -> List<JsonObject>,
        scroll: suspend () -> Unit,
        doItem: suspend (EachCursor.Item) -> Boolean,
        maxItems: Int = MAX_ITEMS,
    ): Summary {
        val cursor = ScrollCursor(role, text)
        val outcomes = mutableListOf<Outcome>()
        var justScrolled = false
        while (outcomes.size < maxItems) {
            val elements = read()
            when (val s = cursor.advance(elements, justScrolled)) {
                is ScrollCursor.Step.DoNext -> {
                    val ok = doItem(s.item)
                    outcomes += Outcome(s.item.contentKey, ok)
                    if (ok || onError == OnError.Skip) {
                        cursor.finish(s.item)
                        justScrolled = false
                    } else {
                        return Summary(outcomes.count { it.ok }, outcomes.count { !it.ok }, s.item.contentKey, outcomes)
                    }
                }
                ScrollCursor.Step.Scroll -> { scroll(); justScrolled = true }
                ScrollCursor.Step.End -> return Summary(outcomes.count { it.ok }, outcomes.count { !it.ok }, null, outcomes)
            }
        }
        // limit the number of entries attempted only by the maximum number of entries attempted; Scrolling does not occupy the quota; if scrolling is unavailable, the cursor will end with the End button.
        return Summary(outcomes.count { it.ok }, outcomes.count { !it.ok }, "__guard__", outcomes)
    }

    companion object {
        private const val MAX_ITEMS = 100_000
    }
}
