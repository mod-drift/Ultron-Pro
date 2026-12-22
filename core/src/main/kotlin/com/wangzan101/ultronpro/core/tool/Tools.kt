package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Signal for terminating/interrupting the loop of tools to Agent. Normally completed without tools: the reply without calling is the answer given to the user. */
sealed interface Outcome {
    data class Failure(val message: String, val subtype: String = "interaction_failed", val recoverable: Boolean = false) : Outcome
    /** When paying, [item]/[amount]/[address] are listed separately on the takeover card, which is the confirmation of payment. */
    data class Takeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : Outcome
    data class Input(val prompt: String, val options: List<String>? = null) : Outcome
    /**
     * A step that requires user consent; [foregroundApp] is the foreground package name read when declaring. If not read, it will be null.
     * [taskWide]: The card is "all the same in this mission" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]).
     * [payment]: The step to spend money in the model declaration (only asked on the mobile phone); when it is false, it is the step that the tool declares to ask (dial, reset and clear), and can also be asked in the channel.
     */
    data class Confirm(val request: ConfirmationRequest, val foregroundApp: String?, val taskWide: Boolean = false, val payment: Boolean = true) : Outcome
}

/**
 * [changed]: Whether the interface changes before and after the action verified by the port; if not verified, it is null.
 * [frame]: Only the screen reading screen for the running record (not sent to the model); [image] is used when it is not empty.
 * [images]: Pictures sent to the model with the results (there can be multiple pictures when looking back at historical screenshots); [image] is the first picture among them.
 * [record]: Only enter the running record and do not send fields to the model (such as the port number corresponding to the stable number).
 * [screenElements]: Write the complete element list of the screen with the operation result (only the difference is sent) at the moment; the anti-stuck guard presses it to compare the screen.
 * [imageIds]: The screen number corresponding to [images] one-to-one (only for the interface screen; the read image file is null, if it is insufficient, press null).
 * [observations]: What is read in this call (the ability is given, see [Observation]); the distributor records it in the evidence ledger and replaces it with the items in the ledger (with numbers).
 * [place]: Where the task is after this call (given by the result from the capability side); if not stated, it is null (the previous one is used).
 * [waitMs]: In this call, the time that the ability intentionally stops for the sake of rhythm (the time it takes to make up for the pause when changing pages after not reading enough of the web page); the running record counts this as waiting.
 * [followUpTools]: actions made useful by this result; expose their tools for the next model turn.
 * [committed]: This call itself sets the changes in the user 's data (saving small applications, recording or cancelling a batch, saving or changing memories, building or changing time frames, changing the ULTRON-PRO settings); declaring itself by means of a tool on the successful outcome.
 *   The Agent cycle is based on the assumption that it has "just changed to a end_not_done" (see end_not_done in AgentLoop).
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
    /** The event count when the screen reading has stabilized after the action, is only used for the next step in the same batch, and the tool results are not written into it. */
    internal val stableRevision: Long? = null,
) {
    val image: ByteArray? get() = images.firstOrNull()

    /** Replace a few of them, and keep the others (including the observed observations) as they are. */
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

    /** This call commits the changes (see [committed]). */
    fun committing(): ToolExecution = with(committed = true)

    /** Also read [more]. */
    fun observing(vararg more: Observation?): ToolExecution = more.filterNotNull().let { if (it.isEmpty()) this else with(observations = observations + it) }
}

/** Android package name: Each paragraph is separated by dots, and the first paragraph starts with a letter. launch_app, confirm declaration, jump App link sharing. */
val PACKAGE_NAME_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

/** Replaying retains the most recent screen readings; the maximum number of screen readings can be viewed at a time. */
internal const val RECALL_KEEP = 20
internal const val RECALL_MAX_IDS = 5

val FAILURE_SUBTYPES = listOf("blocked", "login_incomplete", "captcha_incomplete", "route_failed", "device_unavailable", "interaction_failed")
/** The target/content of request_confirmation is truncated to this length (written by the model, the interface must be displayed as it is). */
const val CONFIRM_FIELD_MAX = 200
/** request_confirmation accepted action; payment goes hand_to_user. */
val CONFIRM_ACTIONS = IrrevAction.entries.filter { it != IrrevAction.pay }.map { it.name }
val BARRIER_KINDS = listOf("popup", "login", "captcha", "access_blocked", "payment")
val TAKEOVER_REASONS = listOf("captcha", "login", "access_blocked", "payment", "decision", "other")
/** Common takeover reasons and reasons before name change in skill documents are replaced with the above reasons. The imported documents and saved skills do not need to be changed. */
val TAKEOVER_REASON_ALIASES = mapOf("password_required" to "login", "2fa" to "login", "manual_review" to "other", "risk_control" to "access_blocked")

/** The end of the takeover. aborted means the user canceled the entire task. */
enum class HandBackOutcome { complete, skipped, timeout, aborted }

/**
 * The result of taking over is given to the model as the tool result of hand_to_user.
 * [userFinished]: The user says it's done by itself; the time on the hands of the [durationMs] user; the number of times the [inputCount] user has done it in the App;
 * [stoppedAt] The page of the app when returned. Unknown is null.
 */
data class HandBack(
    val outcome: HandBackOutcome, val userFinished: Boolean = false,
    val durationMs: Long? = null, val inputCount: Int? = null, val stoppedAt: String? = null,
    /** When the web page is returned, the address where the user last stopped; if the App is returned, it is null. */
    val url: String? = null,
    /** Remarks written by the user when handing it back (the user’s original words, which can be used as a source of memory). */
    val note: String? = null,
    /** The reason given to the model when the user has handed back the operation rights and the target App fails to restore. */
    val appReturnFailure: String? = null,
)

/** Return what the user did on the home screen at that moment: the number of operations and the page they stopped on (null if not available). [url] is the final address when the web page is accepted and returned, and it is null for App access. */
data class HandoverActivity(val inputCount: Int, val stoppedAt: String?, val url: String? = null)


