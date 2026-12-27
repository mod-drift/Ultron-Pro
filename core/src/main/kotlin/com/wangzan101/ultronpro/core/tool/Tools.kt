package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Signals from terminate/interrupt tools to the Agent loop. Normal completion without tools: Replies without calling are answers to users. */
sealed interface Outcome {
    data class Failure(val message: String, val subtype: String = "interaction_failed", val recoverable: Boolean = false) : Outcome
    /** At the time of payment, [item]/[[amount]/[[address] are listed separately on the takeover card, which serves as confirmation of payment. */
    data class Takeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : Outcome
    data class Input(val prompt: String, val options: List<String>? = null) : Outcome
    /**
     * A step requiring user consent; [foregroundApp] is the front-end package name read during declaration; if not, it is null.
     * [taskWide]: Cards are mostly given to "All types allowed within this mission" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]).
     * [payment]: The first step in model application that costs money (only ask on mobile); When set to false, it is the step the tool declares to ask (dialing, resetting, clearing), and it can also be asked in the channel.
     */
    data class Confirm(val request: ConfirmationRequest, val foregroundApp: String?, val taskWide: Boolean = false, val payment: Boolean = true) : Outcome
}

/**
 * [changed]: Whether the interface changes before and after the port verification action; Null when no kernel is present.
 * [frame]: Only screen reading screens for running records (not sent to models); [image] Use it when it is not empty.
 * [images]: Images sent to the model with results (multiple screenshots can be viewed in the history); [image] is the first of these images.
 * [record]: fields that only enter the run record and do not send to the model (for example, the port number corresponding to the stable number).
 * [screenElements]: Writes the complete element list of the operation result screen (only the difference is sent); Prevent the guard from getting stuck, press it to compare the screen.
 * [imageIds]]: The screen number corresponding one-to-one to [images] (only available on interface screens; The image file read is null; if insufficient, press null).
 * [observations]: Something read this time (ability given, see [Observation]); After the distributor enters the evidence ledger, it is replaced with the entries in the ledger (numbered).
 * [place]: Where the task is after this call (given by the ability side based on the result); It was not said to be null (continuing the previous one).
 * [waitMs]: This time, the ability intentionally pauses for rhythm (pause when you don't finish a page on the page); Run the log counts it as waiting.
 * [followUpTools]: actions made useful by this result; expose their tools for the next model turn.
 * [committed]: This call itself has fixed the changes in the user's data (saving the mini-app, recording or undoing a batch, saving or modifying the memory, creating or changing scheduled tasks, changing ULTRON-PRO's own settings); The tool itself declares successful results.
 *   Running it doesn't mean it's changed to: command exit code 0, successful taps, and subtask dispatches don't count. Based on this, the Agent loop judges that "just changed but then says it didn't work" (see the end_not_done in AgentLoop).
 */
class ToolExecution(
    val content: JsonObject,
    image: ByteArray? = null,
    val changed: Boolean? = null,
    val outcome: Outcome? = null,
    val frame: ByteArray? = null,
    val images: List<ByteArray> = listOfNotNull(image),
    val record: JsonObject = JsonObject(emptyMap()),
    val screenElements: JsonArray? = null,
    val imageIds: List<Int?> = emptyList(),
    val observations: List<Observation> = emptyList(),
    val place: Place? = null,
    val waitMs: Long = 0,
    val followUpTools: List<Verb> = emptyList(),
    val playback: com.wangzan101.ultronpro.core.run.record.PlaybackCapture? = null,
    val committed: Boolean = false,
    /** After the action, the event count when the screen reads stabilizes is only used for the next step of the same batch and is not included in the tool's results. */
    internal val stableRevision: Long? = null,
) {
    val image: ByteArray? get() = images.firstOrNull()

    /** Replace a few of them, and keep the rest (including observations you read) as before. */
    fun with(
        content: JsonObject = this.content, changed: Boolean? = this.changed, frame: ByteArray? = this.frame, images: List<ByteArray> = this.images,
        record: JsonObject = this.record, screenElements: JsonArray? = this.screenElements, imageIds: List<Int?> = this.imageIds,
        observations: List<Observation> = this.observations, place: Place? = this.place, waitMs: Long = this.waitMs,
        followUpTools: List<Verb> = this.followUpTools,
        playback: com.wangzan101.ultronpro.core.run.record.PlaybackCapture? = this.playback,
        committed: Boolean = this.committed,
        stableRevision: Long? = this.stableRevision,
    ) = ToolExecution(content, changed = changed, outcome = outcome, frame = frame, images = images, record = record,
        screenElements = screenElements, imageIds = imageIds, observations = observations, place = place, waitMs = waitMs, followUpTools = followUpTools,
        playback = playback, committed = committed, stableRevision = stableRevision)

    /** This call finalized the changes (see [committed]). */
    fun committing(): ToolExecution = with(committed = true)

    /** Also read [more]. */
    fun observing(vararg more: Observation?): ToolExecution = more.filterNotNull().let { if (it.isEmpty()) this else with(observations = observations + it) }
}

/** Android package name: Sections separated by dots, with the first paragraph beginning with a letter. launch_app. Confirm declaration and share via app link. */
val PACKAGE_NAME_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

/** Reviewing replays keeps the most recent screen reads; At most, you can revisit several photos at a time. */
internal const val RECALL_KEEP = 20
internal const val RECALL_MAX_IDS = 5

val FAILURE_SUBTYPES = listOf("blocked", "login_incomplete", "captcha_incomplete", "route_failed", "device_unavailable", "interaction_failed")
/** request_confirmation target/content is shortened to this length (written by the model, the interface should be displayed as-is). */
const val CONFIRM_FIELD_MAX = 200
/** request_confirmation Accepted actions; Payment goes hand_to_user. */
val CONFIRM_ACTIONS = IrrevAction.entries.filter { it != IrrevAction.pay }.map { it.name }
val BARRIER_KINDS = listOf("popup", "login", "captcha", "access_blocked", "payment")
val TAKEOVER_REASONS = listOf("captcha", "login", "access_blocked", "payment", "decision", "other")
/** Common takeover reasons and pre-change reasons in skill documentation can be replaced with the above reasons here. Imported documents and saved skills do not need to be changed. */
val TAKEOVER_REASON_ALIASES = mapOf("password_required" to "login", "2fa" to "login", "manual_review" to "other", "risk_control" to "access_blocked")

/** The ending of the takeover. Aborted means the user canceled the entire task. */
enum class HandBackOutcome { complete, skipped, timeout, aborted }

/**
 * The takeover results are handed over to the model as hand_to_user tool results.
 * [userFinished]: The user says they have completed it themselves; [durationMs] The user's time in hand; [inputCount] The number of actions the user has performed within the app;
 * [stoppedAt] The page of the app when returned. If unknown, it is null.
 */
data class HandBack(
    val outcome: HandBackOutcome, val userFinished: Boolean = false,
    val durationMs: Long? = null, val inputCount: Int? = null, val stoppedAt: String? = null,
    /** The address where the user last stopped when the webpage was handed over and handed over; App takeover is null. */
    val url: String? = null,
    /** The note written by the user when returning it (the user's original words, which can serve as a source for memory). */
    val note: String? = null,
    /** The user has returned control to the model, and the target app failed to recover the model. */
    val appReturnFailure: String? = null,
)

/** Return what the user did on the home screen at that moment: number of actions and which page they stayed on (not set to null). [url] is the final address when the webpage takes over and returns it; the app takes over as null. */
data class HandoverActivity(val inputCount: Int, val stoppedAt: String?, val url: String? = null)


