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
 * Guard code: Click it to identify the sender, stop instructions, stuck reminders, and timeline labels. [wire] is the name written into the tool results and running records, which remains unchanged.
 */
enum class GuardCode(val wire: String) {
    /** The action has no effect (the interface remains unchanged after the action). */
    NoProgress("no_progress"),
    /** Return to the same interface state. */
    SameState("same_state"),
    /** Circles between two or three interface states. */
    StateCycle("state_cycle"),
    /** Multiple consecutive actions have not reached the new state (only remind, not stop). */
    NoNewState("no_new_state"),
    /** Read repeatedly when the page has not changed. */
    ReadLoop("read_loop"),
    /** The tool fails continuously. */
    TooManyFailures("too_many_failures"),
    /** Repeating the same command in the sandbox still fails (see SandboxGuard). */
    SandboxLoop("sandbox_loop");

    companion object {
        /** Press [wire] to recognize; if not recognized (written in an older or newer version), it is null. */
        fun of(wire: String?): GuardCode? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * A conclusion from the guard. Reminder ([Severity.Warn]) with [nudge]: a paragraph that explains where the jam is and provides several ways out (sent to the model); there is no stop.
 */
data class GuardVerdict(val code: GuardCode, val severity: Severity, val evidence: JsonObject, val nudge: String? = null) {
    fun toJson(): JsonObject = buildJsonObject {
        put("code", code.wire); put("severity", severity.wire); put("evidence", evidence)
        nudge?.let { put("nudge", it) }
    }
}

/** Stable serialization after key sorting so that parameter order does not affect the signature. */
private fun stable(e: JsonElement): String = when (e) {
    is JsonObject -> e.keys.sorted().joinToString(",", "{", "}") { "${JsonPrimitive(it)}:${stable(e[it]!!)}" }
    is JsonArray -> e.joinToString(",", "[", "]") { stable(it) }
    else -> e.toString()
}

private fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

private val SWIPE_KEYS = listOf("startX", "startY", "endX", "endY")

/** Action signature: Ignore reason, coordinates are rounded to 50, and only the direction of sliding is recorded. */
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
 * One operational guard per mission. Only when the action really has no effect, repeated reading without new content, or the tool fails continuously will it be reminded and finally stopped.
 * Identical clicks/scrolls and already-seen interface fingerprints do not in themselves indicate stagnation; new pages or reads clear the no-progress count.
 */
class OperationGuards(private val stepBudget: Int? = null) {

    private var frameId: String? = null
    private var frameHash: Long? = null
    private var acted = false
    /** The last action has been recorded as "no effect" by the actual effect it reported: the subsequent interface is no longer duplicated by fingerprints. */
    private var effectNoted = false

    /** The number of consecutive actions that have no effect. */
    private var unchanged = 0
    private var unchangedWarnedAt = 0
    /** In the same round with no effect, there are several times when the tree cannot read the operation position; scrolling alone does not use this evidence to stop early. */
    private var treeBlindActions = 0

    /** Each interface state visited (element table fingerprint). */
    private val seenStates = HashSet<Long>()
    /** The number of times to return to each state and the threshold that has been reminded since the last time you visited the new state. */
    private val visits = HashMap<Long, Int>()
    private val visitsWarnedAt = HashMap<Long, Int>()
    /** The states seen successively (adjacent ones are different), the most recent ones. */
    private val trail = ArrayDeque<Long>()
    private var cycleWarnedAt = 0
    /** Several actions have been taken since the last time the new state was reached. */
    private var sinceNewState = 0
    private var sinceNewWarnedAt = 0

    /** The count of the task; every time the screen changes [epoch], it is incremented by one, and the count data read in each section is invalid. */
    private val reads = GuardScope(canStop = true)
    /** Remember what you have read across pages; do not treat old content as new task progress when returning to the same page. */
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

    /** The reminder attaches where the card is (guard.<code>, fill in [count]) and the way out; the stop is not attached. */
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

    /** An action that will change the interface is done. */
    fun noteAction() {
        acted = true
        effectNoted = false
        sinceNewState += 1
    }

    /**
     * The actual effects of the action are reported (kind for effect, see core.uistate.EffectKind): no_effect has "no effect" once, and the action is not effective
     * If there is an obvious change, if you change the app or change the page, then start from scratch; if there are any minor changes, you will also need to start from scratch.
     * If there are two [treeBlind] ineffectiveness in the same round, be reminded first, and stop when the total number reaches three times: there is no visible change in the screen.
     * You can neither use the control tree to check the hidden state, nor should you keep trying changing coordinates. When there was only one empty tree evidence, I still took the ordinary stairs.
     * The lack of results in the previously unrelated rolling is not supported by the "injection of non-responsible" .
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
     * The model has an interface (reading the interface, or the action results), and [hash] is its fingerprints. Only if the interface is the same after moving, it is not working
     * (If the action has already reported the effect, it will not be repeated); simply watching it repeatedly does not count. Which state is reached after the action is also used to check back to the same state, go around in circles, and never reach a new state.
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
        // The old interface cannot prove failure by itself, but merely reminds the model to assess whether there is a new content or a new route.
        if (didAct) out += noNewState()
        return out
    }

    /** Return to a state that has been reached after the action. When going in a circle, it is said by [cycle], which will not be repeated here. */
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
     * Reading the screen/reading the webpage/webpage script at one time: reading repeatedly when the screen does not change and no effective operations are performed, and no new things can be read (the thing you are looking for is not on this page).
     * If [fresh] is true, it means that you have read content that you have not read before (such as reading the entire page and changing the starting point), and it does not count as re-reading.
     * It doesn’t matter if you change the tool or read the script: the page has not changed, the answer is what is existing on the page.
     * [window] If given, it will be counted separately (read in one call of the page script), and the count of the task will not move.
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

    /** Is this read result the first time it has been read since the last change of the screen. */
    fun firstSeen(fingerprint: Long, window: GuardScope = reads): Boolean {
        window.sync(epoch)
        return window.seen.add(fingerprint)
    }

    /** The screen has changed (or a valid operation has been performed): previously read counts are no longer counted (all read counts are invalidated together). */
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
        /** Remember the recent status (enough to see the longest circle safety net). */
        const val TRAIL_KEEP = 64

        /** The sentence at the beginning of each reminder saying where the card is (prompts/feedback/tools.md). The guards of the sandbox are a separate matter, not here. */
        val LEADS = mapOf(
            GuardCode.NoProgress to "guard.no_progress", GuardCode.SameState to "guard.same_state",
            GuardCode.StateCycle to "guard.state_cycle", GuardCode.NoNewState to "guard.no_new_state", GuardCode.ReadLoop to "guard.read_loop",
            GuardCode.TooManyFailures to "guard.too_many_failures",
        )
    }
}

/**
 * Count of a section of reading: the number of times the result fingerprint has been read and the page that has not changed has been read again.
 * When [canStop] is false, the maximum number of reminders is that the task will not be stopped. The read count is invalidated and recalculated when the screen changes ([OperationGuards.pageChanged]).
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
