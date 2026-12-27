package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb

/** [estimate]: Token of [[messages] is roughly estimated (uncalibrated), used for comparison with actual usage after issuance. [rewritten]: Did you rewrite the request prefix this time? */
data class Compressed(
    val messages: List<Message>,
    val foldedSteps: Int,
    val estimate: Int = TokenEstimate.of(messages),
    val rewritten: Boolean = false,
)

/**
 * Request partitioned by cache: Zone 0 System Prompts and Tools (unchanged within task) → Zone 1 Opening Context (write once) → Zone 2 History (append only) → Zone 3 Tail
 * (Result, screen, and runtime status of this step). The service provider caches messages by prefix, so messages sent are always reposted as usual.
 *
 * Compress only once when the total request size ([[UsageMeter]: last actual usage + estimate after that) exceeds the trigger point ([[ContextLimits.trigger]):
 * First, shorten the old results and old images before the most recent [keepRecent] tool goes back and forth
 * ([HistoryPruner.prune]), and then fold these round-trips into a deterministic summary of the "previous steps" (without adjusting the model); Original Tasks, Interjections, Reference Materials,
 * Return and inquiry are indispensable. Compression should be below [ContextLimits.target] (if you can't press it, use the smallest level you can),
 * Subsequent requests = result of this compression + subsequent append messages, only append until the trigger point is crossed again (at least one more [ContextLimits.margin]).
 * Entire segments are deleted back and forth, and the call and result are always paired completely.
 * Only the copy is returned, and the caller's full history remains unchanged. One task, one instance; Status is recorded separately by context size.
 *
 * In the summary, write a line for each fold called "Action → Ending," followed by what the model says and the key points read (excerpts from the tool results).
 * The total points combined should not exceed the total budget determined by context size ([noteBudget]), and long tasks like page by page collection and price comparison can still be seen after folding.
 * [diffScreens]: Action results with inlineScreen (inlineScreen).
 */
