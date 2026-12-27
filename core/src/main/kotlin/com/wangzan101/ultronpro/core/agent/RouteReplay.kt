package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.tag
import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.learn.replay.ReplayOutcome
import com.wangzan101.ultronpro.core.learn.replay.Replayer
import com.wangzan101.ultronpro.core.learn.replay.Route
import com.wangzan101.ultronpro.core.learn.replay.RouteMatcher
import com.wangzan101.ultronpro.core.learn.replay.ROUTE_DISABLED_STATE
import com.wangzan101.ultronpro.core.screen.map.ScreenMapStore
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val REPLAY_SOURCE: String get() = Feedback["replay_source"]
private val REPLAY_SCREEN_HEADER: String get() = Feedback["replay_screen_header"]
private val REPLAY_NO_SCREEN: String get() = Feedback["replay_no_screen"]

/**
 * Experience review: Before the first model call, if a suitable route is found, follow it first; return the model once done or if it doesn't match; After completing the mission, the route count updates according to the ending.
 * Routing issues (matching, reading/writing routes) do not affect the task. At the start of each task [reset].
 */
internal class RouteReplay(
    private val routes: RouteMatcher,
    private val tools: ToolDispatcher,
    private val gate: suspend () -> Unit,
    /** Displays the replay progress externally (also the state restored after the level ends). */
    private val show: (TaskState.Running) -> Unit,
    private val emit: (RunEvent) -> Unit,
    private val clock: () -> Long,
    /** Screen images (some include the screen for verification during playback and the "which screen it landed on + walk from here" upon return). */
    private val screenMaps: ScreenMapStore? = null,
) {
    /** The route and results of this mission were replayed. */
    private var replayed: Pair<Route, ReplayOutcome>? = null

    fun reset() { replayed = null }

    /** When returning, use the element reading tool of the most recently operated screen (read whichever screen the playback route falls on). */
    private val dumpTool: String get() = tools.index.nameOf(Verb.ListElements, tools.surface)!!

    /**
     * Find the route and replay; After playback, hand over the process (which steps were done and where they didn't match) and a full current screen read, then return to the frontend app in the screen.
     */
    suspend fun run(task: String, history: MutableList<Message>, executor: ActionExecutor, ctx: ContextBuilder, track: StepTrack): Place? {
        val choice = try {
            withContext(Dispatchers.IO) { routes.choose(task) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        val total = choice.route.steps.size
        val graph = choice.route.packages.firstOrNull()?.let { pkg -> screenMaps?.load(pkg) }
        var running = TaskState.Running(0, REPLAY_NOTE, progress = RunProgress.Replay(1, total))
        show(running)
        val replayer = Replayer(
            tools, executor, gate = gate,
            sink = object : RunSink {
                override fun event(e: RunEvent) {
                    emit(e)
                    // If one step matches, the next step will be displayed
                    if (e is RunEvent.Replay && e.matched && e.step < e.total) {
                        running = running.copy(progress = RunProgress.Replay(e.step + 1, e.total))
                        show(running)
                    }
                }
                override fun media(mediaId: Int, png: ByteArray) = Unit
            },
            clock = clock,
            graph = graph,
        )
        val out = replayer.run(choice)
        replayed = choice.route to out
        var disabledNow = false
        update(choice.route.id) { r ->
            when (out) {
                is ReplayOutcome.Diverged -> {
                    // The step that was not executed or undetermined due to environmental reasons (the user is using the app, the screen cannot be read......) If it doesn't count or match, count separately:
                    // Occasionally, it doesn't affect anyone; If the same step gets stuck [ROUTE_BLOCKED_TO_DISABLE] times (e.g., the page keeps moving or screen reading fails), it will also be disabled
                    if (out.blocked) {
                        val blocked = if (r.blockedStep == out.done) r.consecutiveBlocked + 1 else 1
                        val off = blocked >= ROUTE_BLOCKED_TO_DISABLE
                        disabledNow = !r.disabled && off
                        r.copy(consecutiveBlocked = blocked, blockedStep = out.done, disabled = r.disabled || off, lastUsedMs = clock())
                    } else {
                        val misses = if (r.missStep == out.done) r.consecutiveMisses + 1 else 1
                        disabledNow = !r.disabled && misses >= ROUTE_MISSES_TO_DISABLE
                        r.copy(consecutiveMisses = misses, missStep = out.done, consecutiveBlocked = 0, blockedStep = null,
                            disabled = r.disabled || misses >= ROUTE_MISSES_TO_DISABLE, lastUsedMs = clock())
                    }
                }
                else -> r.copy(consecutiveBlocked = 0, blockedStep = null, lastUsedMs = clock())
            }
        }
        // Just deactivated: recorded in the operation log (details are route numbers), and the result card tells the user accordingly (see [ROUTE_DISABLED_STATE])
        if (disabledNow) emit(RunEvent.State(clock(), ROUTE_DISABLED_STATE, choice.route.id))
        val steps = choice.route.steps
        val doneLines = steps.take(out.done).mapIndexed { i, st -> "${i + 1}. ${Replayer.describe(st, choice.slots)}" }.joinToString("\n")
        val head = when (out) {
            is ReplayOutcome.Completed -> Feedback.format("replay.completed", "total" to steps.size, "steps" to doneLines)
            is ReplayOutcome.Diverged -> {
                val error = out.error?.let { Feedback.format("replay.error_code", "code" to it) }.orEmpty()
                val next = if (out.executed) Feedback.format("replay.diverged_executed", "step" to (out.done + 1), "expected" to out.expected, "seen" to out.seen, "error" to error)
                else Feedback.format("replay.diverged_skipped", "step" to (out.done + 1), "expected" to out.expected, "seen" to out.seen, "error" to error)
                val map = out.screenMap?.let { Feedback.format("replay.screen_map", "map" to it) }.orEmpty()
                Feedback.format("replay.progress", "done" to out.done, "total" to steps.size, "steps" to doneLines.ifEmpty { Feedback["replay.no_steps"] }, "next" to (next + map))
            }
            is ReplayOutcome.StoppedForConfirmation -> Feedback.format("replay.progress", "done" to out.done, "total" to steps.size, "steps" to doneLines.ifEmpty { Feedback["replay.no_steps"] },
                "next" to Feedback.format("replay.stopped", "step" to (out.done + 1), "action" to Replayer.describe(steps[out.done], choice.slots)))
        }
        // Current full-scale screen reading: model numbers from here and continue processing; If you can't read it, just submit the instructions, and the task continues as usual
        val looked = try {
            tools.executeRead(Part.ToolCall("replay_handback", dumpTool, "{}"), 0).takeIf { it.content["ok"] == JsonPrimitive(true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val read = looked?.content
        if (read != null) {
            // Screen reading is paired as tool calls and results: cropping and "which screens the model can see" are recognized by the screen reading tool, and each interface also meets the matching requirements for calls and results
            val id = "replay_handback"
            history += Message(Role.Assistant, listOf(Part.Text(Feedback.format("replay.handback", "head" to head, "note" to REPLAY_SCREEN_HEADER)), Part.ToolCall(id, dumpTool, "{}")), Author.UltronPro)
            history += Message(Role.Tool, listOf(Part.ToolResult(id, read.toString(), isError = false, looked?.observations.orEmpty().map { it.tag })), Author.UltronPro)
            // Main model that can see images: The current scene is visible when returning as after the action
            tools.imageNow()?.let { (png, shotId) -> history += Message(Role.User, listOf(Part.Text(Feedback["action_frame_note"]), tools.modelImage(png, shotId)), Author.UltronPro) }
        } else {
            history += ctx.notice(REPLAY_SOURCE, Feedback.format("replay.handback", "head" to head, "note" to REPLAY_NO_SCREEN))
        }
        // After returning, the step is counted as a recovery step (when dividing the large and small models, the main model is handed over).
        track.markRecovery()
        return looked?.place
    }

    /** The replay is complete and this run is considered complete ([LearnGate], [[outcome] is the outcome judged after submitting the answer): Success count +1, cleared consecutive errors. */
    suspend fun noteResult(end: TaskState, outcome: RunOutcome) {
        val (route, out) = replayed ?: return
        if (out !is ReplayOutcome.Completed || !LearnGate.done(end, outcome)) return
        update(route.id) { it.copy(successes = it.successes + 1, consecutiveMisses = 0, missStep = null, consecutiveBlocked = 0, blockedStep = null) }
    }

    private suspend fun update(id: String, change: (Route) -> Route) {
        val store = routes.store
        try {
            // Read and rewrite completed in one go: If another parallel task changes the same route, the count will not be lost
            withContext(Dispatchers.IO) { store.update(id, change) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Route count cannot be written to the task
        }
    }

    companion object {
        /** Description of this step on the playback interface. */
        const val REPLAY_NOTE = "Follow the usual approach"
        /** If the same step fails to align so many times in a row, the route will be disabled. */
        const val ROUTE_MISSES_TO_DISABLE = 2
        /** If the same step gets stuck so many times due to environmental reasons, it will also be disabled: if you can't encounter the environment so many times, routes stuck for a long time won't be running for nothing. */
        const val ROUTE_BLOCKED_TO_DISABLE = 5
    }
}
