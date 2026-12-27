package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.tag
import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// Agent Loop: The execution and result events of a batch of tool calls
/**
 * Execute one do_steps: The entire batch counts one step per step for the upper limit, and each sub-step counts one action for both guards and run records (recorded by [BatchRunner].
 * When batch stops, return the next step to the master model. Returning non-null means the task is over.
 */
internal suspend fun AgentLoop.batch(
    first: Part.ToolCall, calls: ReplyCalls, history: MutableList<Message>, specs: List<ToolSpec>, guards: OperationGuards,
    executor: ActionExecutor, track: StepTrack, eachLoop: EachLoopDetector, step: Int, note: String, tool: String?, reason: String?, narration: String?,
    recordReply: (String?) -> Unit, app: (Place) -> Unit, steerWaiting: () -> Boolean,
    noteVerdicts: (BatchStep, ToolExecution?, List<GuardVerdict>) -> String?,
): TaskState? {
    // A batch interrupted the combo that was doing each task (exactly the direction the reminder wanted): reset the count to zero and recount
    eachLoop.reset()
    // Tools from the group you have can also be put into the batch (just like a single step, proceed as usual and expand the group).
    val (parsed, problem) = BatchRunner.parse(first.argsJson, tools.definitions().map { it.name }.toSet(), tools.batchable())
    // One batch only works on one screen; the whole batch mixed with two screens does not do it
    val mixed = parsed?.let { BatchRunner.mixedSurface(it, tools::surfaceOf) }
    val steps = parsed.takeIf { mixed == null }
    val running = TaskState.Running(step, note, tool, steps?.let { RunProgress.Batch(it.size) }, reason, narration)
    if (steps != null) _state.value = running
    val started = now()
    var runner: BatchRunner? = null
    val exec = if (steps == null) ToolExecution(buildJsonObject {
        put("ok", false); put("error", if (mixed != null) "mixed_surface" else "invalid_arguments"); put("message", mixed ?: problem); put("recoverable", true)
    }) else {
        gateState = running
        runner = BatchRunner(tools, guards, executor, noteVerdicts = noteVerdicts, steerWaiting = steerWaiting)
        runner.run(steps, first.id, step)
    }
    val durationMs = now() - started
    val isError = exec.content["ok"] != JsonPrimitive(true)
    history += calls.results(Part.ToolResult(first.id, ScreenElementTable.text(exec.content, flags.tablesAtBirth && !isError), isError, exec.observations.map { it.tag }))
    // After batch processing (or stopping), provide the model with the current element list; Only insufficient element information is included with the screen.
    if (steps != null && ranAnyStep(exec.content)) {
        tools.lookNow()?.let { v ->
            history += Message(Role.User, listOfNotNull(Part.Text(batchViewNote(ScreenElementTable.text(v.content, flags.tablesAtBirth))), v.image?.let { tools.modelImage(it, v.imageId) }), Author.UltronPro)
        }
    }
    recordReply(BatchRunner.redactArgs(first.argsJson))
    val picture = exec.frame
    val shotId = picture?.let { executor.recorder.nextShot() }
    // After the steps, the time spent waiting on the interface according to conditions is recorded; the summary counts as waiting
    emit(RunEvent.ToolResult(now(), step, first.name, RunEvent.clipResult(Redactor.text(exec.content.toString())), exec.changed, shotId, durationMs,
        waitMs = runner?.waitedMs ?: 0, callId = first.id))
    val currentPlace = exec.place
    currentPlace?.let(app)
    // To confirm it is not a failure (like a single step blocked, no failed circuit break), but also leave it to the master model
    // Batches stopped for new interjections also do not count as failures
    val confirm = exec.content["error"] == JsonPrimitive("confirmation_required") || exec.content["reason"] == JsonPrimitive(BatchRunner.NEW_MESSAGE)
    track.after(tools.verb(first.name), !isError || confirm, runner?.verdicts?.isNotEmpty() == true || exec.content["advice"] != null, exec.changed, false, currentPlace?.name)
    // Batch stop (verification failed, must confirm): Next, hand over to the main model
    if (isError) track.markRecovery()
    if (picture != null && shotId != null) {
        record { sink.media(shotId, picture) }
        media.getOrPut(step) { mutableListOf() } += shotId
        emit(RunEvent.Media(now(), shotId, step, RunEvent.placeLabel(currentPlace)))
    }
    return guards.stop?.let(StopRules::guard)
}

internal fun AgentLoop.previewFor(step: Int): ((String) -> Unit)? = if (!streamReplies) null else { raw ->
    val preview = CompletionPlanBlock.visible(raw)
    val current = _state.value as? TaskState.Running
    // After removing it, the network thread might send a message: 'No longer displayed, to avoid more on screen than in history.'
    if (current?.step == step && interruptedStep != step) _state.value = current.copy(preview = preview.takeIf(String::isNotEmpty))
}

/** In do_steps's result, at least one substep actually executed (the stop item that wasn't executed is marked executed=false). */
internal fun AgentLoop.ranAnyStep(content: JsonObject): Boolean =
    (content["steps"] as? JsonArray)?.any { (it as? JsonObject)?.get("executed") != JsonPrimitive(false) } == true

/** Items recorded separately in the runtime log by result: reported obstacles (for evaluation purposes attributed by barrier class; Parameters that are incorrect and rejected do not count), personal skills viewed, and stored memories. */
internal fun AgentLoop.noteResultEvents(verb: Verb?, content: JsonObject) {
    if (verb == Verb.HandleObstacle && content["ok"] == JsonPrimitive(true)) {
        (content["kind"] as? JsonPrimitive)?.contentOrNull?.let { emit(RunEvent.Barrier(now(), it)) }
    }
    GuideRecommender.viewedPersonal(verb, content)?.let { emit(RunEvent.SkillUsed(now(), it, "viewed")) }
    if (verb == Verb.MemorySave && content["ok"] == JsonPrimitive(true)) emit(RunEvent.MemorySaved(now(),
        content["id"]?.jsonPrimitive?.content ?: "", content["kind"]?.jsonPrimitive?.content ?: "", content["status"]?.jsonPrimitive?.content ?: ""))
}

/** During MCP calls, mark Running with the connector name and retract it when ending (including failure or cancellation); The returned closure is called by the caller in finale. */
internal fun AgentLoop.showMcpCall(connector: String): () -> Unit {
    val before = _state.value
    if (before !is TaskState.Running) return {}
    val calling = before.copy(mcpConnector = connector)
    _state.compareAndSet(before, calling)
    return { _state.compareAndSet(calling, before) }
}
