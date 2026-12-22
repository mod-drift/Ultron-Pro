package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.cap.web.KeptPage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural
import com.wangzan101.ultronpro.task.ConfirmationCopy
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.chat.ui.Exchange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The three-choice "suspensive capsule" in the settings; the name is the default "showing" (which can be activated by clicking on the screen) when it is not recognized (without any previous version). */
enum class CapsuleMode {
    Off, DuringTasks, Always;

    companion object {
        val DEFAULT = Always
        fun parse(name: String?): CapsuleMode = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** The opacity of a capsule after resting; the slider only stops at these four levels, and the percentage is stored in the setting. */
enum class CapsuleIdleOpacity(val percent: Int) {
    P20(20), P40(40), P70(70), P100(100);

    val alpha: Float get() = percent / 100f

    companion object {
        val DEFAULT = P40
        fun snap(percent: Int): CapsuleIdleOpacity = entries.minBy { kotlin.math.abs(it.percent - percent) }
        fun parse(percent: Int): CapsuleIdleOpacity = entries.firstOrNull { it.percent == percent } ?: DEFAULT
    }
}

/** The overall zoom level of the expanded capsule card; the slider only stops at these four levels, and the storage percentage is set (85 = 0.85×). Scale only expanded cards,
 * The collapsed capsule, capsule bar and hold-to-talk panel will not change accordingly. */
enum class CapsuleCardScale(val percent: Int) {
    Small(85), Normal(100), Large(115), XLarge(130);

    val factor: Float get() = percent / 100f

    /**
     * The width of the card before scaling (standard dp): the card content is enlarged and rendered according to [factor], so the upper limit is divided back to [factor],
     * No slotting is more than "screen width -24dp", not less than 240dp, and the same level as the stylized stint.
     */
    fun width(screenWidthDp: Int): Dp = minOf(CardWidth, ((screenWidthDp - 24) / factor).coerceAtLeast(240f / factor).dp)

    companion object {
        val DEFAULT = Normal
        fun parse(percent: Int): CapsuleCardScale = entries.firstOrNull { it.percent == percent } ?: DEFAULT
    }
}

/** The width of the card in standard mode; see [CapsuleCardScale.width] for enlarged and reduced files. */
val CardWidth = 322.dp

/**
 * What a task looks like at the moment: number ([TaskRun.key]), dialogue, status, and the step of taking over;
 * The card also needs its goal [goal] and what this question and answer looks like at the moment [exchange] (steps, what you are asked to do, results, and the same push method as the conversation page).
 * [queueAhead]/[queueBehind] refers to how many items it has before and after it is in the takeover team (the main screen can only hand over one App at a time); when it is not in the team or unknown, [queueAhead] is -1,
 * At this time, it is calculated according to the order in which it starts to wait for takeover. [runId] is its running record (the round recorded in the conversation has the same number; it is null when the recording has not been started).
 * [onScreen] is that it is operating a screen at the moment: it has its own virtual screen ([com.wangzan101.ultronpro.task.TaskRun.displayId] is not -1),
 * Or you are using the built-in browser ([com.wangzan101.ultronpro.task.TaskRun.webOpen]); the card selects a task card or a conversation card accordingly.
 * [steers] refers to the interjection and destination ([com.wangzan101.ultronpro.task.TaskRun.steers]). The back and forth of the dialogue card is followed by the original words.
 */
data class CapsuleRun(
    val key: String,
    val conversationId: String,
    val state: TaskState,
    val stage: Takeover.Stage = Takeover.Stage.None,
    val goal: String = "",
    val exchange: Exchange? = null,
    val queueAhead: Int = -1,
    val queueBehind: Int = 0,
    val runId: String? = null,
    val onScreen: Boolean = false,
    val steers: List<SteerNote> = emptyList(),
)

/**
 * All inputs that determine what the capsule displays: Tasks ([runs], with a new end and a final state), switches, and ULTRON-PRO's own interface is not in front,
 * The screen is on and unlocked, the accessibility service is running and the overlay can be drawn, whether the card is expanded ([cardOpen]), and the page left running in the background after the task is completed ([kept]).
 */
data class CapsuleInputs(
    val runs: List<CapsuleRun>,
    val mode: CapsuleMode,
    val ultronproInForeground: Boolean,
    val screenInteractive: Boolean,
    val serviceAvailable: Boolean,
    val cardOpen: Boolean = false,
    val kept: KeptPage? = null,
    val fullscreen: Boolean = false,
    /** The number of items that the active ability is judged to be worth reminding and that the user has not seen in the reminder list (only the number, without any words in the notification). */
    val notices: Int = 0,
    /** The conversation currently open by the user in ULTRON-PRO (see [com.wangzan101.ultronpro.chat.CurrentChat]); it is only viewed when [ultronproInForeground]. */
    val viewing: String? = null,
)

/** The capsule's status, from high to low, according to priority (as shown first by [ordinal]); [Idle] is an icon that is not available when "showing all the time". */
enum class CapsuleKind {
    HandedOver, NeedTakeover, NeedConfirm, NeedAnswer,
    /** Asks you to move your hand on the phone (such as selecting one in the system selection box), and it will automatically continue after you move. */
    NeedStep,
    Held, Running, Done, Failed, Cancelled,
    /** No missions are running, and the page left after the mission is over is running backstage ( "backstage web pages running", green point). */
    KeptPage,
    /** When there is nothing else, there are notifications that are worthy of reminder and have not been seen yet: there is a number in the corner of the idle icon, click to open the reminder list. No expansion, no writing. */
    Notice,
    Idle;

    /** I want you to process it (the capsule turns orange). The App has been handed over to you ([HandedOver]) is the one at the top and does not count. */
    val needsYou: Boolean get() = this == NeedTakeover || this == NeedConfirm || this == NeedAnswer || this == NeedStep

    /** It’s not over yet (running, waiting for you, etc.); [KeptPage], [Notice], [Idle] do not count. */
    val active: Boolean get() = this != Done && this != Failed && this != Cancelled && this != KeptPage && this != Notice && this != Idle
}

sealed interface CapsuleView {
    data object Hidden : CapsuleView

    /**
     * The following is a list of the lines in which the capsules (or "you're dealing with"): [text] is the line ("Ns") and [detail] is only available when [CapsuleKind.HandedOver] is in the first place
     * is the small print below that. [count] is the number of tasks in progress ([CapsuleKind.Notice] is the number of reminders that have not been read yet), [needCount] is the number of tasks that you need to process.
     * [runKey]/[conversationId] is what the capsule said. Usually it is an ULTRON-PRO icon (the status is drawn on the circle and corner mark),
     * [pill] expands into a capsule with this line of text (when you have just finished processing something you need to do). When [widthEpoch] remains unchanged, the capsule only becomes wider but not narrower.
     * Changed (changed status or changed one thing) and reset the width.
     */
    data class Shown(
        val kind: CapsuleKind,
        val text: String,
        val detail: String? = null,
        val count: Int = 0,
        val needCount: Int = 0,
        val runKey: String? = null,
        val conversationId: String? = null,
        val pill: Boolean = false,
        val widthEpoch: Int = 0,
    ) : CapsuleView
}

/**
 * Pure logic of the capsule: every time the input changes (or reaches [nextChangeAt]), call [update] to get what should be displayed at the moment. Rules:
 * - Not to show: switch-off, accessibility is not available, ULTRON-PRO ' s own interface is on the front desk, on screen or locked;
 * - Showing only the most important thing at once, see [CapsuleKind] as a priority; several things are written "Ns", with oranges, "1s, 2s, "and you are handling 2s";
 * - Usually it is an icon: when running, etc., it only changes on the circle and corner icon, and does not expand after changing one step;
 * - When there is something for you to deal with and the user has not seen it in the card, it expands into a capsule and stays there until the card is opened or the thing no longer requires you;
 * The few things you see when you open the card (the same thing, the same wait) are recorded as seen. After you put them away, they return to one (orange), and they will be expanded when new ones come;
 * - / failed. / has stopped starting with the start of the [PILL_MS], then tumbling back to a pointer with the result, stopping the [LINGER_MS] and disappearing (returning the icon when "showing");
 *   The "Look at the Results" portal in the missing fan was kept until the user saw it (see [unseen]);
 * What you see in the card is directly one; when the card is unfolded, the clock is stopped during this period: the result the user is looking at will not be taken away, and the remaining time will be continued after putting away the card;
 * What disappears after stopping will not come back (it does not count if it is listed after the caller); when the dialogue is deleted ([forget]), its completed task disappears immediately;
 * - No mission, no results, and the page left after the mission was running backstage, and was stopped as "backstage web pages" (the switch was never shown), but it was not shown
 * Notification only);
 * - When there is nothing else, when the switch is "presented all the time", the notice that is not yet read is written on the icons, and it is not open and timed;
 * - When changing sentences within the same thing and the same state, stop at least [MIN_SENTENCE_MS] for each sentence. During this period, only the last sentence will be left; change immediately when the state or thing is changed.
 * See [cardRuns] for the order in which cards are selected.
 * [reasonLabel] Replace the takeover reason (login, etc.) with a human-readable name. If not recognized, it will be null. The time is given by the caller, and a fake clock is used in the test.
 */
class CapsuleModel(private val reasonLabel: (String) -> String? = { null }) {
    private class Ended(val run: CapsuleRun, val at: Long)

    /** The one thing you are waiting for at the moment: the same thing, the same state, and the same takeover stage are considered the same. */
    private data class Mark(val key: String, val state: TaskState, val stage: Takeover.Stage)

    /** The moment when each task first appears: the same time, the time is displayed on the card. */
    private val firstSeen = HashMap<String, Long>()
    private val ended = HashMap<String, Ended>()
    /** Ended tasks that are removed after stopping or deleting the dialogue: they will not be recorded as [ended] if the caller is still listed; they will be forgotten if the caller is no longer listed. */
    private val dropped = HashSet<String>()
    /** Tasks that are waiting to be taken over or have already been taken over, according to the order in which they are started: the main screen will only hand in one at a time, and the one in front will be processed first. */
    private val takeoverSince = LinkedHashMap<String, Long>()
    /** What the user has seen in the card requires you to process and the result: no longer expands into a capsule. */
    private val seen = HashSet<Mark>()
    /**
     * The results have been completed, not seen by the users, and the most recently concluded, [UNSEEN_KEEP]: once the capsule has stopped to look like another, the fan has its "see the results" portal.
     * Remove it when you view the conversation in the card, open the conversation in ULTRON-PRO ([viewed]), delete the conversation ([forget]), or close the capsule.
     */
    private val unseenRuns = ArrayList<CapsuleRun>()
    /** The moment when the card is expanded; tasks that end while the card is expanded will not count down. */
    private var frozenSince: Long? = null
    private var lastRuns: List<CapsuleRun> = emptyList()

    private var shownIdentity: Triple<CapsuleKind, String?, Boolean>? = null
    private var shownText: String? = null
    private var shownAt = 0L
    private var epoch = 0

    /** When the input does not change, the output will change next time (waiting for the sentence to be changed, shrinking one and disappearing after finishing); if not, it is null. */
    var nextChangeAt: Long? = null
        private set

    fun update(inputs: CapsuleInputs, now: Long): CapsuleView {
        nextChangeAt = null
        lastRuns = inputs.runs
        val keys = inputs.runs.map { it.key }.toSet()
        inputs.runs.forEach { firstSeen.getOrPut(it.key) { now } }
        if (inputs.cardOpen) {
            if (frozenSince == null) frozenSince = now
        } else frozenSince?.let { since ->
            // Collecting cards: not counting the time of the roll-out, and the end of the mission goes on the rest of the time
            val paused = now - since
            ended.replaceAll { _, e -> Ended(e.run, e.at + paused) }
            frozenSince = null
        }
        dropped.retainAll(keys)
        inputs.runs.filter { it.state.ended() && it.key !in dropped && it.key !in ended }.forEach {
            ended[it.key] = Ended(it, frozenSince ?: now)
            // The new ones are at the top, and the old ones are out of control
            unseenRuns.removeAll { u -> u.key == it.key }
            unseenRuns.add(0, it)
            while (unseenRuns.size > UNSEEN_KEEP) unseenRuns.removeAt(unseenRuns.lastIndex)
        }
        // After closing the capsule: the remaining result entries will be cleared together; if you open that dialogue in ULTRON-PRO, you will have seen it.
        if (inputs.mode == CapsuleMode.Off) unseenRuns.clear()
        if (inputs.ultronproInForeground) inputs.viewing?.let(::viewed)
        if (frozenSince == null) drop(ended.filterValues { now - it.at >= LINGER_MS }.keys)
        firstSeen.keys.retainAll(keys + ended.keys)
        val waiting = inputs.runs.filter { it.state is TaskState.WaitingTakeover && it.stage != Takeover.Stage.None }.map { it.key }
        takeoverSince.keys.retainAll(waiting.toSet())
        waiting.forEach { takeoverSince.getOrPut(it) { now } }
        // All that I've seen is the one that's left; the cards are open and you're supposed to handle and the results are all there is to see
        val marks = needMarks(inputs.runs) + ended.values.map { it.run.mark() }
        seen.retainAll(marks)
        if (inputs.cardOpen) seen += marks

        if (inputs.mode == CapsuleMode.Off || !inputs.serviceAvailable || inputs.fullscreen || inputs.ultronproInForeground || !inputs.screenInteractive) {
            // Show the newest line when it comes back, not the last one
            shownIdentity = null
            shownText = null
            return CapsuleView.Hidden
        }
        val candidate = activeView(inputs.runs) ?: endedView(now) ?: keptView(inputs.kept) ?: noticeView(inputs) ?: idleView(inputs.mode) ?: run {
            shownIdentity = null
            shownText = null
            return CapsuleView.Hidden
        }
        return throttle(candidate, now)
    }

    /** Conversation [conversationId] is deleted: its completed tasks are immediately removed from the capsule and card (the remaining result entries are also), and the ongoing tasks remain as before. */
    fun forget(conversationId: String) {
        drop(ended.filterValues { it.run.conversationId == conversationId }.keys)
        viewed(conversationId)
    }

    /** The user has viewed the conversation [conversationId] (it is expanded in the card and opened in ULTRON-PRO): the result of its completion will no longer be entered. */
    fun viewed(conversationId: String) {
        unseenRuns.removeAll { it.conversationId == conversationId }
    }

    /** The results that have not been seen (see [unseenRuns] before the latest ones): Each of the "see the results" portals in the fan shape is still in place when the capsules return to their free time. */
    fun unseen(): List<CardRun> = unseenRuns.map { r ->
        val (kind, text) = endedLine(r.state)
        CardRun(r, kind, text)
    }

    private fun drop(keys: Set<String>) {
        ended.keys.removeAll(keys)
        dropped += keys
    }

    private fun needMarks(runs: List<CapsuleRun>): Set<Mark> =
        runs.filter { it.state != TaskState.Idle && !it.state.ended() && describe(it).kind.needsYou }.map { it.mark() }.toSet()

    private fun CapsuleRun.mark() = Mark(key, state, stage)

    private fun activeView(runs: List<CapsuleRun>): CapsuleView.Shown? {
        val active = runs.filter { it.state != TaskState.Idle && !it.state.ended() }
        if (active.isEmpty()) return null
        val described = active.map { it to describe(it) }
        // The first few of the same things are the ones that are in front of the takeover team, and the first one that's in front of the team
        val (top, line) = described.minWith(order)
        val count = active.size
        val needCount = described.count { it.second.kind.needsYou }
        var detail: String? = null
        val text = when {
            line.kind == CapsuleKind.HandedOver -> {
                val behind = spot(top)?.second ?: described.count { it.first !== top && it.second.kind == CapsuleKind.NeedTakeover }
                detail = if (behind > 0) trPlural(R.plurals.capsule_behind, behind)
                    else listOfNotNull(line.reason, tr(R.string.capsule_then_tap_right)).joinToString(" · ")
                line.text
            }
            count >= 2 && needCount > 0 -> tr(R.string.capsule_need_of_total, needCount, count)
            count >= 2 -> tr(R.string.capsule_of_total, line.text, count)
            else -> line.text
        }
        // Something you haven't seen in the cards yet
        val pill = line.kind.needsYou && described.any { (r, l) -> l.kind.needsYou && r.mark() !in seen }
        return CapsuleView.Shown(line.kind, text, detail, count, needCount, top.key, top.conversationId, pill = pill)
    }

    /** The one that ended recently: first expand into a capsule, and then retract into a capsule with the result corner mark; the one you see in the card is directly a capsule; stop the watch when the card is expanded. */
    private fun endedView(now: Long): CapsuleView.Shown? {
        val last = ended.values.maxByOrNull { it.at } ?: return null
        val age = (frozenSince ?: now) - last.at
        val pill = age < PILL_MS && last.run.mark() !in seen
        if (frozenSince == null) later(last.at + if (pill) PILL_MS else LINGER_MS)
        val (kind, text) = endedLine(last.run.state)
        return CapsuleView.Shown(kind, text, runKey = last.run.key, conversationId = last.run.conversationId, pill = pill)
    }

    private fun endedLine(s: TaskState): Pair<CapsuleKind, String> = when (s) {
        is TaskState.Succeeded -> CapsuleKind.Done to tr(R.string.capsule_done_tap)
        is TaskState.Failed -> CapsuleKind.Failed to tr(R.string.capsule_failed_tap)
        else -> CapsuleKind.Cancelled to tr(R.string.capsule_stopped)
    }

    /**
     * Several things to choose from in the card (the input of the last [update], see [CapsuleCards.of]): the ongoing ones are arranged in order of importance (the equally important ones are started first),
     * The last ones are those that have not disappeared yet (the ones that ended most recently are first). When running and waiting for conditions, the time when the belt starts; the number of pieces of the belt that is waiting for the takeover is arranged before and after it.
     */
    fun cardRuns(): List<CardRun> {
        val active = lastRuns.filter { it.state != TaskState.Idle && !it.state.ended() }
            .map { it to describe(it) }
            .sortedWith(order)
        val activeKeys = active.map { it.first.key }.toSet()
        return active.map { (r, line) ->
            val (ahead, behind) = spot(r) ?: (0 to 0)
            val timed = line.kind == CapsuleKind.Running || line.kind == CapsuleKind.Held
            CardRun(r, line.kind, line.text, startedAt = if (timed) firstSeen[r.key] else null, ahead = ahead, behind = behind)
        } + ended.values.filter { it.run.key !in activeKeys }.sortedByDescending { it.at }.map { e ->
            val (kind, text) = endedLine(e.run.state)
            CardRun(e.run, kind, text)
        }
    }

    /**
     * The appearance of a single thing in the card (without [update], without prioritization): Used when there is only one thing followed elsewhere (the dialogue panel of that page on the browser page).
     * The finished one is said to be finished; the queue position waiting to be taken over uses its own queue position.
     */
    fun cardRunOf(r: CapsuleRun): CardRun {
        if (r.state.ended()) {
            val (kind, text) = endedLine(r.state)
            return CardRun(r, kind, text)
        }
        val line = describe(r)
        return CardRun(r, line.kind, line.text, ahead = r.queueAhead.coerceAtLeast(0), behind = r.queueBehind)
    }

    /** The most important thing goes first; the equally important thing is that the person at the front of the takeover team goes first, and then in the order of starting. */
    private val order = compareBy<Pair<CapsuleRun, Line>>(
        { it.second.kind.ordinal }, { spot(it.first)?.first ?: Int.MAX_VALUE }, { firstSeen[it.first.key] ?: 0L },
    )

    /** There are several items before and after the takeover queue: if there is a real queue position, use it, if not, press start and wait for the takeover order; if not waiting for takeover, it is null. */
    private fun spot(r: CapsuleRun): Pair<Int, Int>? {
        if (r.queueAhead >= 0) return r.queueAhead to r.queueBehind
        val queue = takeoverSince.keys.toList()
        val i = queue.indexOf(r.key)
        return if (i < 0) null else i to queue.size - 1 - i
    }

    /** The page left running in the background: expanded into a capsule, talking about the conversation it came from. */
    private fun keptView(kept: KeptPage?): CapsuleView.Shown? =
        kept?.let { CapsuleView.Shown(CapsuleKind.KeptPage, KEPT, conversationId = it.conversationId, pill = true) }

    /**
     * Number of bars to be warned: As with the idle icon, only " always show " ( " show when a job is on " ; only task; then enter the alarm list from the active capacity page).
     * Just a number in the corner of an icon, no expansion, no writing: the words in the notification (anyone can send it) cannot be uploaded to the capsule.
     */
    private fun noticeView(inputs: CapsuleInputs): CapsuleView.Shown? =
        if (inputs.mode == CapsuleMode.Always && inputs.notices > 0) CapsuleView.Shown(CapsuleKind.Notice, "", count = inputs.notices) else null

    private fun idleView(mode: CapsuleMode): CapsuleView.Shown? =
        if (mode == CapsuleMode.Always) CapsuleView.Shown(CapsuleKind.Idle, "") else null

    /**
     * Change sentences in the same thing and in the same state: if it is less than [MIN_SENTENCE_MS] from the previous sentence, keep the previous sentence first, and then change it to the latest one at that time.
     * Expanding and retracting also counts as changing a section, and the capsule width is re-set.
     */
    private fun throttle(v: CapsuleView.Shown, now: Long): CapsuleView.Shown {
        val identity = Triple(v.kind, v.runKey, v.pill)
        if (identity != shownIdentity) {
            shownIdentity = identity
            shownText = v.text
            shownAt = now
            epoch++
            return v.copy(widthEpoch = epoch)
        }
        if (v.text != shownText) {
            if (now - shownAt >= MIN_SENTENCE_MS) {
                shownText = v.text
                shownAt = now
            } else {
                later(shownAt + MIN_SENTENCE_MS)
            }
        }
        return v.copy(text = shownText ?: v.text, widthEpoch = epoch)
    }

    private fun later(at: Long) {
        nextChangeAt = nextChangeAt?.coerceAtMost(at) ?: at
    }

    private class Line(val kind: CapsuleKind, val text: String, val reason: String? = null)

    private fun describe(r: CapsuleRun): Line = when (val s = r.state) {
        is TaskState.WaitingTakeover -> when (r.stage) {
            Takeover.Stage.HandedOver -> Line(CapsuleKind.HandedOver, HANDED_OVER, reasonLabel(s.reason))
            Takeover.Stage.Waiting -> Line(
                CapsuleKind.NeedTakeover,
                tr(R.string.capsule_needs_you, reasonLabel(s.reason) ?: oneLine(s.message).ifEmpty { tr(R.string.capsule_handle_it) }),
            )
            // The little part that's been handed over, the loop hasn't gone down yet
            Takeover.Stage.None -> Line(CapsuleKind.Running, CONTINUING)
        }
        is TaskState.WaitingConfirmation -> Line(CapsuleKind.NeedConfirm, tr(R.string.capsule_needs_ok, ConfirmationCopy.actionLabel(s.request.action)))
        is TaskState.WaitingInput -> Line(CapsuleKind.NeedAnswer, tr(R.string.capsule_asks, oneLine(s.prompt)))
        is TaskState.Held -> if (s.reason.needsYou) Line(CapsuleKind.NeedStep, tr(R.string.capsule_needs_you, oneLine(s.reason.why).ifEmpty { tr(R.string.capsule_handle_it) }))
        else Line(CapsuleKind.Held, oneLine(s.reason.why).let { if (it.isEmpty()) tr(R.string.capsule_hold) else tr(R.string.capsule_hold_why, it) })
        is TaskState.Running -> Line(CapsuleKind.Running, runningText(s))
        else -> Line(CapsuleKind.Running, THINKING)
    }

    companion object {
        const val MIN_SENTENCE_MS = 1_500L
        /** How long does it take to expand into a capsule after processing. */
        const val PILL_MS = 4_000L
        /** The total length of time to pause after finishing (the expanded section plus the retracted section with a corner mark). */
        const val LINGER_MS = 10_000L
        /** The results that have been completed but not read will leave at most a few entries in the fan. */
        const val UNSEEN_KEEP = 1
        val HANDED_OVER: String get() = tr(R.string.capsule_you_handle)
        val THINKING: String get() = tr(R.string.capsule_thinking)
        val PREPARING: String get() = tr(R.string.runtime_preparing)
        val CONTINUING: String get() = tr(R.string.capsule_continuing)
        val KEPT: String get() = tr(R.string.kept_capsule)

        /** What are you doing at the moment: Adjusting MCP. Let’s talk about which connector first; playback and batch execution writing progress; otherwise, if you use the model to write with the call first, and then use the intention in the call, there is no fixed statement. */
        fun runningText(s: TaskState.Running): String {
            s.mcpConnector?.let { return StatusCopy.callingMcp(it) }
            s.progress?.let { return progressText(it) }
            val said = listOfNotNull(s.narration, s.reason).map(::oneLine).firstOrNull { it.isNotEmpty() }
            return said ?: if (s.step == 0) PREPARING else THINKING
        }

        fun progressText(p: RunProgress): String = when (p) {
            is RunProgress.Replay -> tr(R.string.capsule_replay, p.step, p.total)
            is RunProgress.Batch -> trPlural(R.plurals.capsule_batch, p.steps)
            is RunProgress.Task -> StatusCopy.progress(p)
            is RunProgress.WaitingForApp -> tr(R.string.progress_waiting_app, p.app)
        }

        /** The words written by the model are pressed into one line. */
        private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

        private fun TaskState.ended() = this is TaskState.Succeeded || this is TaskState.Failed || this == TaskState.Cancelled
    }
}

/**
 * The transparency of the capsule: an icon will fade to [BALL] without touching it [IDLE_MS] (the circle and corner mark remain solid colors and are managed by the interface);
 * When you start to go into capsules, you have to deal with them, the "you" is not a bad one.
 */
object CapsuleFade {
    const val IDLE_MS = 3_000L
    const val BALL = 0.4f

    /** [idleFor] is how long it has been since the last encounter or status change. */
    fun alpha(kind: CapsuleKind, needCount: Int, pill: Boolean, idleFor: Long, idleAlpha: Float = BALL): Float = when {
        pill || kind.needsYou || needCount > 0 || kind == CapsuleKind.HandedOver -> 1f
        idleFor < IDLE_MS -> 1f
        else -> idleAlpha
    }
}