class ContextCompressor(
    /** Search the actions performed by the name of the invoked tool. */
    private val tools: ToolIndex,
    private val keepRecent: Int = 12,
    private val diffScreens: Boolean = false,
    private val triggerOverride: Int? = null,
    /** Triggered by rounds: When the live tool goes back and forth more than [keepRecent] + [[foldEvery], the earliest summary is folded into the summary (null = not by turn, only by size, i.e., current state). */
    private val foldEvery: Int? = null,
    /** Model data specifies the upper limit for replies ([Capabilities.maxOutputTokens]); The reserved output for the context is calculated accordingly, see [ContextLimits.of]. */
    private val maxOutput: Int? = null,
) {
    /** "True/Rough Estimate" ratio: Smoothly updated each time the amount is used ([TokenEstimate.calibrated]); Only decide when to compress and to which level, without altering the content that has been posted. */
    private var observed: Double? = null
    /**
     * Estimate the ratio of multiplication. The actual usage is only used to raise this conservative lower limit, not to estimate the incremental amount below:
     * A low amount of regular prompt words does not mean that the punctuation-dense JSON added later has the same character-to-token ratio.
     */
    internal val scale: Double get() = observed?.coerceAtLeast(UNCALIBRATED_SCALE) ?: UNCALIBRATED_SCALE

    /** Last compression: The full history it covered was the beginning of [covered], compressed into [base] (roughly estimated [estimate]); [aggressive]: Pressed according to the model for the extra long range. */
    private class View(val covered: List<Message>, val base: List<Message>, val folded: Int, val aggressive: Boolean) {
        val estimate = TokenEstimate.of(base)
    }
    private val views = HashMap<Int, View>()

    /** After a request is sent: [estimated] is the rough estimate of the request (including fixed overhead), [actual] is the input token for the service provider's report. */
    fun calibrate(estimated: Int, actual: Int) {
        observed = TokenEstimate.calibrated(observed, estimated, actual)
    }

    /** New task: Clear compressed state (keep calibration ratios on the same model). */
    fun forget() = views.clear()

    private fun tokens(ms: List<Message>) = TokenEstimate.of(ms) * scale

    /** The message that will actually be sent after the last compression (if not compressed, the entire history is complete); The caller calculates the current context size accordingly. */
    fun current(history: List<Message>, contextTokens: Int): List<Message> =
        sent(valid(views[contextTokens], history), history)

    /**
     * [currentTokens]: Size of the entire request (including fixed overhead, see [UsageMeter]); null is estimated as [current] plus [fixedOverhead] total. Only after passing the trigger point does it compress.
     * [aggressive]: The model has reported that the context is too long. If you don't look at the estimate, just keep the most recent [AGGRESSIVE_KEEP] round-trip press once (after that, only add again).
     * [fixedOverhead]: Estimate (unmultiplied ratio) of parts that are sent each time but not in [history] (basic prompts, tool definitions);
     * It is only used to estimate the entire request and calculate how much messages can occupy; the trigger point itself does not deduct it.
     * [maxImages]: The service provider can accept up to a number of images per request (previously sent images are usually not replaced with placeholders; only after exceeding that amount is replaced with the earliest image).
     */
    fun compress(
        history: List<Message>,
        contextTokens: Int,
        currentTokens: Int? = null,
        aggressive: Boolean = false,
        fixedOverhead: Int = 0,
        maxImages: Int = Int.MAX_VALUE,
    ): Compressed {
        val limits = ContextLimits.of(contextTokens, triggerOverride, maxOutput)
        val last = views[contextTokens]
        val view = valid(last, history)
        val sent = sent(view, history)
        val size = currentTokens ?: UsageMeter.of(sent, fixedOverhead, scale)
        // Backdrop: After compression, add at least one margin before pressing again. If the history is below the trigger point, it won't be compressed at every step; But if you don't go beyond the available window, you have to press every step you take
        val trigger = view?.let {
            maxOf(limits.trigger, UsageMeter.estimate(it.estimate + fixedOverhead, scale) + limits.margin).coerceAtMost(limits.usable)
        } ?: limits.trigger
        val compact = (last != null && view == null) || (aggressive && view?.aggressive != true) || size > trigger
        // Round Trigger: Only to control the length of history. If the size has not yet exceeded and the model has not reported an overtime, only the earliest overdue round-trip is folded into the summary (see [foldEvery]);
        // Size/Extra Long continue to walk down the stairs as usual. After compression, the history returns to the keepRecent wheel, then only adds until enough foldEvery wheels are accumulated before folding again (serrated edges, not pressed every step).
        val roundOver = foldEvery != null && toolRounds(sent) > keepRecent + foldEvery
        if (!compact && !roundOver) return Compressed(HistoryPruner.limitImages(sent, maxImages), view?.folded ?: 0)
        val next = if (compact) compact(history, limits, fixedOverhead, aggressive) else foldToRecent(history, limits)
        views[contextTokens] = next
        return Compressed(HistoryPruner.limitImages(next.base, maxImages), next.folded, rewritten = true)
    }

    /**
     * The model reported the context as extremely long: pressing the full history hard and pressing it again (after the last heavy press, the history gets longer and the other is also heavily pressed).
     * Only the smaller one pressed out than the one just sent is replaced and returns true (the caller retransmits this accordingly); If the size is the same, it means it can't be pressed anymore, returns false.
     */
    fun overflow(history: List<Message>, contextTokens: Int, fixedOverhead: Int = 0): Boolean {
        val current = sent(valid(views[contextTokens], history), history)
        val next = compact(history, ContextLimits.of(contextTokens, triggerOverride, maxOutput), fixedOverhead, aggressive = true)
        if (next.estimate >= TokenEstimate.of(current)) return false
        views[contextTokens] = next
        return true
    }

    /** The compressed overwrite section of history was not altered before it was reused; Otherwise (which will not happen during normal processes) repress. */
    private fun valid(v: View?, history: List<Message>) = v?.takeIf { it.covered.size <= history.size && history.subList(0, it.covered.size) == it.covered }

    /** Always a copy: the caller's history will be appended later. */
    private fun sent(view: View?, history: List<Message>) =
        if (view == null) history.toList() else view.base + history.subList(view.covered.size, history.size)

    /**
     * One compression, from light to heavy, selecting the first one that pushes the entire request below [ContextLimits.target] (none can get the heaviest one):
     * Shorten only the old results before the most recent [keepRecent] round trips→ then fold them into the summary→ Keep only the most recent round trip as is, and shorten the rest before folding.
     * The original round trips are [keepRecent], [AGGRESSIVE_KEEP], and 1 time. When the model reports an over-extremity, it starts from [AGGRESSIVE_KEEP].
     * If the heaviest level of the entire request still exceeds [ContextLimits.usable] (the most recent result itself is too large), shorten the large result from the latest until it can be dropped.
     * The comparison is about message estimation: the target and available window first deduct fixed overhead (same ratio), and fixed overhead counts only this one.
     */
    private fun compact(history: List<Message>, limits: ContextLimits, fixedOverhead: Int, aggressive: Boolean): View {
        val overhead = UsageMeter.estimate(fixedOverhead, scale)
        val target = limits.target - overhead
        val window = limits.usable - overhead
        val notes = noteBudget(limits)
        val ladder = sequence {
            if (!aggressive) {
                val pruned = HistoryPruner.prune(history, tools, HistoryPruner.Cut(keepRecent))
                yield(Compressed(pruned, 0))
                yield(fold(pruned, history, keepRecent, false, notes))
            }
            val last = HistoryPruner.prune(history, tools, HistoryPruner.LAST)
            for (keep in listOfNotNull(keepRecent.takeUnless { aggressive }, AGGRESSIVE_KEEP, 1).distinct()) yield(fold(last, history, keep, aggressive, notes))
        }
        var chosen = Compressed(history, 0)
        for (c in ladder) {
            chosen = c
            if (tokens(c.messages) <= target) break
        }
        if (tokens(chosen.messages) > window) chosen = chosen.copy(messages = HistoryPruner.shrinkOversized(chosen.messages) { tokens(it) <= window })
        // Instance: When nothing is cut, chosen might be the caller's additional history
        return View(history.toList(), chosen.messages.toList(), chosen.foldedSteps, aggressive)
    }

    /** Just to control the number of rounds: if the size is not over and the model is not reported as over-length, the earliest over-time round-trip is folded into the summary, keeping the closest [keepRecent] as is (no shortening of the entire segment as targeted, nor switching to a more aggressive file). */
    private fun foldToRecent(history: List<Message>, limits: ContextLimits): View {
        val pruned = HistoryPruner.prune(history, tools, HistoryPruner.Cut(keepRecent))
        val folded = fold(pruned, history, keepRecent, aggressive = false, noteBudget(limits))
        return View(history.toList(), folded.messages.toList(), folded.foldedSteps, aggressive = false)
    }

    /** Number of round trips initiated by model initiators in a message (collapsed summary does not include tool calls, not counted). */
    private fun toolRounds(ms: List<Message>) = ms.count { it.role == Role.Assistant && it.parts.any { p -> p is Part.ToolCall } }

    /** Total character budget for "key points read" in the collapsed summary: follows the compression target (only a small portion, compression can still be compressed), and the large window has an upper limit. */
    private fun noteBudget(limits: ContextLimits) = (limits.target / NOTE_TARGET_SHARE).coerceIn(0, NOTE_BUDGET_MAX)

    /** [full]: The complete history that has not been shortened (corresponding to [pruned] article by article), key points taken from here; [notes]: Total character budget for bullet points. */
    private fun fold(pruned: List<Message>, full: List<Message>, keep: Int, aggressive: Boolean, notes: Int): Compressed {
        // A round trip = an assistant message and the message before the next assistant message; The previous ones are the beginnings (original task words, standards, etc.)
        val starts = pruned.indices.filter { pruned[it].role == Role.Assistant }
        if (starts.isEmpty()) return Compressed(pruned, 0)
        val toolStarts = starts.filter { i -> pruned[i].parts.any { it is Part.ToolCall } }
        if (toolStarts.size <= keep) return Compressed(pruned, 0)
        val cut = toolStarts[toolStarts.size - keep]
        // Action with built-in screen: Before folding the boundary, the most recent full-screen reading does not fold; most of the difference left behind is followed by it (the difference between them was replaced by placeholder when shortened; When compressed hard, it is still folded, and the distributor then distributes the full amount);
        val rounds = starts.mapIndexed { k, start -> pruned.subList(start, starts.getOrElse(k + 1) { pruned.size }) }
        val screenRounds = rounds.map(::screenKind)
        val before = starts.count { it < cut }
        // When the screen in the back-and-forth is understandable (see selfcontained), the full volume in front of the boundary is unusable
        val anchor = if (aggressive || !diffScreens || selfContained(pruned.subList(cut, pruned.size))) -1
            else (0 until before).lastOrNull { screenRounds[it] == ScreenKind.FULL } ?: -1

        val out = ArrayList<Message>(pruned.subList(0, starts.first()))
        // Key points of the budget are evenly divided among the folding steps; When there are so many steps that each step is less than [NOTE_STEP_MIN], only write key points for the most recent steps
        val calls = (0 until before).count { rounds[it].first().parts.firstActionCall() != null }
        val perStep = if (calls == 0) 0 else (notes / calls).coerceIn(NOTE_STEP_MIN, NOTE_STEP_MAX)
        val noted = if (calls == 0) 0 else minOf(calls, notes / perStep)
        var ordinal = 0
        // Each consecutive folded round trip receives a summary and places it in the original position of that segment; The round trip retained in the middle separates the segments
        var block: MutableList<String>? = null
        var blockAt = 0
        var folded = 0
        fun closeBlock() {
            block?.takeIf { it.isNotEmpty() }?.let { out.add(blockAt, summary(it)) }
            block = null
        }
        starts.takeWhile { it < cut }.forEachIndexed { k, start ->
            val end = starts.getOrElse(k + 1) { pruned.size }
            val round = pruned.subList(start, end)
            // At most one action per round, but the task_progress mistakenly written as a call may be placed before it:
            // Decide whether to keep the action based on the actual execution; otherwise, the round along with the user's response will be discarded.
            val call = round.first().parts.firstActionCall()
            val withNote = call != null && ordinal++ >= calls - noted
            if (tools.verb(call?.name) in PINNED_VERBS || (anchor >= 0 && k >= anchor && screenRounds[k] != ScreenKind.NONE)) {
                closeBlock()
                out += round
                return@forEachIndexed
            }
            val lines = block ?: mutableListOf<String>().also { block = it; blockAt = out.size }
            out += round.filter { isPinnedContext(it) || it.author == Author.User }.map(ContextBuilder::withoutRuntimeState)
            if (call != null) {
                lines += line(k + 1, call, round)
                if (withNote) lines += note(full.subList(start, end), perStep)
                folded++
            }
        }
        closeBlock()
        out += pruned.subList(cut, pruned.size)
        return Compressed(out, folded)
    }

    private enum class ScreenKind { NONE, FULL, DIFF }

    /** Whether the results of this round include screens: complete list of elements in observe/list_elements or screen.full counts as true, and all other screens as differences. */
    private fun screenKind(round: List<Message>): ScreenKind {
        val verbs = round.flatMap { it.parts }.filterIsInstance<Part.ToolCall>().associate { it.id to tools.verb(it.name) }
        var kind = ScreenKind.NONE
        for (r in round.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()) {
            val obj = (if ("\"elements\":[" in r.content || "\"${ScreenElementTable.KEY}\":[" in r.content || "\"screen\":{" in r.content) parse(r.content) else null) ?: continue
            val screen = obj["screen"] as? JsonObject
            when {
                verbs[r.callId] in OBSERVATIONS && ScreenElementTable.hasRows(obj) -> return ScreenKind.FULL
                screen != null && screen["full"] == JsonPrimitive(true) -> return ScreenKind.FULL
                screen != null -> kind = ScreenKind.DIFF
            }
        }
        return kind
    }

    /**
     * The screens in [kept] can be understood without earlier screen reading: at least one screen has not been shortened, and the benchmark for each difference (`base`) is also included.
     * If you set the base for correct, the difference chains for both the phone and the website are counted correctly; Screens shortened to placeholders do not count (the model cannot see its contents).
     */
    private fun selfContained(kept: List<Message>): Boolean {
        val ids = HashSet<String>()
        val bases = HashSet<String>()
        for (r in kept.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()) {
            val obj = (if ("\"snapshotId\"" in r.content) parse(r.content) else null) ?: continue
            val screens = listOfNotNull(obj.takeIf(ScreenElementTable::hasRows), obj["screen"] as? JsonObject)
            for (s in screens) {
                (s["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let(ids::add)
                (s["base"] as? JsonPrimitive)?.contentOrNull?.let(bases::add)
            }
        }
        return ids.isNotEmpty() && ids.containsAll(bases)
    }

    private fun summary(lines: List<String>) = notice((listOf(HEADER, SUMMARY_REMINDER) + lines).joinToString("\n"))

    private fun notice(text: String) = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.Notice, SUMMARY_SOURCE, text))), Author.UltronPro)

    /** This round of model speech. */
    private fun said(round: List<Message>): String? =
        round.first().parts.filterIsInstance<Part.Text>().joinToString(" ") { it.text }.replace('\n', ' ').trim().takeIf { it.isNotEmpty() }

    /**
     * Key points left after one step folding (no more than [budget] characters): what the model says at this step, and the text read in the tool's successful result
     * (Main text on the page, text on the screen, command output......; Positioning fields such as number and coordinates are not counted). None of them are empty or time-free.
     */
    private fun note(round: List<Message>, budget: Int): List<String> {
        val out = ArrayList<String>(2)
        var left = budget
        said(round)?.let { s ->
            val t = cut(s, minOf(SAID_LIMIT, budget / 2))
            out += "  said: $t"
            left -= t.length
        }
        val read = LinkedHashSet<String>()
        for (r in round.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()) {
            if (r.isError) continue
            val obj = parse(r.content)
            if (obj == null) r.content.replace('\n', ' ').trim().takeIf { it.isNotEmpty() }?.let(read::add)
            else if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull != false) collectText(obj, null, read)
        }
        if (read.isNotEmpty() && left > 0) out += "  read: " + cut(read.joinToString(" | "), left)
        return out
    }

    private fun collectText(e: JsonElement, key: String?, out: MutableSet<String>) {
        if (key in NOTE_SKIP_KEYS) return
        when (e) {
            is JsonPrimitive -> if (e.isString) e.content.replace('\n', ' ').trim().takeIf { t -> t.length >= 2 && t.any(Char::isLetterOrDigit) }?.let(out::add)
            is JsonArray -> e.forEach { collectText(it, key, out) }
            is JsonObject -> {
                // Element list on the screen ([ScreenElementTable]): Fields are recognized by column name
                val columns = (e["columns"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }
                val rows = e["rows"] as? JsonArray
                if (columns != null && rows != null) rows.forEach { row -> (row as? JsonArray)?.forEachIndexed { i, v -> collectText(v, columns.getOrNull(i), out) } }
                else e.forEach { (k, v) -> collectText(v, k, out) }
            }
        }
    }

    private fun cut(s: String, limit: Int) = if (s.length <= limit) s else s.takeWhole(limit) + "…"

    /** Context preserved by each turn when folding (references, skills, etc., see [ContextKind.pinned]). */
    private fun isPinnedContext(m: Message) = ContextBuilder.kindOf(m)?.pinned == true


    private fun line(step: Int, call: Part.ToolCall, round: List<Message>): String {
        val target = target(parse(call.argsJson))?.let { "(${clip(it)})" }.orEmpty()
        val result = round.firstNotNullOfOrNull { m ->
            m.parts.firstNotNullOfOrNull { (it as? Part.ToolResult)?.takeIf { r -> r.callId == call.id } }
        }
        // Screen readers leave screenshot numbers and can still be viewed with view_past_screens after folding
        // The screen with the operation result record also has a screenshot number; When no screen is present, the screen number attached after the action is displayed at the top of the results
        val shot = result?.let { parse(it.content) }?.let { o -> if (tools.verb(call.name) in OBSERVATIONS) o["screenshotId"] else (o["screen"] as? JsonObject)?.get("screenshotId") ?: o["screenshotId"] }
            ?.let { it as? JsonPrimitive }?.contentOrNull?.let { " #$it" }.orEmpty()
        return "Step $step ${clip(call.name)}$target$shot → ${outcome(result)}"
    }

    private fun outcome(r: Part.ToolResult?): String {
        r ?: return NO_RESULT
        val obj = parse(r.content)
        if (obj == null) {
            // Not JSON: If an error code is recognized when an error occurs, write the error code
            val code = r.content.trim().takeIf { CODE.matches(it) }
            return if (r.isError) code ?: FAILED else APPLIED
        }
        fun s(k: String) = (obj[k] as? JsonPrimitive)?.contentOrNull
        return when {
            // Only error codes are recognized; The explanatory text can be long or short, without a summary
            r.isError || (obj["ok"] as? JsonPrimitive)?.booleanOrNull == false -> (s("error") ?: s("reason"))?.takeIf { CODE.matches(it) } ?: FAILED
            (obj["changed"] as? JsonPrimitive)?.booleanOrNull == false -> UNCHANGED
            else -> APPLIED
        }
    }

    private fun target(args: JsonObject?): String? {
        args ?: return null
        TARGET_KEYS.forEach { k -> (args[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it } }
        val x = (args["x"] as? JsonPrimitive)?.contentOrNull
        val y = (args["y"] as? JsonPrimitive)?.contentOrNull
        return if (x != null && y != null) "$x,$y" else null
    }

    private fun clip(s: String): String {
        val one = s.replace('\n', ' ').trim()
        return if (one.length <= TARGET_LIMIT) one else one.takeWhole(TARGET_LIMIT) + "…"
    }

    private fun parse(json: String): JsonObject? = try {
        Json.parseToJsonElement(json.ifBlank { "{}" }) as? JsonObject
    } catch (e: SerializationException) {
        null
    }

    companion object {
        const val HEADER = "Earlier steps (compressed):"
        const val SUMMARY_REMINDER = "Only the latest user message is the current task, and the tools are still available; earlier user messages are for reference only."
        private const val SUMMARY_SOURCE = "earlier steps"
        const val AGGRESSIVE_KEEP = 6
        /**
         * When there is no actual usage available, estimate the ratio of the product to be calibrated. Roughly speaking, English and JSON are often undercut (the word splitter is even more fragmented), so it's better to press it earlier than to press it hard after being too long.
         */
        const val UNCALIBRATED_SCALE = 1.2
        private const val APPLIED = "applied"
        private const val UNCHANGED = "no change"
        private const val FAILED = "failed"
        private const val NO_RESULT = "no result"
        private const val TARGET_LIMIT = 20
        /** Key point total budget (characters) = compression target (token) divided by it, up to [NOTE_BUDGET_MAX]. */
        private const val NOTE_TARGET_SHARE = 10
        private const val NOTE_BUDGET_MAX = 12_000
        /** The upper and lower limits (characters) of each key point in each step. */
        private const val NOTE_STEP_MIN = 80
        private const val NOTE_STEP_MAX = 600
        private const val SAID_LIMIT = 200
        /** Fields like positioning, numbering, and ending: if not the content you read, you won't get to the point. */
        private val NOTE_SKIP_KEYS = setOf(
            "ok", "changed", "error", "reason", "recoverable", "exitCode", "snapshotId", "screenshotId", "base", "full",
            "ref", "id", "resourceId", "bounds", "class", "className", "role", "columns", "nextOffset", "imageId",
        )
        private val CODE = Regex("[a-z][a-z0-9_:]{0,63}")
        /** The results of returns, follow-ups, and confirmations (whether the answer was a tool result or a subsequent user message) are retained in full. */
        private val OBSERVATIONS = setOf(Verb.Observe, Verb.ListElements)
        private val PINNED_VERBS = setOf(Verb.HandToUser, Verb.AskUser, Verb.RequestConfirmation)
        private val TARGET_KEYS = listOf("target", "text", "package", "query", "direction", "key", "name", "ref", "seconds")
    }
}
