package com.wangzan101.ultronpro.core.agent

import kotlinx.serialization.json.JsonObject

/**
 * Q3+Q4 prototype: `do_each` Loop Executioner (unconnected). Wrap up the [ScrollCursor] 'positioning / rolling /' and reset it
 * The blogger adds the words "do one" to the "do one" and "do one."stop/skip) and a compact summary.`read`/`scroll`/`doItem` It's all backsliding -- real reality.
 * is suspend + use ActionExecutor, here pure callback is used to clarify the semantics.
 *
 * Q3 Conclusion: circular in situ (non-opening of entries, change of status in situ)/Remove) and 'Open→Do it.→Return 'for Executor'**It doesn't make any difference.**——
 * The implementer only cares about "this is not working"; moving up the list when removing it locally, but contentKey remains unchanged and the cursor is always heavy.
 *
 * Q4 Conclusion: Failure semantics = stop if you can’t do it (Stop, safe default, leave to retry) or skip and continue (Skip, commonly used in delivery classes,
 * If you fail, remember it as done to avoid hitting the same line in the next round).
 */
internal class EachRunner(
    private val role: String?,
    private val text: String?,
    private val onError: OnError,
) {
    enum class OnError { Stop, Skip }

    data class Outcome(val contentKey: String, val ok: Boolean)

    /** A compact summary of a loop - exactly what is handed back to the model when N rounds are rolled down to 1 round. */
    data class Summary(
        val done: Int,          // Number of made bars
        val failed: Int,        // Number of failed bars
        val stoppedAt: String?, // Stop mode to which (contentKey); run to null
        val perItem: List<Outcome>,
    )

    /** [doItem] returns true=done, false=failed. If the Stop mode fails, it will stop (that item will not be recorded as done), and if the Skip mode fails, it will also be recorded as done and continue. */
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
        // Limit the maximum by the number of entries that you try to process; scroll without a percentage, ending with the cursor End when you do not roll.
        return Summary(outcomes.count { it.ok }, outcomes.count { !it.ok }, "__guard__", outcomes)
    }

    companion object {
        private const val MAX_ITEMS = 100_000
    }
}
