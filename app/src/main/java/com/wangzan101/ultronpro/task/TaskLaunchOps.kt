package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import android.app.NotificationManager
import android.os.RemoteException
import android.util.Log
import android.widget.Toast
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.ConversationTitler
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.trigger.ConditionOutcome
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.DeliveryState
import com.wangzan101.ultronpro.core.run.RunDeliveryIds
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import com.wangzan101.ultronpro.pocket.LockTriggerPolicy
import com.wangzan101.ultronpro.task.TaskService.Companion.ID_ATTENTION
import com.wangzan101.ultronpro.task.TaskService.Companion.TAG
import com.wangzan101.ultronpro.task.TaskService.Companion.SHELL_DIED
import com.wangzan101.ultronpro.task.TaskService.Companion.start
import com.wangzan101.ultronpro.task.TaskService.Companion.cancel
import com.wangzan101.ultronpro.task.TaskService.Companion.answer
import com.wangzan101.ultronpro.task.TaskService.Companion.describe

// Task service: new task start, naming dialog and run startup
/** During a demonstration that is being collected or paused, the task will not be started and the queued items will not be removed. */
internal fun TaskService.teachingBlocks(): Boolean {
    val app = application as? com.wangzan101.ultronpro.UltronProApp ?: return false
    return app.teachReady && app.teach.blocksTasks()
}

/** A start rejected before a TaskRun exists still has to close its external owners. */
internal fun TaskService.finishRejectedStart(triggerKey: String?, mcpExternalId: String?) {
    val reason = tr(R.string.teach_blocked_task)
    triggerKey?.let { TriggerRuntime.actionFailed(this, it, reason) }
    mcpExternalId?.let {
        (application as com.wangzan101.ultronpro.UltronProApp).remoteTasks.ended(
            it, TaskState.Failed(reason, FailKind.Environment), emptyList(),
        )
    }
}

