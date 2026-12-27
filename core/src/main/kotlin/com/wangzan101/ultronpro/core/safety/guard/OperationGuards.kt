package com.wangzan101.ultronpro.core.safety.guard

import com.wangzan101.ultronpro.core.prompt.Feedback
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.floor

enum class Severity(val wire: String) { Warn("warn"), Stop("stop") }

/**
 * Guard codes: Recognize the sender, stop instructions, stuck reminders, and timeline tags. [wire] is the name of the input tool result and run record, unchanged.
 */
enum class GuardCode(val wire: String) {
    /** Actions have no effect (the interface remains unchanged after moving). */
    NoProgress("no_progress"),
    /** Return to the same interface state. */
    SameState("same_state"),
    /** Circling between two or three interface states. */
    StateCycle("state_cycle"),
    /** Multiple consecutive actions without reaching the new state (only reminders, no stops). */
    NoNewState("no_new_state"),
    /** Read repeatedly when the page remains unchanged. */
    ReadLoop("read_loop"),
    /** Tool fails continuously. */
    TooManyFailures("too_many_failures"),
    /** The same command in the sandbox repeated as is still failed (see SandboxGuard). */
    SandboxLoop("sandbox_loop");

    companion object {
        /** to recognize [wire]; Does not recognize (written in older or newer versions) as null. */
        fun of(wire: String?): GuardCode? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * A conclusion from the guards. Reminder ([Severity.Warn]) with [[nudge]: A paragraph explaining where the stucks are and how many ways out there are (sent to the model); No one has stopped it.
 */
data class GuardVerdict(val code: GuardCode, val severity: Severity, val evidence: JsonObject, val nudge: String? = null) {
    fun toJson(): JsonObject = buildJsonObject {
        put("code", code.wire); put("severity", severity.wire); put("evidence", evidence)
        nudge?.let { put("nudge", it) }
    }
}

/** Stable serialization after key sorting ensures that parameter order does not affect signatures. */
private fun stable(e: JsonElement): String = when (e) {
    is JsonObject -> e.keys.sorted().joinToString(",", "{", "}") { "${JsonPrimitive(it)}:${stable(e[it]!!)}" }
    is JsonArray -> e.joinToString(",", "[", "]") { stable(it) }
    else -> e.toString()
}

private fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

private val SWIPE_KEYS = listOf("startX", "startY", "endX", "endY")

/** Action signature: Ignore reason, coordinate to the nearest 50, swipe only remembers direction. */
fun actionSignature(tool: String, args: JsonObject): String {
    val n = args.toMutableMap()
    n.remove("reason")
    val x = num(n["x"]); val y = num(n["y"])
    if (x != null && y != null) {
        n["x"] = JsonPrimitive(floor(x / 50).toLong())
        n["y"] = JsonPrimitive(floor(y / 50).toLong())
    }
    val s = SWIPE_KEYS.map { num(n[it]) }
    if (s.all { it != null }) {
        val dx = s[2]!! - s[0]!!; val dy = s[3]!! - s[1]!!
        val vertical = abs(dy) >= abs(dx)
        n["swipeDirection"] = JsonPrimitive("${if (vertical) "V" else "H"}${if ((if (vertical) dy else dx) < 0) "-" else "+"}")
        SWIPE_KEYS.forEach { n.remove(it) }
    }
    return "$tool|${stable(JsonObject(n))}"
}

/**
 * Each mission is assigned one Operation Guard. Only prompt and ultimately stop when the action truly has no effect, no new content is reread repeatedly, or the tool repeatedly fails.
 * The same click/scroll and the fingerprint of the interface you have seen do not necessarily mean stagnation; New pages or content reads will clear the No Progress count.
 */
class OperationGuards(private val stepBudget: Int? = null) {

    private var frameId: String? = null
    private var frameHash: Long? = null
    private var acted = false
    /** The previous action was marked as "effective" based on its actual effect: the next interface no longer repeats fingerprint recording. */
    private var effectNoted = false

    /** Number of consecutive actions without effect. */
    private var unchanged = 0
    private var unchangedWarnedAt = 0
    /** In the same round of ineffect, there were several times when the tree couldn't read the operation position; Scroll alone to the end without borrowing this evidence to stop early. */
    private var treeBlindActions = 0

    /** Each interface state visited (element table fingerprint). */
    private val seenStates = HashSet<Long>()
    /** Since the last time you entered a new state, the number of times you have returned to each state and the threshold you have been reminded of. */
    private val visits = HashMap<Long, Int>()
    private val visitsWarnedAt = HashMap<Long, Int>()
    /** The states seen sequentially (with different adjacent ones), and the most recent ones. */
    private val trail = ArrayDeque<Long>()
    private var cycleWarnedAt = 0
    /** Since the last time I entered the new state, I have performed a few movements. */
    private var sinceNewState = 0
    private var sinceNewWarnedAt = 0

    /** Task count; Each time the screen changes, [epoch] increments by one; the data counted for each reading paragraph is now void. */
    private val reads = GuardScope(canStop = true)
    /** Remember what you've read across pages; When returning to the same page, old content is not treated as new progress in the task. */
    private val taskReads = HashSet<Long>()
    private var epoch = 0

    private var consecutiveFailures = 0
    private var unrecoverableFailures = 0
    private val recentFailures = ArrayDeque<JsonObject>()

    var stop: GuardVerdict? = null
        private set
    val unchangedFrames: Int get() = unchanged
    var progressVersion: Long = 0
        private set

    /** Reminders include where the card is (guard.<code> The entry filled in [count]) and the way out; Those who call for a halt do not attach it. */
    private fun verdict(code: GuardCode, severity: Severity, evidence: JsonObject, count: Int, waysOut: Boolean = true, period: Int? = null): List<GuardVerdict> {
        val nudge = if (severity == Severity.Warn) listOfNotNull(
            if (period != null) Feedback.format(LEADS.getValue(code), "count" to count, "states" to period) else Feedback.format(LEADS.getValue(code), "count" to count),
            Feedback["guard.ways_out"].takeIf { waysOut },
        ).joinToString(" ") else null
        val v = GuardVerdict(code, severity, evidence, nudge)
        if (severity == Severity.Stop) stop = v
        return listOf(v)
    }

    private fun <T> ArrayDeque<T>.pushCapped(v: T, cap: Int = 10) { addLast(v); if (size > cap) removeFirst() }

    /** An action that changes the interface is about to be done. */
    fun noteAction() {
        acted = true
        effectNoted = false
        sinceNewState += 1
    }

    /**
     * The actual effect of the action report (effect kind, see core.uistate.EffectKind): no_effect Record "No effect" once,
     * If it clearly changes, changes apps, or changes pages, start over; Small local changes are also recalculated from scratch.
     * If there are two [treeBlind] in the same round without effect, it will be reminded first, and if the total number of times reaches three, it will stop: even the screen shows no visible change.
     * You shouldn't use the control tree to check the hidden state, nor should you keep trying coordinates. When there was only one empty tree evidence, he still took the regular stairs,
     * Do not treat previously unrelated scrolling or other ineffective actions as evidence of "injection not responding."
     */
    fun effect(kind: String, treeBlind: Boolean = false): List<GuardVerdict> {
        effectNoted = true
        when (kind) {
            NO_EFFECT -> {
                unchanged += 1
                if (treeBlind) treeBlindActions += 1
            }
            else -> { resetNoEffect(); return emptyList() }
        }
        return noProgress()
    }

    private fun resetNoEffect() {
        unchanged = 0
        unchangedWarnedAt = 0
        treeBlindActions = 0
    }

    private fun noProgress(): List<GuardVerdict> {
        if (treeBlindActions >= 2) {
            return verdict(GuardCode.NoProgress, if (unchanged >= 3) Severity.Stop else Severity.Warn, buildJsonObject {
                put("unchanged", unchanged); put("treeBlind", true); put("treeBlindActions", treeBlindActions)
            }, unchanged)
        }
        val rung = GuardRules.climb(unchanged, GuardRules.NO_EFFECT_LADDER, unchangedWarnedAt, canStop = true) ?: return emptyList()
        unchangedWarnedAt = rung.threshold
        return verdict(GuardCode.NoProgress, rung.severity, buildJsonObject { put("unchanged", unchanged) }, unchanged)
    }

    /**
     * The model receives an interface (read the interface or the result of an action), and [hash] is its fingerprint. Only "the interface remains the same after moving" is considered ineffective
     * (Actions that have already been applied will not be recorded repeatedly); Simply repeating it doesn't count. After the movement, you can see which state you reach to see how you return to the same state, circle around, or never reach the new state.
     */
    fun frame(id: String, hash: Long): List<GuardVerdict> {
        if (frameId == id) return emptyList()
        val same = frameHash == hash
        val didAct = acted
        val noted = effectNoted
        acted = false
        effectNoted = false
        frameId = id
        frameHash = hash
        val out = mutableListOf<GuardVerdict>()
        if (!same) {
            pageChanged()
            if (trail.lastOrNull() != hash) {
                trail.addLast(hash)
                while (trail.size > TRAIL_KEEP) trail.removeFirst()
            }
            if (seenStates.add(hash)) progress() else out += arrived(hash)
            out += cycle()
        }
        if (didAct && !noted) {
            if (same) { unchanged += 1; out += noProgress() } else resetNoEffect()
        }
        // The old interface itself cannot prove failure; it only prompts the model to evaluate whether there is new content or a change of route.
        if (didAct) out += noNewState()
        return out
    }

    /** After the action, return to a state that has already been reached. Said by [cycle] while in circles, no repeat here. */
    private fun arrived(hash: Long): List<GuardVerdict> {
        val n = (visits[hash] ?: 1) + 1
        visits[hash] = n
        if (GuardRules.cycle(trail.toList()) != null) return emptyList()
        val rung = GuardRules.climb(n, GuardRules.sameStateLadder(stepBudget), visitsWarnedAt[hash] ?: 0, canStop = true) ?: return emptyList()
        visitsWarnedAt[hash] = rung.threshold
        return verdict(GuardCode.SameState, rung.severity, buildJsonObject { put("visits", n) }, n)
    }

    private fun cycle(): List<GuardVerdict> {
        val c = GuardRules.cycle(trail.toList())
        if (c == null) { cycleWarnedAt = 0; return emptyList() }
        val rung = GuardRules.climb(c.rounds, GuardRules.cycleLadder(stepBudget), cycleWarnedAt, canStop = true) ?: return emptyList()
        cycleWarnedAt = rung.threshold
        return verdict(GuardCode.StateCycle, rung.severity, buildJsonObject { put("states", c.period); put("rounds", c.rounds) }, c.rounds, period = c.period)
    }

    private fun noNewState(): List<GuardVerdict> {
        val rung = GuardRules.climb(sinceNewState, GuardRules.noNewStateLadder(stepBudget), sinceNewWarnedAt, canStop = false) ?: return emptyList()
        sinceNewWarnedAt = rung.threshold
        return verdict(GuardCode.NoNewState, rung.severity, buildJsonObject { put("actions", sinceNewState) }, sinceNewState)
    }

    /**
     * Reading the screen at once/reading web pages/web scripts: Repeatedly reading without changing the screen or performing effective operations, but nothing new can be found (the item you are looking for is not on this page).
     * [fresh] True means you have read content you haven't read before (e.g., reading the entire page and changing the starting point), so it's not considered a reread.
     * Switching tools and scripts counts: the page hasn't changed, the answer is the current content on the page.
     * [window] Counts are counted separately within it (read in a single call to the page script), but not the count of the task.
     */
    fun read(tool: String, fresh: Boolean, window: GuardScope = reads, fingerprint: Long? = null): List<GuardVerdict> {
        if (fresh) {
            if (fingerprint == null || taskReads.add(fingerprint)) progress()
            return emptyList()
        }
        window.sync(epoch)
        window.rereads += 1
        val n = window.rereads
        val rung = GuardRules.climb(n, GuardRules.REREAD_LADDER, window.warnedAt, window.canStop) ?: return emptyList()
        window.warnedAt = rung.threshold
        return verdict(GuardCode.ReadLoop, rung.severity, buildJsonObject {
            put("tool", tool); put("rereadsOfUnchangedPage", n)
        }, n)
    }

    /** Is this the first time I've read the result since the last change in the image? */
    fun firstSeen(fingerprint: Long, window: GuardScope = reads): Boolean {
        window.sync(epoch)
        return window.seen.add(fingerprint)
    }

    /** The screen changes (or an effective operation is performed): previously read counts are no longer counted (all read counts are voided together). */
    fun pageChanged() {
        epoch += 1
    }

    private fun progress() {
        progressVersion += 1
        resetNoEffect()
        sinceNewState = 0
        sinceNewWarnedAt = 0
        if (stop?.code == GuardCode.NoProgress || stop?.code == GuardCode.ReadLoop) stop = null
    }

    fun result(tool: String, content: JsonObject, neutral: Boolean = false): List<GuardVerdict> {
        val ok = (content["ok"] as? JsonPrimitive)?.booleanOrNull
        val countsAsFailure = (content["counts_as_failure"] as? JsonPrimitive)?.booleanOrNull
        if (neutral || countsAsFailure == false || ok != false) {
            consecutiveFailures = 0
            unrecoverableFailures = 0
            return emptyList()
        }
        val recoverable = (content["recoverable"] as? JsonPrimitive)?.booleanOrNull != false
        consecutiveFailures += 1
        if (!recoverable) unrecoverableFailures += 1
        recentFailures.pushCapped(buildJsonObject {
            put("tool", tool); put("recoverable", recoverable)
            (content["error"] as? JsonPrimitive)?.takeIf { it.isString }?.let { put("error", it.content) }
        })
        val severity = GuardRules.failures(consecutiveFailures, unrecoverableFailures) ?: return emptyList()
        return verdict(GuardCode.TooManyFailures, severity, buildJsonObject {
            put("consecutive", consecutiveFailures)
            put("unrecoverable", unrecoverableFailures)
            put("recent", JsonArray(recentFailures.toList().takeLast(5)))
        }, consecutiveFailures, waysOut = consecutiveFailures >= GuardRules.FAILURE_WAYS_OUT || unrecoverableFailures > 0)
    }

    private companion object {
        const val NO_EFFECT = "no_effect"
        /** Record the most recent states (enough to see the longest circle safety net). */
        const val TRAIL_KEEP = 64

        /** The sentence at the beginning of each reminder that says where the stuck is: (prompts/feedback/tools.md). The sandbox guards are handled separately, not here. */
        val LEADS = mapOf(
            GuardCode.NoProgress to "guard.no_progress", GuardCode.SameState to "guard.same_state",
            GuardCode.StateCycle to "guard.state_cycle", GuardCode.NoNewState to "guard.no_new_state", GuardCode.ReadLoop to "guard.read_loop",
            GuardCode.TooManyFailures to "guard.too_many_failures",
        )
    }
}

/**
 * Count of one-segment reads: fingerprints of results read and the number of times pages remain unchanged.
 * [canStop] is false at most when the reminder is not aborted. The read count is voided and recounted when the screen changes ([OperationGuards.pageChanged]).
 */
class GuardScope(val canStop: Boolean) {
    internal val seen = HashSet<Long>()
    internal var rereads = 0
    internal var warnedAt = 0
    private var epoch = 0

    internal fun sync(now: Int) {
        if (now == epoch) return
        epoch = now
        seen.clear(); rereads = 0; warnedAt = 0
    }
}
