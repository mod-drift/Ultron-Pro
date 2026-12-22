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

/** [estimate]: Rough estimate (uncalibrated) of the token of [messages], which will be used to compare with the actual usage after it is issued. [rewritten]: Whether the request prefix has been rewritten this time. */
data class Compressed(
    val messages: List<Message>,
    val foldedSteps: Int,
    val estimate: Int = TokenEstimate.of(messages),
    val rewritten: Boolean = false,
)

/**
 * The request is partitioned by cache: Area 0 system prompts and tools (unchanged within the task) → Area 1 deployment context (only written once) → Area 2 history (only appended) → Area 3 tail
 * (The result of this step, screen, runtime status). The service provider caches by prefix, so messages that have been sent are usually sent again as they are.
 *
 * Only compress once when the size of the entire request ([UsageMeter]: the latest actual usage + subsequent estimates) exceeds the trigger point ([ContextLimits.trigger]):
 * First shorten the old results and images before the most recent [keepRecent] tool round-trips
 * ([HistoryPruner.prune]) More than folding these trips into a definitive summary of "pre-steps" (non-modular model); mission originals, interventions, references,
 * There is no compromise in the back and forth between surrender and questioning. The compression should be below [ContextLimits.target] (if it cannot be compressed, use the smallest level that can be compressed),
 * Subsequent requests = the result of this compression + subsequent appended messages, only appended until the trigger point is crossed again (at least one more [ContextLimits.margin] will be added after compression).
 * Round trip deletion of the entire segment, the pairing of the call and the result is always complete.
 * Only a copy is returned, the entire history of the caller remains unchanged. An example of a task; status is separated by context size.
 *
 * Each step of the summary is a line of action ending, and the following is a description of the following and the main points that are read out (extracts from the text in the tool results)
 * The sum of the key points does not exceed the total budget ([noteBudget]) determined by the context. Long tasks such as page-by-page collection and price comparison can still be read after being folded.
 * [diffScreens]: Action result with difference screen (inlineScreen).
 */