internal fun TaskService.begin(newGoal: String, requestedConversation: String?,
    provenance: RunProvenance = RunProvenance(), triggerKey: String? = null,
    triggerActionGoal: String? = null, triggerThreadId: String? = null, mcpExternalId: String? = null, messageId: String? = null,
    channelPeer: ChannelPeer? = null, channelMessageId: String? = null, triggerCondition: String? = null,
    brief: String? = null, preauthorizedCallNumber: String? = null, miniappScope: String? = null, miniappFeed: String? = null) {
    if (teachingBlocks()) {
        finishRejectedStart(triggerKey, mcpExternalId)
        if (provenance.origin == RunOrigin.Ui) {
            android.widget.Toast.makeText(this, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        }
        return
    }
    // When a task that is being executed or queued in the same conversation receives a new message, it is handed to its Inbox.
    requestedConversation?.let(center::byConversation)?.let { existing ->
        if (provenance.origin == RunOrigin.Ui) {
            if (messageId != null) existing.steer(newGoal, messageId) else existing.steer(newGoal)
            keepForeground()
            return
        }
    }
    // The task has already been completed when the interjection arrives: as the next thing in this conversation, do not lose it because the service is still being completed.
    // Follow the same persistent queue: even if the conversation happens to be empty, write the disk first and then claim and start it.
    if (messageId != null && requestedConversation != null) {
        val item = QueuedFollowUp(messageId, requestedConversation, newGoal, System.currentTimeMillis(), QueuedSource.Fallback,
            provenance = provenance, channelPeer = channelPeer, channelMessageId = channelMessageId)
        startFollowUp(item)
        keepForeground()
        return
    }
    if (triggerKey != null && center.runs().any { it.triggerWindowKey == triggerKey &&
            it.conditionCheck == (triggerActionGoal != null) }) {
        keepForeground()
        return
    }
    startNew(newGoal, requestedConversation, provenance, triggerKey, triggerActionGoal, triggerThreadId, mcpExternalId,
        triggerCondition = triggerCondition, channelPeer = channelPeer, channelMessageId = channelMessageId,
        brief = brief, preauthorizedCallNumber = preauthorizedCallNumber, miniappScope = miniappScope, miniappFeed = miniappFeed)
}

/** Tasks started in the group chat (including scheduled tasks created in the group chat until the point are started) are recorded as group chat: the ability is still stored, see [RunProvenance.ownerTask]. */
private fun RunProvenance.inChat(peer: ChannelPeer?): RunProvenance = if (peer?.group != null) copy(groupChat = true) else this

/** For the Run of the data source ([scope] is not null), see [TaskRun.feedTitle] for the sentence that is displayed to others; other Runs do not read the list and are null. */
private fun TaskService.feedTitle(scope: String?, goal: String): String? = scope?.let {
    runCatching { com.wangzan101.ultronpro.miniapp.MiniApps.get(this).feedRunTitle(it, goal) }.getOrNull()
}

/**
 * Common part after live task check: Create/schedule a task. [followUp] is the item taken out of the queue (or bootstrap fallback):
 * It ends its persistent queuing life cycle only when it runs `markRunning`; when this conversation happens to have another task, tryStart will put it back into the queue in the same lock.
 */
internal fun TaskService.startNew(newGoal: String, requestedConversation: String?,
    provenance: RunProvenance = RunProvenance(), triggerKey: String? = null,
    triggerActionGoal: String? = null, triggerThreadId: String? = null, mcpExternalId: String? = null,
    followUp: QueuedFollowUp? = null, triggerCondition: String? = null,
    channelPeer: ChannelPeer? = null, channelMessageId: String? = null,
    brief: String? = null, preauthorizedCallNumber: String? = null, miniappScope: String? = null, miniappFeed: String? = null) {
    if (teachingBlocks()) {
        finishRejectedStart(triggerKey, mcpExternalId)
        if (followUp != null) center.followUps.add(followUp)
        else if (provenance.origin == RunOrigin.Ui) {
            android.widget.Toast.makeText(this, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        }
        return
    }
    // When the total number of tasks reaches the upper limit, they will not be lost: the registration office will put them at the back of the queue, and release them when there are tasks at the end.
    val store = ConversationStore.shared(this)
    val conversationId = requestedConversation ?: store.newConversation()
    // When running create/enqueue, record the persistence generation of the conversation at the moment: if the conversation is deleted before it ends, the generation will be increased by one, and this write-back will be invalidated.
    // After deletion, the newly triggered plan will get the new generation that has been added, and the results can still be written under the original number.
    val epoch = store.epoch(conversationId)
    // Tasks given to the computer regularly will not be lost: if there are tasks in this dialogue, they will be queued behind it.
    val queueHere = provenance.origin == RunOrigin.Trigger || provenance.origin == RunOrigin.Mcp || provenance.origin == RunOrigin.Channel
    when (val r = center.tryStart(conversationId, newGoal, queueInConversation = queueHere,
        channelPeer = channelPeer, channelMessageId = channelMessageId, followUp = followUp, epoch = epoch,
        triggerWindowKey = triggerKey, triggerCondition = triggerCondition)) {
        StartResult.DuplicateChannelMessage -> acknowledgeChannel(channelPeer, channelMessageId)
        StartResult.DuplicateFollowUp -> keepForeground()
        StartResult.AlreadyRunningInConversation -> keepForeground()
        is StartResult.Queued -> {
            nameConversation(store, conversationId, newGoal, provenance)
            r.run.conversationEpoch = epoch
            r.run.provenance = provenance.inChat(channelPeer)
            r.run.triggerWindowKey = triggerKey
            r.run.triggerActionGoal = triggerActionGoal
            r.run.triggerCondition = triggerCondition
            r.run.triggerThreadId = triggerThreadId
            r.run.preauthorizedCallNumber = preauthorizedCallNumber
            r.run.miniappScope = miniappScope
            r.run.miniappFeed = miniappFeed
            r.run.feedTitle = feedTitle(miniappScope, newGoal)
            r.run.mcpExternalId = mcpExternalId
            r.run.brief = brief
            r.run.channelPeer = channelPeer
            r.run.channelMessageId = channelMessageId
            acceptChannel(r.run)
            acknowledgeChannel(channelPeer, channelMessageId)
            taskState._busy.value = true
            taskState._conversationId.value = conversationId
            // Register first and then display: When the interface receives its status, it is already in the task list (dialogue, original words)
            publishRuns()
            // Clear success criteria, run number, and display queue
            if (center.running().none { it.conversationId == conversationId }) r.run.show()
            r.run.queue(r.position)
            keepForeground()
        }
        is StartResult.Started -> {
            nameConversation(store, conversationId, newGoal, provenance)
            taskState._busy.value = true
            taskState._conversationId.value = conversationId
            // Clear the success criteria and run number, and set the status to "Preparing"
            val run = r.run
            run.conversationEpoch = epoch
            run.provenance = provenance.inChat(channelPeer)
            run.triggerWindowKey = triggerKey
            run.triggerActionGoal = triggerActionGoal
            run.triggerCondition = triggerCondition
            run.triggerThreadId = triggerThreadId
            run.preauthorizedCallNumber = preauthorizedCallNumber
            run.miniappScope = miniappScope
            run.miniappFeed = miniappFeed
            run.feedTitle = feedTitle(miniappScope, newGoal)
            run.mcpExternalId = mcpExternalId
            run.brief = brief
            run.channelPeer = channelPeer
            run.channelMessageId = channelMessageId
            acceptChannel(run)
            acknowledgeChannel(channelPeer, channelMessageId)
            // Register first and then display: When the interface receives its status, it is already in the task list (dialogue, original words)
            publishRuns()
            run.show()
            val fg = foreground
            if (fg != null && fg !== run && fg in center.running()) keepForeground()
            else {
                foreground = run
                startInForeground(run, progressNotification(run, run.state.value))
            }
            launch(run, store)
        }
    }
}

/** The first sentence handed in by the user (or computer) in a new conversation: The background asks the model to write down a title (only once, otherwise it will not be remembered). */
internal fun TaskService.nameConversation(store: ConversationStore, id: String, first: String, provenance: RunProvenance) {
    if (provenance.origin != RunOrigin.Ui && provenance.origin != RunOrigin.Mcp && provenance.origin != RunOrigin.Channel) return
    scope.launch(Dispatchers.IO + store.meter(id)) {
        runCatching {
            val env = TaskEnvironment.of(this@nameConversation)
            // The title also belongs to this conversation, and uses the same conversation number as the task in the conversation.
            val session = ModelSession.of(id)
            ConversationTitler.ensure(store, id, first, {
                val models = env.modelSnapshot(this@nameConversation, session, store.settings(id).main)
                listOfNotNull(models.oneShotLight, models.oneShotMain)
            }, language = AppLanguage.resolved(this@nameConversation).tag)
        }.onFailure { if (it is CancellationException) throw it }
    }
}

/** Enter the foreground again when you are already in the foreground (or about to end it): use the progress notification of the task in the foreground. */
internal fun TaskService.keepForeground() {
    val fg = foreground
    if (fg != null) startInForeground(fg, progressNotification(fg, fg.state.value))
    else startInForeground(null, preparingNotification())
}

internal fun TaskService.launch(run: TaskRun, store: ConversationStore) {
    val service = this
    // This task's own share of the CPU lock: take it on the spot (the one holding it is distributed regularly and then released), and not released until the end ([run.job] ends)
    val cpu = KeepAwake(cpuWake.lease(), scope, keepThroughEnd = true).also { it.onState(run.state.value) }
    val waitingLockWatcher = scope.launch {
        run.state.collectLatest { state ->
            cpu.onState(state)
            if (LockTriggerPolicy.isWaiting(state)) {
                pocketGuard.lockWhileWaitingIfCovered {
                    LockTriggerPolicy.isWaiting(run.state.value) && run in center.running() &&
                        center.running().none { it !== run } && center.queued().isEmpty()
                }
            } else if (state is TaskState.Running) {
                pocketGuard.onTaskResumed()
            }
        }
    }
    val meter = store.meter(run.conversationId)
    run.job = scope.launch(meter) {
        center.markRunning(run)
        val result = try {
            val prior = runCatching { store.turns(run.conversationId) }.getOrDefault(emptyList()).map(::withKeptState)
            run.execute(prior)
        } catch (e: CancellationException) {
            TaskState.Cancelled
        } catch (e: RemoteException) {
            run.shellDied = true
            TaskState.Failed(SHELL_DIED, FailKind.Environment)
        } catch (e: UnattendedLockException) {
            TaskState.Failed(e.message.orEmpty(), FailKind.Environment)
        } catch (e: UnattendedPauseException) {
            TaskState.Failed(e.message.orEmpty(), FailKind.Environment)
        } catch (e: com.wangzan101.ultronpro.core.device.access.AppAccessDenied) {
            val reason = when (e.code) {
                "app_blocked" -> tr(R.string.task_app_blocked, e.packageName ?: tr(R.string.task_app_this_app))
                "app_access_protected" -> tr(R.string.task_app_protected)
                else -> tr(R.string.task_app_unverified)
            }
            TaskState.Failed(reason, FailKind.Environment)
        } catch (e: Exception) {
            TaskState.Failed(tr(R.string.task_error, e.message ?: e::class.simpleName), FailKind.Environment)
        }
        // The shell process is gone, and the virtual screen and the App on it are gone together; the task cannot be continued.
        val end = if (run.shellDied && result !is TaskState.Succeeded) TaskState.Failed(SHELL_DIED, FailKind.Environment) else result
        // Stopped: The interface shows that it has stopped on the spot, and the instructions will be added later (register "organizing" first, and when the interface receives the final state, you will know that there are still more words to come)
        val draft = if (end == TaskState.Cancelled) run.draftText() else null
        val stopRunId = run.runId.value?.takeIf { end == TaskState.Cancelled && !run.conditionCheck && run.hasStopMaterial(draft) }
        stopRunId?.let { id -> taskState._summarizing.update { it + id } }
        // If you need to make up for the explanation (stop and there is an explanation to write, but it is not completed): register before the closing, the front desk will know that there are still explanations to come when receiving the final status
        val failNote = end is TaskState.Failed && !run.conditionCheck && run.runId.value != null
        if (stopRunId != null || failNote) taskState._closing.update { it + run.conversationId }
        run.mcpExternalId?.let { (application as com.wangzan101.ultronpro.UltronProApp).remoteTasks.ended(it, end, run.steers.value, run.runId.value, run.sharedFiles.value) }
        run.end(end)
        if (!run.conditionCheck) recordTurn(store, run, end, run.runId.value, run.sharedFiles.value, run.audios.value, run.photos.value, run.videos.value, run.joinedSteers(), run.usedGroups, run.joinedInterrupted(), run.joinedFinished())
        stopRunId?.let { summarizeStop(run, it, draft, store) }
        if (end is TaskState.Failed && !run.conditionCheck) run.runId.value?.let { summarizeFailure(run, it, end.reason, store) }
        if (run.conditionCheck) {
            val outcome = if (end is TaskState.Succeeded) ConditionOutcome.parse(end.answer)
                else ConditionOutcome.Error((end as? TaskState.Failed)?.reason ?: tr(R.string.task_condition_interrupted))
            TriggerRuntime.checked(service, run.triggerWindowKey.orEmpty(), run.triggerActionGoal.orEmpty(),
                run.triggerThreadId.orEmpty(), outcome)
            if (outcome is ConditionOutcome.Error) {
                val failure = TaskState.Failed(tr(R.string.task_check_unfinished, outcome.reason), FailKind.Environment)
                recordTurn(store, run, failure, run.runId.value, audios = run.audios.value, videos = run.videos.value)
                runCatching { notifyResult(run, prepareResult(run, failure, RunDeliveryIds.condition(run.key))) }
                    .onFailure { UltronProLog.w(TAG, "condition failure notification failed", it) }
            }
            center.markDelivered(run)
            if (outcome is ConditionOutcome.Error) withContext(NonCancellable) {
                pocketGuard.lockAfterStopIfCovered {
                    center.running().none { it !== run } && center.queued().isEmpty()
                }
            }
            onRunEnded(run, store)
            return@launch
        }
        val deliveryId = RunDeliveryIds.result(run.key)
        run.clearTakeoverStage()
        synchronized(notifyLock) { getSystemService(NotificationManager::class.java).cancel(id(ID_ATTENTION, run)) }
        // Send the result notification first, and then learn in the background (retrieve memory, memorize skill results, draft skills); use process-level scope, service exit is also completed
        var delivered = false
        val app = applicationContext
        runCatching {
            // Persist the whole delivery before marking the result ready; recovery must know about its images too.
            // A storage failure skips sending but must still release this task's slot below.
            val delivery = prepareResult(run, end, deliveryId)
            center.markResult(run, describe(end).second, deliveryId, successful = end is TaskState.Succeeded)
            RunLearning.launchAfter(MemoryRuntime.of(service).scope + meter, {
                delivered = notifyResult(run, delivery) == DeliveryState.Delivered
                // No additional judgment is needed for the failed outcome, and the time window ends immediately after delivery.
                if (delivered && end !is TaskState.Succeeded) run.triggerWindowKey?.let { key ->
                    runCatching {
                        TriggerRuntime.actionFailed(app, key, describe(end).second)
                    }.onFailure { UltronProLog.w(TAG, "could not record trigger result", it) }
                }
            }) {
                // After handing over: the answer will be determined according to the user's requirements (recorded in the running record and this round of dialogue), and only completed studies will be taken.
                val judged = runCatching { run.settleOutcome(end, store) }.onFailure { UltronProLog.w(TAG, "outcome judging failed", it) }.getOrNull()
                // Those who answer truthfully that it was not completed or only partially completed will be counted as failed as if they gave up; those who failed to complete will be counted as handed over.
                val notDone = judged?.outcome == RunOutcome.Partial || judged?.outcome == RunOutcome.NotPossible
                if (delivered && notDone && end is TaskState.Succeeded) run.triggerWindowKey?.let { key ->
                    runCatching { TriggerRuntime.actionFailed(app, key, judged?.reason?.ifBlank { null } ?: describe(end).second) }
                        .onFailure { UltronProLog.w(TAG, "could not downgrade trigger result", it) }
                } else if (delivered && end is TaskState.Succeeded) run.triggerWindowKey?.let { key ->
                    runCatching { TriggerRuntime.delivered(app, key) }
                        .onFailure { UltronProLog.w(TAG, "could not record trigger result", it) }
                }
                if (run.provenance.origin == RunOrigin.Ui) runCatching { run.learnAfter(end, judged?.outcome, store) }
                    .onFailure { UltronProLog.w(TAG, "learning after run failed", it) }
            }
        }.onFailure { UltronProLog.w(TAG, "result notification failed", it) }
        if (delivered) center.markDelivered(run)
        if (LockTriggerPolicy.shouldCheck(end)) {
            withContext(NonCancellable) {
                pocketGuard.lockAfterStopIfCovered {
                    center.running().none { it !== run } && center.queued().isEmpty()
                }
            }
        }
        onRunEnded(run, store)
    }
    // When it was canceled (service exited) before finishing, and was stopped before being released, the screen lock it was holding was neither handed over nor released: Release here
    run.job?.invokeOnCompletion { waitingLockWatcher.cancel(); cpu.close(); run.wakeHandoff?.release(); run.wakeHandoff = null }
}
