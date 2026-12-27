package com.wangzan101.ultronpro.chat

import android.net.Uri
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.cap.sandbox.AndroidSandbox
import com.wangzan101.ultronpro.cap.sandbox.Attachments
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.chat.ui.AttachFiles
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import com.wangzan101.ultronpro.chat.ui.TaskActions
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.memory.AppLearningActions
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Assembly of the dialogue page [ChatViewModel]: Connect the task center, dialogue records, voice, attachments, front desk (including its brain and title), etc.
 * Create a copy from [UltronProApp.chat] and follow the process.
 */
internal fun chatViewModel(app: UltronProApp): ChatViewModel = with(app) {
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            taskState.state,
            taskState.takeoverStage,
            object : TaskActions {
                override fun start(goal: String, conversationId: String) = TaskService.start(app, goal, conversationId)
                override fun steer(conversationId: String, messageId: String, text: String) = TaskService.start(app, text, conversationId, messageId)
                override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) =
                    TaskService.enqueueFollowUp(app, conversationId, messageId, text, startIfIdle = startIfIdle)
                override fun cancelFollowUp(conversationId: String, messageId: String): Boolean =
                    app.followUpQueue.cancel(messageId) != null
                override fun drainFollowUps(conversationId: String) = TaskService.drainFollowUps(app, conversationId)
                override fun withdrawSteer(conversationId: String, messageId: String) = taskState.run(conversationId)?.withdrawSteer(messageId) ?: false
                override fun show(conversationId: String) = taskState.show(conversationId)

                // The moment you press it, it changes to the number of the dialogue task: if you switch to the dialogue or change the task, the action will not fall on other tasks.
                private fun key(conversationId: String) = taskState.run(conversationId)?.key
                override fun cancelIn(conversationId: String) { key(conversationId)?.let { TaskService.cancel(app, it) } }
                override fun resumeIn(conversationId: String) { key(conversationId)?.let { TaskService.resume(app, it) } }
                override fun takeOverIn(conversationId: String) { key(conversationId)?.let { TaskService.takeOver(app, runKey = it) } }
                override fun handBackIn(conversationId: String) { key(conversationId)?.let { TaskService.handBack(app, runKey = it) } }
                override fun finishedMyselfIn(conversationId: String) { key(conversationId)?.let { TaskService.finishedMyself(app, runKey = it) } }
                override fun skipIn(conversationId: String) { key(conversationId)?.let { TaskService.skip(app, runKey = it) } }
                override fun answerIn(conversationId: String, text: String) { key(conversationId)?.let { TaskService.answer(app, text, it) } }
                override fun approveIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approve(app, key, it) } }
                override fun approveForTaskIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.approveForTask(app, key, it) } }
                override fun declineIn(conversationId: String, key: Int) { key(conversationId)?.let { TaskService.decline(app, key, it) } }
                override fun togglePipSoundIn(conversationId: String) { taskState.run(conversationId)?.togglePipSound() }
            },
            conversations,
            mainModels = com.wangzan101.ultronpro.chat.ui.ProviderMainModelCatalog(providers),
            // When you are waiting for the host to reply during a call, the next sentence in the conversation is the reply.
            ownerAnswer = { id, text -> ownerQuestions.answerIn(id, text) },
            followUps = followUpQueue.changes,
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
            // Only if an app has been opened on the virtual screen or the built-in browser is being used: picture-in-picture can be viewed (those with only a blank screen are not counted)
            screenOpen = tasks.previewOpen
                .stateIn(appScope, SharingStarted.Eagerly, tasks.agentAppShown.value || tasks.webScreenOpen.value),
            endedRunId = taskState.endedRunId,
            // Take its own task according to the conversation, and do not need to serve the external one (that is another task displayed in parallel)
            liveRunId = { taskState.run(it)?.runId?.value },
            endedRunIds = taskState.endedRunIds,
            shownTask = taskState.shownTask,
            activeConversations = taskState.activeConversations,
            // The sentence for people to see (see TaskRun.shownGoal): the Run of the data source displays its name, the condition check displays the original text of the condition, and the other displays the goal
            runGoal = { taskState.run(it)?.shownGoal },
            runState = { taskState.run(it)?.state },
            runStage = { taskState.run(it)?.takeoverStage },
            // The source of the task you remember during the run (the summary of the running record is only written every few steps); the completed reading running record
            runOrigin = { id ->
                taskState.runs.value.firstOrNull { it.runId.value == id }?.provenance?.origin
                    ?.takeIf { it != com.wangzan101.ultronpro.core.run.RunOrigin.Ui }?.name?.lowercase()
                    ?: runRecords.reader().summary(id)?.origin
            },
            runNotes = memory.notes,
            learning = AppLearningActions(app, memory),
            memoryItems = memory.items(),
            // Attachments enter the workspace of the conversation, and the running environment does not need to be prepared: if the device supports it, just give the attachment button
            sandboxReady = SandboxState.get(app).status.map { it !is SandboxStatus.Unsupported }
                .stateIn(appScope, SharingStarted.Eagerly, SandboxState.get(app).status.value !is SandboxStatus.Unsupported),
            sharedFiles = taskState.sharedFiles,
            generatedAudios = taskState.audios,
            generatedVideos = taskState.videos,
            generatedMiniApps = taskState.miniapps,
            playAudio = { id, path -> chatMedia.playWorkspaceAudio(id, path) },
            generatedPhotos = taskState.photos,
            playVideo = { id, path -> chatMedia.playWorkspaceVideo(id, path) },
            videoPosterLoader = { id, path -> chatMedia.videoPoster(id, path) },
            activities = taskState.activities,
            steers = taskState.steers,
            summarizing = taskState.summarizing,
            importAttachments = { id, uris ->
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val dirs = SandboxDirs(app)
                val key = workspaceResolver.resolve(id)
                Attachments.importInto(app, uris.map(Uri::parse), dirs.workspace(key), dirs.gate, dirs.tree,
                    freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) })
            },
            describeAttachments = { uris -> AttachFiles.describe(app, uris) },
            deletionImpact = conversationDeleter::impact,
            removeConversation = { id -> followUpQueue.dropConversation(id); conversationDeleter.delete(id) },
            keptPage = pageKeeper.page,
            closeKept = { pageKeeper.close(com.wangzan101.ultronpro.core.cap.web.KeptPageClose.User) },
            branchWorkspace = AndroidBranchWorkspace(app),
            // Add the "branch" suffix of the current interface language after the title; if the source title is too long, truncate it first and leave the suffix
            branchTitle = { base -> ChatCopy.branchTitle(base, tr(R.string.chat_branch_title_suffix)) },
            sharedDrafts = sharedDrafts,
            sharedDraftUri = { attachment ->
                sharedDrafts.attachmentFile(attachment.fileName)?.let { file ->
                    androidx.core.content.FileProvider.getUriForFile(
                        app, com.wangzan101.ultronpro.chat.AttachFilesProvider.authority(app.packageName), file, attachment.name,
                    ).toString()
                }.orEmpty()
            },
            teaching = { teach.blocksTasks() },
            onTeachingBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            voiceReady = voiceSettings.state.map { it.enabled && it.choice != null }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.enabled && voiceSettings.state.value.choice != null),
            autoRead = voiceSettings.state.map { it.enabled && it.autoRead }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.let { it.enabled && it.autoRead }),
            voicePlayback = voicePlayer.state,
            speakText = { text -> chatMedia.speak(text) },
            stopVoice = { voicePlayer.stop() },
            voiceFailed = voicePlayer::fail,
            projectStore = projects,
            projectDeletionImpact = projectDeleter::impact,
            removeProject = { pid ->
                projectDeleter.memberConversationIds(pid).forEach(followUpQueue::dropConversation)
                projectDeleter.delete(pid)
            },
            workspaceResolver = workspaceResolver,
            // Chat in the front desk: share the front desk and ledger of this conversation with the call; when there is no thinking model, it is null, and it will guide you to set it up when sending it.
            desk = com.wangzan101.ultronpro.chat.ui.DeskChatDeps(
                desk = { id -> desks.desk(id) },
                executor = { id, words -> desks.executor(id, words) },
                brain = { id, mainOverride -> com.wangzan101.ultronpro.frontdesk.textDeskBrain(app, id, mainOverride) },
                title = { id, first -> com.wangzan101.ultronpro.frontdesk.titleDeskConversation(app, id, first) },
                // Shared with external entrance: same conversation and one reply queue
                turns = deskTurns,
            ),
        )
}