class ContextCompressor(
    /** Check the action performed by the called tool name. */
    private val tools: ToolIndex,
    private val keepRecent: Int = 12,
    private val diffScreens: Boolean = false,
    private val triggerOverride: Int? = null,
    /** Triggered by round number: When the round trip of the living tool exceeds [keepRecent] + [foldEvery], the earliest one is folded into the summary (null=not by round number, only by size, that is, the current situation). */
    private val foldEvery: Int? = null,
    /** The response limit ([Capabilities.maxOutputTokens]) specified in the model information; the setting of the output in the context is based on it; see [ContextLimits.of]. */
    private val maxOutput: Int? = null,
) {
    /** The "real / rough estimate" ratio: smooth updates ([TokenEstimate.calibrated]) every time you return with a measure; only when you compress, and to what level, do not change the content. */
    private var observed: Double? = null
    /**
     * Estimate the ratio of the multiplication. The actual usage is only used to increase this conservative lower limit, and subsequent increments are not underestimated:
     * The usage of ordinary prompt words is low, which does not mean that the punctuation-dense JSON appended later will have the same character/token ratio.
     */
    internal val scale: Double get() = observed?.coerceAtLeast(UNCALIBRATED_SCALE) ?: UNCALIBRATED_SCALE

    /** The last compression: the beginning of the complete history it covers [covered], the compressed [base] (rough estimate [estimate]); [aggressive]: compressed according to the model to report the super long level. */
    private class View(val covered: List<Message>, val base: List<Message>, val folded: Int, val aggressive: Boolean) {
        val estimate = TokenEstimate.of(base)
    }
    private val views = HashMap<Int, View>()

    /** After a request is sent: [estimated] is the rough estimate of the request (including fixed overhead), [actual] is the input token reported by the service provider. */
    fun calibrate(estimated: Int, actual: Int) {
        observed = TokenEstimate.calibrated(observed, estimated, actual)
    }

    /** New task: Clear compression status (retain calibration ratio, same model). */
    fun forget() = views.clear()

    private fun tokens(ms: List<Message>) = TokenEstimate.of(ms) * scale

    /** The message that will actually be sent after the last compression (complete history without compression); the caller calculates the current context size based on this. */
    fun current(history: List<Message>, contextTokens: Int): List<Message> =
        sent(valid(views[contextTokens], history), history)

    /**
     * [currentTokens]: The size of the entire request (including fixed overhead, see [UsageMeter]); when null, add [current] plus [fixedOverhead] for full estimation. Compression does not occur until the trigger point is crossed.
     * [aggressive]: The model has reported that the context is too long, no estimation is performed, and only the most recent [AGGRESSIVE_KEEP] round-trips are pressed (only appended after that).
     * [fixedOverhead]: Estimates of the parts (basic prompt words, tool definitions) that must be sent every time but are not in [history] (without multiplying the ratio);
     * Only used when estimating the entire request and calculating how much the message can occupy. The trigger point itself does not deduct it.
     * [maxImages]: The maximum number of images the service provider can receive in one request (the images that have been sent are usually not replaced with placeholders, and the earliest ones will be replaced if they exceed this limit).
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
        // Return: at least one margin after compression, and no more than every step of history without a trigger point; no more than every step of the available window, no more than every step of the process
        val trigger = view?.let {
            maxOf(limits.trigger, UsageMeter.estimate(it.estimate + fixedOverhead, scale) + limits.margin).coerceAtMost(limits.usable)
        } ?: limits.trigger
        val compact = (last != null && view == null) || (aggressive && view?.aggressive != true) || size > trigger
        // (a) Wheel trigger: only for historical length control. The size is not excessive, the model is not overstated, only the first excess round and round is translated into summary (see [foldEvery]);
        // The size of / follows the same steps as the one below. The compression returns to the keepRecent wheel, and only adds it until it is fully replenished (serve, not press every step).
        val roundOver = foldEvery != null && toolRounds(sent) > keepRecent + foldEvery
        if (!compact && !roundOver) return Compressed(HistoryPruner.limitImages(sent, maxImages), view?.folded ?: 0)
        val next = if (compact) compact(history, limits, fixedOverhead, aggressive) else foldToRecent(history, limits)
        views[contextTokens] = next
        return Compressed(HistoryPruner.limitImages(next.base, maxImages), next.folded, rewritten = true)
    }

    /**
     * The model reports that the context is too long: press the first level again from the complete history (the history has become longer since the last hard press and the press is heavy).
     * If the pressed one is smaller than the one just sent, replace it and return true (the caller resends it accordingly); if it is the same size, it means that it cannot be pressed, so return false.
     */
    fun overflow(history: List<Message>, contextTokens: Int, fixedOverhead: Int = 0): Boolean {
        val current = sent(valid(views[contextTokens], history), history)
        val next = compact(history, ContextLimits.of(contextTokens, triggerOverride, maxOutput), fixedOverhead, aggressive = true)
        if (next.estimate >= TokenEstimate.of(current)) return false
        views[contextTokens] = next
        return true
    }

    /** Use the history covered by compression only if it has not been changed; otherwise (it will not happen in the normal process) re-compress. */
    private fun valid(v: View?, history: List<Message>) = v?.takeIf { it.covered.size <= history.size && history.subList(0, it.covered.size) == it.covered }

    /** Always copy: The history of the caller will be added later. */
    private fun sent(view: View?, history: List<Message>) =
        if (view == null) history.toList() else view.base + history.subList(view.covered.size, history.size)

    /**
     * One compression, from light to heavy, choose the first one so that the entire request is compressed below [ContextLimits.target] (if it cannot be compressed, take the heaviest one):
     * Only shorten the old results before the most recent [keepRecent] round trip → fold them into the summary → leave only the most recent round trip as is, and shorten the rest before folding them,
     * The round trips left as they are are [keepRecent], [AGGRESSIVE_KEEP], and 1 time. When the model reports an excessive length, it starts from [AGGRESSIVE_KEEP].
     * When the heaviest level of the entire request still exceeds [ContextLimits.usable] (the latest result itself is too large), shorten the large results starting from the latest until they can fit.
     * The comparison is the message estimate: the target and available windows are first deducted from the fixed overhead (the same ratio), and the fixed overhead is only calculated this time.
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
        // Copy: When nothing is down, chosen may be the one that's going to add to the caller's history
        return View(history.toList(), chosen.messages.toList(), chosen.foldedSteps, aggressive)
    }

    /** Just to control the number of rounds: the size is not exceeded, the model is not reported to be too long, the earliest exceeded round trip is folded into the summary, and the most recent [keepRecent] ones are left as they are (no shortening of the entire segment according to the target, nor changing to a higher gear). */
    private fun foldToRecent(history: List<Message>, limits: ContextLimits): View {
        val pruned = HistoryPruner.prune(history, tools, HistoryPruner.Cut(keepRecent))
        val folded = fold(pruned, history, keepRecent, aggressive = false, noteBudget(limits))
        return View(history.toList(), folded.messages.toList(), folded.foldedSteps, aggressive = false)
    }

    /** The number of round-trips for tool calls initiated by the model in a message (the collapsed summary does not count if there are no tool calls). */
    private fun toolRounds(ms: List<Message>) = ms.count { it.role == Role.Assistant && it.parts.any { p -> p is Part.ToolCall } }

    /** The total character budget for the "reading points" in the fold summary: follows the compression target (only a small part of it, compression is on the way), and there are ceilings for large windows. */
    private fun noteBudget(limits: ContextLimits) = (limits.target / NOTE_TARGET_SHARE).coerceIn(0, NOTE_BUDGET_MAX)

    /** [full]: Unshortened complete history (corresponding to [pruned] one by one), the key points are taken from here; [notes]: The total character budget of the key points. */
    private fun fold(pruned: List<Message>, full: List<Message>, keep: Int, aggressive: Boolean, notes: Int): Compressed {
        // A round trip = one assistant message and the messages after it and before the next assistant message; the previous one is the beginning (task original words, standards, etc.)
        val starts = pruned.indices.filter { pruned[it].role == Role.Assistant }
        if (starts.isEmpty()) return Compressed(pruned, 0)
        val toolStarts = starts.filter { i -> pruned[i].parts.any { it is Part.ToolCall } }
        if (toolStarts.size <= keep) return Compressed(pruned, 0)
        val cut = toolStarts[toolStarts.size - keep]
        // (a) Action from screen: the last full reading screen before the folding of the boundary is intact, with most of the differences left being followed by it (the difference between readings has been changed to place at shorter times; the discount is applied when the pressure is severe and the dispenser is subsequently fully distributed);
        val rounds = starts.mapIndexed { k, start -> pruned.subList(start, starts.getOrElse(k + 1) { pruned.size }) }
        val screenRounds = rounds.map(::screenKind)
        val before = starts.count { it < cut }
        // When you left the screen on the way to and from the border, you could see it
        val anchor = if (aggressive || !diffScreens || selfContained(pruned.subList(cut, pruned.size))) -1
            else (0 until before).lastOrNull { screenRounds[it] == ScreenKind.FULL } ?: -1

        val out = ArrayList<Message>(pruned.subList(0, starts.first()))
        // The main budget is divided equally into folding steps; only the most recent steps are written when more steps are not divided by [NOTE_STEP_MIN]
        val calls = (0 until before).count { rounds[it].first().parts.firstActionCall() != null }
        val perStep = if (calls == 0) 0 else (notes / calls).coerceIn(NOTE_STEP_MIN, NOTE_STEP_MAX)
        val noted = if (calls == 0) 0 else minOf(calls, notes / perStep)
        var ordinal = 0
        // Each successive round trip is summarized in the same place as the previous segment; the intermediate round is separated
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
            // At most one action can be executed in one round, but the task_progress mistakenly written as a call may be ranked before it:
            // If you want to keep it, you can fold it with the user's answer.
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

    /** Is there any screen in the result of this round: the complete element list of observe/list_elements or if screen.full is true, the full amount will be counted, and the remaining screen will be counted as the difference. */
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
     * The screens in [kept] are understandable without relying on earlier screen reading: there is at least one screen that has not been shortened, and the base of each difference (`base`) is also included.
     * According to the base pair, the respective difference chains of the mobile phone and the web page are counted; the screen shortened to a placeholder is not counted (the model cannot see its content).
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

    /** What the model said this round. */
    private fun said(round: List<Message>): String? =
        round.first().parts.filterIsInstance<Part.Text>().joinToString(" ") { it.text }.replace('\n', ' ').trim().takeIf { it.isNotEmpty() }

    /**
     * The key points left after one step of folding (no more than [budget] characters): what the model said in this step, and the text read in the successful tool result of this step
     * (Page text, text on the screen, command output...; positioning fields such as numbers and coordinates are not counted). None are empty.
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
                // Table of elements ([ScreenElementTable]): Listed as field
                val columns = (e["columns"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }
                val rows = e["rows"] as? JsonArray
                if (columns != null && rows != null) rows.forEach { row -> (row as? JsonArray)?.forEachIndexed { i, v -> collectText(v, columns.getOrNull(i), out) } }
                else e.forEach { (k, v) -> collectText(v, k, out) }
            }
        }
    }

    private fun cut(s: String, limit: Int) = if (s.length <= limit) s else s.takeWhole(limit) + "…"

    /** The context retained with the round when folded (references, skills, etc., see [ContextKind.pinned]). */
    private fun isPinnedContext(m: Message) = ContextBuilder.kindOf(m)?.pinned == true


    private fun line(step: Int, call: Part.ToolCall, round: List<Message>): String {
        val target = target(parse(call.argsJson))?.let { "(${clip(it)})" }.orEmpty()
        val result = round.firstNotNullOfOrNull { m ->
            m.parts.firstNotNullOfOrNull { (it as? Part.ToolResult)?.takeIf { r -> r.callId == call.id } }
        }
        // The screen leaves a screen number and folds it back with view_past_screens
        // The screen (screen) that writes the results of the operation also has a screen number; the image number attached to the action without the screen is on the top of the result
        val shot = result?.let { parse(it.content) }?.let { o -> if (tools.verb(call.name) in OBSERVATIONS) o["screenshotId"] else (o["screen"] as? JsonObject)?.get("screenshotId") ?: o["screenshotId"] }
            ?.let { it as? JsonPrimitive }?.contentOrNull?.let { " #$it" }.orEmpty()
        return "Step $step ${clip(call.name)}$target$shot → ${outcome(result)}"
    }

    private fun outcome(r: Part.ToolResult?): String {
        r ?: return NO_RESULT
        val obj = parse(r.content)
        if (obj == null) {
            // Not JSON: If you can recognize the error code when an error occurs, write the error code
            val code = r.content.trim().takeIf { CODE.matches(it) }
            return if (r.isError) code ?: FAILED else APPLIED
        }
        fun s(k: String) = (obj[k] as? JsonPrimitive)?.contentOrNull
        return when {
            // Only recognize the wrong code; description text is long and short, and not summarized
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
         * Estimated multiplication ratio when there is no actual dosage to calibrate. A rough estimate is that English and JSON are often too small (the tokenizer cuts them into smaller pieces). It is better to press them earlier than to press them too long first and then press them hard.
         */
        const val UNCALIBRATED_SCALE = 1.2
        private const val APPLIED = "applied"
        private const val UNCHANGED = "no change"
        private const val FAILED = "failed"
        private const val NO_RESULT = "no result"
        private const val TARGET_LIMIT = 20
        /** Total budget of points (chars) = compression target (token) divided by it, up to [NOTE_BUDGET_MAX]. */
        private const val NOTE_TARGET_SHARE = 10
        private const val NOTE_BUDGET_MAX = 12_000
        /** The upper and lower limits of each step (characters). */
        private const val NOTE_STEP_MIN = 80
        private const val NOTE_STEP_MAX = 600
        private const val SAID_LIMIT = 200
        /** Fields such as positioning, numbering, and ending: they are not the content read and do not enter the main points. */
        private val NOTE_SKIP_KEYS = setOf(
            "ok", "changed", "error", "reason", "recoverable", "exitCode", "snapshotId", "screenshotId", "base", "full",
            "ref", "id", "resourceId", "bounds", "class", "className", "role", "columns", "nextOffset", "imageId",
        )
        private val CODE = Regex("[a-z][a-z0-9_:]{0,63}")
        /** The results of return, follow-up and confirmation (whether the answer is a tool result or a subsequent user message) are retained in the entire section. */
        private val OBSERVATIONS = setOf(Verb.Observe, Verb.ListElements)
        private val PINNED_VERBS = setOf(Verb.HandToUser, Verb.AskUser, Verb.RequestConfirmation)
        private val TARGET_KEYS = listOf("target", "text", "package", "query", "direction", "key", "name", "ref", "seconds")
    }
}
