package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.i18n.tr
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.task.ConfirmationCopy
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.Channel
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.SendOutcome
import com.wangzan101.ultronpro.core.run.ChannelInteraction
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.ui.MainActivity
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import com.wangzan101.ultronpro.core.cap.web.KeptPageClose

/**
 * This notice is sent, posted in the notice bar, but it is silent, silent, and bannerless: the alarm rule is to use a systematic grouping (only to let the group summary remind that it is a normal notice in a group)
 * The system itself does not change channels, does not create new ones. Andre 8 has both and the ULTRON-PRO-supported system is available.
 */
internal fun Notification.Builder.alertQuietly(): Notification.Builder =
    setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)


private const val QUIET_GROUP = "com.wangzan101.ultronpro.quiet"

/**
 * Foreground service: Run tasks on the Agent virtual screen. The status and execution of a single task are in [TaskRun], and running tasks are registered in [TaskRegistry].
 * Tasks in different conversations can be run at the same time. The upper limit of the total number is shown in [TaskCapacity]. Excessive tasks will be queued (no matter where they are handed in, they will not be lost);
 * The number of tasks that can be operated simultaneously on the mobile phone is limited by the mobile phone seats ([TaskCenter.seats], see [ParallelCapability] for the number of seats), each occupying one virtual screen.
 * Each task has a set of notifications (the number and button request code are separated by [TaskRun.slot], and the button carries the conversation number),
 * The Permanent Notices are a progress note for one of the missions, with several missions bearing the "n missions in progress".
 * The screen is always on when the task is running ([KeepAwake], system settings and brightness are not changed); the target App is muted during the task (the original mode is persisted and restored at the next startup after abnormal exit),
 * gate from [TaskGate]: turn off the / lock pending unlocking, and App is moved to the main screen or the mobile phone operator is disconnected and suspended to the user point "continue".
 * An additional eye-catching notification will be sent when the Agent requests to take over or asks a question. For the takeover process, see [Takeover].
 *
 * The front-end service type using specialUse:dataSync has a daily upper limit of 6 hours in Android 15 and the semantics are inconsistent;
 * specialUse has no runtime restrictions, just specify the subtype in the manifest.
 */
class TaskService : Service() {
    internal val taskState: TaskCenterState get() = (application as com.wangzan101.ultronpro.UltronProApp).taskState
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Low memory devices: The total number of tasks and mobile phone seats are placed more tightly; they are only checked once, and the system service is no longer touched when the seat number is read in the lock. */
    internal val lowRam by lazy { getSystemService(ActivityManager::class.java).isLowRamDevice }
    internal val center by lazy {
        val app = application as com.wangzan101.ultronpro.UltronProApp
        val wsOf: (String) -> String = { id -> com.wangzan101.ultronpro.chat.WorkspaceResolver.resolveFor(app, id).wire }
        TaskCenter<TaskRun>(
            ::limit, { it.conversationId }, { it.key }, app.runStore,
            app.resources, app.followUpQueue,
            workspaceOf = { wsOf(it.conversationId) },
            resolveWorkspace = wsOf,
            seatCount = { seatLimit().max },
        ) { c, g ->
            TaskRun(c, g, this, scope, freeSlot())
        }
    }
    internal val outbox get() = (application as com.wangzan101.ultronpro.UltronProApp).outbox
    internal val localChannel by lazy { localDeliveryChannel() }

    /** Which task the front desk resident notification belongs to; keep it after the end until it is changed to another task. */
    @Volatile internal var foreground: TaskRun? = null
    internal val notifyLock = Any()
    @Volatile internal var lastStartId = 0

    internal val clipLock get() = center.clipLock
    internal val takeoverQueue get() = center.takeoverQueue
    internal fun rememberRecord(run: TaskRun, recordId: String) = center.markRecord(run, recordId)
    /** An always-on screen lock shared by several tasks. */
    internal val wakeLock by lazy { SharedWakeLock(ScreenWakeLock(this)) }
    /** CPU lock shared by several tasks (and workflow steps in dispatch): turn off the screen and continue running in Doze; each holds one copy, see [KeepAwake]. */
    internal val cpuWake by lazy { SharedWakeLock(CpuWakeLock(this, "ULTRON-PRO:run")) }

    internal fun reservePackage(pkg: String, runKey: String, stillUsed: () -> Boolean) = center.reserve(pkg, runKey, stillUsed)
    internal fun packageFree(pkg: String, runKey: String, stillUsed: () -> Boolean) = center.appFree(pkg, runKey, stillUsed)
    internal suspend fun awaitPackage(pkg: String, runKey: String, timeoutMs: Long, free: suspend () -> Boolean) =
        center.awaitApp(pkg, runKey, timeoutMs, free)

    /** [source] was sent to the owner of the machine during the channel conversation (the confirmation type question is agreed to by 1); it is not always asked on the phone. */
    internal fun interaction(threadId: String, source: ChannelPeer? = null, runKey: String? = null): ChannelInteraction {
        val peer = source ?: ChannelPeer(LocalChannel.ID, "phone-owner", threadId)
        return ChannelInteraction(outbox, channelFor(peer), peer, runKey, remote = source != null,
            confirmText = { tr(R.string.channel_confirm_ask, it) })
    }

    /** The page left in the background after the task is completed (see [com.wangzan101.ultronpro.cap.web.PageKeeper]): When left, the service will not return, and the foreground notification will be replaced by it. */
    internal val keeper get() = (application as com.wangzan101.ultronpro.UltronProApp).pageKeeper

    internal fun otherRunHasDisplay(run: TaskRun) = center.running().any { it !== run && it.displayId.value >= 0 }
    internal fun hasActiveRuns() = center.running().isNotEmpty()
    internal fun hasQueuedRuns() = center.queued().isNotEmpty()

    // ---------- Automatically lock back the phone after the task unlocks the phone ----------

    /** Lock return obligation: Leave it until the last running or queued task ends; it will hang until the system confirms that it is locked. */
    internal val taskRelock = TaskRelock()
    internal val relockMutex = Mutex()

    internal val pocketGuard by lazy { com.wangzan101.ultronpro.pocket.PocketGuardManager(this) }

    internal fun publishRuns() {
        val r = center.runs()
        pocketGuard.setTasksActive(center.running().isNotEmpty())
        taskState._runs.value = r
        taskState._activeConversations.value = r.map { it.conversationId }
    }

    internal fun id(base: Int, run: TaskRun) = base + SLOT_STRIDE * run.slot

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        // The page that was left changed: the notice was changed; the service was suspended when the mission was closed
        // Just "Keep the Zips, switch the / off": "No" at the beginning, so that you don't stop the service with the job that's starting
        scope.launch {
            var had = false
            keeper.page.collect { p ->
                if (p == null && !had) return@collect
                had = p != null
                onKeptPage(p)
            }
        }
        // Unfinished operations were processed when App started; only one completed operation is here, excluding running at this time
        (application as com.wangzan101.ultronpro.UltronProApp).runRecovery.recover(center.runs().map { RunId(it.key) }.toSet())
    }

    internal fun waitKeyOf(intent: Intent) = intent.getIntExtra(EXTRA_WAIT_KEY, -1).takeIf { it >= 0 }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // Notification button with task number only for that task (it does not work when it is finished); the button in application works for the displayed task
        val run = if (intent?.hasExtra(EXTRA_RUN) == true) intent.getStringExtra(EXTRA_RUN)?.let(center::byKey) else taskState.shownRun
        when (intent?.action) {
            ACTION_START -> begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                messageId = intent.getStringExtra(EXTRA_MESSAGE_ID), brief = intent.getStringExtra(EXTRA_BRIEF))
            ACTION_ENQUEUE_FOLLOWUP -> {
                val thread = intent.getStringExtra(EXTRA_CONVERSATION)
                val text = intent.getStringExtra(EXTRA_GOAL).orEmpty()
                val id = intent.getStringExtra(EXTRA_MESSAGE_ID) ?: java.util.UUID.randomUUID().toString()
                val source = QueuedSource.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SOURCE) }
                    ?: QueuedSource.Explicit
                if (thread != null && text.isNotBlank()) queueFollowUp(thread, text, id, source)
            }
            ACTION_DRAIN_FOLLOWUPS -> drainReady(intent.getStringExtra(EXTRA_CONVERSATION))
            // Run on the spot, take your CPU lock; and that's all you have to do: let go of the one you're holding on to when you're sending
            ACTION_START_TRIGGER -> try {
                begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                    provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended),
                    triggerKey = intent.getStringExtra(EXTRA_TRIGGER_KEY),
                    triggerActionGoal = intent.getStringExtra(EXTRA_TRIGGER_ACTION),
                    triggerThreadId = intent.getStringExtra(EXTRA_TRIGGER_THREAD),
                    triggerCondition = intent.getStringExtra(EXTRA_TRIGGER_CONDITION),
                    preauthorizedCallNumber = intent.getStringExtra(EXTRA_PREAUTHORIZED_CALL_NUMBER),
                    miniappScope = intent.getStringExtra(EXTRA_MINIAPP),
                    miniappFeed = intent.getStringExtra(EXTRA_MINIAPP_FEED),
                    channelPeer = triggerChannelPeer(intent))
            } finally { TriggerHandoffWake.release() }
            ACTION_START_MCP -> intent.getStringExtra(EXTRA_MCP_ID)?.let { id ->
                if ((application as com.wangzan101.ultronpro.UltronProApp).remoteTasks.claimStart(id)) {
                    begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                        provenance = RunProvenance(RunOrigin.Mcp,
                            Attendance.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ATTENDANCE) } ?: Attendance.Unattended),
                        mcpExternalId = id)
                }
            }
            ACTION_START_CHANNEL -> {
                val peer = ChannelPeer(intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty(),
                    intent.getStringExtra(EXTRA_PEER_ID).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION).orEmpty(),
                    intent.getStringExtra(EXTRA_PEER_GROUP), intent.getStringExtra(EXTRA_PEER_REPLY_REFERENCE))
                begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), peer.threadId,
                    provenance = RunProvenance(RunOrigin.Channel, Attendance.Reachable),
                    channelPeer = peer, channelMessageId = intent.getStringExtra(EXTRA_CHANNEL_MESSAGE_ID))
            }
            ACTION_CANCEL_MCP -> intent.getStringExtra(EXTRA_MCP_ID)?.let { id -> center.runs().firstOrNull { it.mcpExternalId == id } }
                ?.let { r -> if (center.cancelIfQueued(r)) cancelQueued(r) else r.cancel() }
            ACTION_CANCEL -> if (run != null && center.cancelIfQueued(run)) cancelQueued(run) else run?.cancel()
            ACTION_STOP_CHANNEL_THREAD -> stopChannelThread(intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty(),
                intent.getStringExtra(EXTRA_CONVERSATION).orEmpty())
            ACTION_RESUME -> run?.resume()
            ACTION_TAKE_OVER -> run?.takeOver(waitKeyOf(intent))
            ACTION_HAND_BACK -> run?.handBack(waitKeyOf(intent))
            ACTION_FINISHED_MYSELF -> run?.finishedMyself(waitKeyOf(intent))
            ACTION_SKIP -> run?.skip(waitKeyOf(intent))
            ACTION_PUT_ASIDE -> run?.putAside(waitKeyOf(intent))
            ACTION_ANSWER -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
                    ?: intent.getStringExtra(EXTRA_ANSWER)
                if (!text.isNullOrBlank()) run?.answer(text.trim(), ::answerTooLate)
            }
            ACTION_CLOSE_KEPT_PAGE -> keeper.close(KeptPageClose.User)
            ACTION_APPROVE, ACTION_APPROVE_TASK, ACTION_DECLINE -> {
                val key = if (intent.hasExtra(ConfirmationNotifier.EXTRA_REQUEST)) intent.getIntExtra(ConfirmationNotifier.EXTRA_REQUEST, 0) else null
                val choice = when (intent.action) {
                    ACTION_APPROVE -> ConfirmChoice.Once
                    ACTION_APPROVE_TASK -> ConfirmChoice.Task
                    else -> ConfirmChoice.Deny
                }
                run?.confirm(choice, key)
            }
        }
        if (!taskState._busy.value && keeper.page.value == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    /**
     * Redraw the notification according to its current status. Multiple coroutines will be called, serially and get the latest status in the lock:
     * Otherwise, the party holding the old state may send it out again after the new state has removed the notification.
     */
    internal fun refreshNotifications(run: TaskRun) {
        synchronized(notifyLock) {
            val shown = run.shownState() ?: return
            if (!shown.isActive() || center.isQueued(run)) return
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(id(ID_PROGRESS, run), progressNotification(run, shown))
            val attention = attentionNotification(run, shown)
            if (attention != null) nm.notify(id(ID_ATTENTION, run), attention) else nm.cancel(id(ID_ATTENTION, run))
        }
    }

    override fun onDestroy() {
        pocketGuard.close()
        TriggerHandoffWake.release()
        scope.cancel()
        // The service is not going to hold up the process: the page that's left is closed, and the conversation is written down
        keeper.close(KeptPageClose.AppExit)
        getSystemService(NotificationManager::class.java).cancel(ID_KEPT)
        if (center.runs().isNotEmpty()) {
            // These tasks will not be answered: they will be withdrawn with the "need you" notification they have sent to the user
            clearStaleAttention(this)
            // On-site recovery after the break in the mark (time window, patch, message, write): process is still in place, not to start next time; service is done without service using App level domain
            // Still queuing, running unmarked hours (see RunStore.interruptUnfinished), below which recoverAfterServiceStop is re-assigned or "not started"
            center.store.interruptUnfinished()
            val app = application as com.wangzan101.ultronpro.UltronProApp
            center.runs().forEach { r -> r.mcpExternalId?.let { app.remoteTasks.ended(it, TaskState.Failed(tr(R.string.task_interrupted), FailKind.Interrupted), r.steers.value, r.runId.value, r.sharedFiles.value) } }
            (application as com.wangzan101.ultronpro.UltronProApp).runRecovery.settleInterrupted()
            taskState._state.value = TaskState.Failed(tr(R.string.task_interrupted), FailKind.Interrupted)
            taskState._runs.value = emptyList()
            taskState._activeConversations.value = emptyList()
            taskState.shownRun = null
        }
        taskState._busy.value = false // We can't keep up with the new mission when the end is canceled
        runCatching { TriggerRuntime.recoverAfterServiceStop(this) }
            .onFailure { UltronProLog.w(TAG, "could not recover trigger windows after service stop", it) }
        super.onDestroy()
    }

    companion object {
        /** Create a notification channel; repeated creation has no side effects. The recovery when the app is started is also used, so it does not depend on the service instance. */
        internal fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val names = mapOf(CHANNEL_PROGRESS to tr(R.string.channel_progress), CHANNEL_RESULT to tr(R.string.channel_result), CHANNEL_ATTENTION to tr(R.string.channel_attention), CHANNEL_COMPUTER to tr(R.string.channel_computer))
            // The old result channel is built at a lower level, with a low App; new id, old deleted from the set
            nm.deleteNotificationChannel(OLD_CHANNEL_RESULT)
            CHANNEL_IMPORTANCE.forEach { (id, importance) -> nm.createNotificationChannel(NotificationChannel(id, names.getValue(id), importance)) }
        }

        /**
         * After the process or task service was gone, the "need you" message from users like the job was removed: the job is gone, the reply "yes" buttons on the notice are not responding
         * Keeping it will make people think that the task is still waiting for you. At the normal end, the task will cancel itself (see the paragraph about canceling `ID_ATTENTION` at the end of the run). If the process is killed, it will not be its turn.
         * The same channel does not have a button to move: the back-lock alarm and the "show-the-lock" hint are left until the user has processed it.
         */
        internal fun clearStaleAttention(context: Context) = runCatching {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.activeNotifications.filter { staleAttention(it.notification.channelId, it.notification.actions?.isNotEmpty() == true) }
                .forEach { nm.cancel(it.tag, it.id) }
        }

        /**
         * Whether this is a "need you" notification from users such as missions: by channel and button, not by number (for different tasks, see [SLOT_STRIDE]).
         * **Convention**: The notifications with buttons on [CHANNEL_ATTENTION] belong to a certain user who is waiting for the run, and the process is restarted (when doing run aftermath, see [RunRecovery.recover])
         * Or when the task service is destroyed, it will be removed as a residue. To send a button notification on this channel that should remain across processes, you must change the channel or change the judgment here.
         */
        internal fun staleAttention(channel: String?, hasActions: Boolean) = channel == CHANNEL_ATTENTION && hasActions

        internal fun openApp(context: Context, threadId: String? = null): PendingIntent = PendingIntent.getActivity(
            context, threadId?.hashCode() ?: 0, openAppIntent(context, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Open ULTRON-PRO; go directly to that dialog when [threadId] is given. Notifications and suspension capsules are shared. */
        internal fun openAppIntent(context: Context, threadId: String? = null): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (threadId != null) setIdentifier(threadId).putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, threadId) }

        /** The next number of the result notification (used in a loop). */
        internal fun nextResultId() = ID_RESULT_FIRST + resultCount.getAndIncrement() % RESULT_IDS

        /**
         * Results and prompts are sent as notifications (shared in the service and used for recovery when the App starts); [resultId] is the number of the result notification.
         * When [ownResult] is false, the result will not be notified: the front desk is following this run and will be reported by it (see [ownResultNotice]).
         */
        internal fun notifyDelivery(context: Context, delivery: Delivery, resultId: Int, ownResult: Boolean = true): SendOutcome {
            val nm = context.getSystemService(NotificationManager::class.java)
            when (delivery) {
                // When ULTRON-PRO is in the foreground (the user is looking at the chat page), the task completion notification will not pop up, and the results will only be displayed within the app; the notification will be retained when switching to other apps (#731).
                is Delivery.Result -> if (!MainActivity.foreground && ownResult) nm.notify(resultId, Notification.Builder(context, CHANNEL_RESULT)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(delivery.title)
                    .setContentText(delivery.text)
                    .setStyle(Notification.BigTextStyle().bigText(delivery.text))
                    .setContentIntent(openApp(context, delivery.threadId))
                    .setAutoCancel(true)
                    .build())
                is Delivery.Notice -> nm.notify(nextResultId(), Notification.Builder(context, CHANNEL_RESULT)
                    // Retain TaskService's system component identity while showing the new product name.
                    .setSmallIcon(R.drawable.ic_notification).setContentTitle("ULTRON-PRO")
                    .setContentText(delivery.text).setContentIntent(openApp(context, delivery.threadId)).setAutoCancel(true)
                    .build())
                is Delivery.Ask, is Delivery.Progress, is Delivery.Image -> {}
            }
            return SendOutcome.Delivered
        }

        /** The time limit for questioning and answering: handed over to AgentLoop, the number of minutes written on the notification and card also comes from here. */
        const val INPUT_TIMEOUT_MS = AgentLoop.DEFAULT_INPUT_TIMEOUT_MS
        const val INPUT_TIMEOUT_MINUTES = INPUT_TIMEOUT_MS / 60_000
        const val ACTION_START = "com.wangzan101.ultronpro.task.START"
        const val ACTION_ENQUEUE_FOLLOWUP = "com.wangzan101.ultronpro.task.ENQUEUE_FOLLOWUP"
        const val ACTION_DRAIN_FOLLOWUPS = "com.wangzan101.ultronpro.task.DRAIN_FOLLOWUPS"
        const val ACTION_START_TRIGGER = "com.wangzan101.ultronpro.task.START_TRIGGER"
        const val ACTION_START_MCP = "com.wangzan101.ultronpro.task.START_MCP"
        const val ACTION_START_CHANNEL = "com.wangzan101.ultronpro.task.START_CHANNEL"
        const val ACTION_CANCEL_MCP = "com.wangzan101.ultronpro.task.CANCEL_MCP"
        const val ACTION_CANCEL = "com.wangzan101.ultronpro.task.CANCEL"
        internal const val ACTION_STOP_CHANNEL_THREAD = "com.wangzan101.ultronpro.task.STOP_CHANNEL_THREAD"
        const val ACTION_RESUME = "com.wangzan101.ultronpro.task.RESUME"
        const val ACTION_TAKE_OVER = "com.wangzan101.ultronpro.task.TAKE_OVER"
        const val ACTION_HAND_BACK = "com.wangzan101.ultronpro.task.HAND_BACK"
        const val ACTION_FINISHED_MYSELF = "com.wangzan101.ultronpro.task.FINISHED_MYSELF"
        const val ACTION_SKIP = "com.wangzan101.ultronpro.task.SKIP"
        /** Press the system return key in the web page takeover interface: leave it alone for now and return to wait for takeover. */
        const val ACTION_PUT_ASIDE = "com.wangzan101.ultronpro.task.PUT_ASIDE"
        /** The "first wait" on the takeover button is available at [Takeover.waitKey]. */
        const val EXTRA_WAIT_KEY = "com.wangzan101.ultronpro.task.WAIT_KEY"
        const val ACTION_ANSWER = "com.wangzan101.ultronpro.task.ANSWER"
        const val ACTION_APPROVE = "com.wangzan101.ultronpro.task.APPROVE"
        /** All similar types in this task agree (only confirmations that can be selected in this way have this button, see [TaskState.WaitingConfirmation.taskWide]). */
        const val ACTION_APPROVE_TASK = "com.wangzan101.ultronpro.task.APPROVE_TASK"
        /** Close the page (button on the notification) that remains in the background after the task is completed. */
        const val ACTION_CLOSE_KEPT_PAGE = "com.wangzan101.ultronpro.task.CLOSE_KEPT_PAGE"
        const val ACTION_DECLINE = "com.wangzan101.ultronpro.task.DECLINE"
        /** When the scheduled task fails for so many consecutive times (including this time), the result notification indicates the continuous failure. */
        internal const val FAILURE_STREAK_NOTICE = 3
        internal const val EXTRA_GOAL = "goal"
        internal const val EXTRA_MESSAGE_ID = "message_id"
        internal const val EXTRA_BRIEF = "brief"
        internal const val EXTRA_SOURCE = "source"
        internal const val EXTRA_CONVERSATION = "conversation"
        internal const val EXTRA_TRIGGER_KEY = "trigger_key"
        internal const val EXTRA_TRIGGER_ACTION = "trigger_action"
        internal const val EXTRA_TRIGGER_THREAD = "trigger_thread"
        internal const val EXTRA_TRIGGER_CONDITION = "trigger_condition"
        internal const val EXTRA_PREAUTHORIZED_CALL_NUMBER = "preauthorized_call_number"
        /** The plan of the mini application data source: the id of the mini application, this run can only write it (design draft §9.1). */
        internal const val EXTRA_MINIAPP = "miniapp"
        internal const val EXTRA_MINIAPP_FEED = "miniapp_feed"
        internal const val EXTRA_MCP_ID = "mcp_id"
        internal const val EXTRA_ATTENDANCE = "attendance"
        internal const val EXTRA_CHANNEL_ID = "channel_id"
        internal const val EXTRA_PEER_ID = "peer_id"
        /** The group id of that round in the group (see ChannelPeer.group); not included in private chat. */
        internal const val EXTRA_PEER_GROUP = "peer_group"
        internal const val EXTRA_PEER_REPLY_REFERENCE = "peer_reply_reference"
        internal const val EXTRA_TRIGGER_CHANNEL_THREAD = "trigger_channel_thread"
        internal const val EXTRA_CHANNEL_MESSAGE_ID = "channel_message_id"
        internal const val EXTRA_ANSWER = "answer"
        /** The number of the task to which the notification button belongs ([TaskRun.key]). */
        const val EXTRA_RUN = "com.wangzan101.ultronpro.task.RUN"
        /** Wait for up to this long for the user to answer and confirm, and then press Disagree (the task will not always be hung when not next to the phone, and it will never automatically agree). */
        const val CONFIRM_TIMEOUT_MS = 15 * 60_000L
        internal const val KEY_REPLY = "reply"
        const val CHANNEL_ATTENTION = "task_attention"
        const val CHANNEL_PROGRESS = "task_progress"
        /** The "Cluster-to-computer" resident notice is available on a single channel: the user can turn it off or fold it in the system without the task progress (#957). */
        const val CHANNEL_COMPUTER = "computer_link"
        const val CHANNEL_RESULT = "task_result_v2"
        internal const val OLD_CHANNEL_RESULT = "task_result"
        /** The level of the channel that you are required to set up; "need you" (take over, ask questions, confirm) and the result are to pop up, and keep quiet. */
        internal val CHANNEL_IMPORTANCE = mapOf(
            CHANNEL_PROGRESS to NotificationManager.IMPORTANCE_LOW,
            CHANNEL_RESULT to NotificationManager.IMPORTANCE_HIGH,
            CHANNEL_ATTENTION to NotificationManager.IMPORTANCE_HIGH,
            CHANNEL_COMPUTER to NotificationManager.IMPORTANCE_MIN,
        )
        internal const val ID_PROGRESS = 1
        internal const val ID_ATTENTION = 3
        /** The resident notification of the page left in the background (there is only one page globally, regardless of slot). */
        internal const val ID_KEPT = 4
        /** The number shared by the unlocking guard and the lockback failure warning (one globally, the warning replaces the guard). */
        internal const val ID_RELOCK = 5
        /** The grace period for waiting for the home screen to be idle before locking back: when the user has moved the home screen during the waiting period, the lock will be locked only if there is no further movement during this period. */
        internal const val RELOCK_IDLE_GRACE_MS = 5_000L
        /** The number and interval of waiting for system confirmation after the lockback action is issued. */
        internal const val RELOCK_POLL_TRIES = 20
        internal const val RELOCK_POLL_MS = 100L
        internal const val REQUEST_CLOSE_KEPT = 99
        /** The task notification number and request code of the nth slot are increased by n × it; the first slot is the same as when only one task is run. */
        internal const val SLOT_STRIDE = 100
        /** The number segment of the result notification in parallel is outside the slot number; used cyclically, up to this many pieces can be left at the same time. */
        internal const val ID_RESULT_FIRST = 10_000
        internal const val RESULT_IDS = 1_000
        internal val resultCount = AtomicInteger()
        internal val TAKEOVER_QUEUED: String get() = tr(R.string.task_takeover_queued)
        internal const val TAG = "UltronProTask"
        val TOO_OLD: String get() = tr(R.string.task_too_old)
        internal val PREPARING: String get() = tr(R.string.runtime_preparing)
        val SHELL_DIED: String get() = tr(R.string.task_shell_died)

        /** Which of the loop states can be written out by publishing. */
        internal fun loopMayPublish(state: TaskState) = state.isActive()


        /**
         * Start a task; queue when other conversations are busy. If messageId is not empty, it will be processed as an interruption.
         * [goal] is the original language of the user; [brief] is the supplementary description attached to the front-office assignment, which is given in the context of the mission by the description of ULTRON-PRO and is not the original language of the user.
         * Remove the mark of the mini-application page value from the incoming words (the words pasted, shared, voice, and transferred from the front desk happen to have these two invisible characters and cannot be regarded as values filled in on the page);
         * Only the activity of the small application page ([startFromPage]) comes in with the tag.
         */
        fun start(context: Context, goal: String, conversationId: String? = null, messageId: String? = null, brief: String? = null) =
            send(context, startExtras(goal, conversationId, messageId, brief))

        /** Small application page job (ask_ultronpro): The values filled in in the target page are marked with [PageValues.mark], handed over to the task as they are, and packaged into data when handed over to the model. */
        fun startFromPage(context: Context, goal: String, conversationId: String) =
            send(context, startExtras(goal, conversationId, null, null, fromPage = true))

        private fun send(context: Context, extras: List<Pair<String, String>>) {
            context.startForegroundService(
                Intent(context, TaskService::class.java).setAction(ACTION_START)
                    .apply { extras.forEach { (k, v) -> putExtra(k, v) } },
            )
        }

        /** [start] The request sent contains several items; if not, it will not be included. */
        internal fun startExtras(goal: String, conversationId: String?, messageId: String?, brief: String?,
            fromPage: Boolean = false): List<Pair<String, String>> =
            listOfNotNull(EXTRA_GOAL to (if (fromPage) goal else PageValues.plain(goal)), conversationId?.let { EXTRA_CONVERSATION to it },
                messageId?.let { EXTRA_MESSAGE_ID to it }, brief?.let { EXTRA_BRIEF to PageValues.plain(it) })

        /**
         * Users clearly chose "queuing": First, they called to write the original words in a durable book, then they gave them to the service.
         * When the background service is blocked by the system, the queue items have been safely saved and can be run again next time the conversation is opened.
         * [startIfIdle] is false and only places the order: the original task is still waiting for the completion of the previous unrelated task and cannot be started in front of it.
         */
        fun enqueueFollowUp(context: Context, conversationId: String, messageId: String, said: String,
            source: QueuedSource = QueuedSource.Explicit, startIfIdle: Boolean = true): Boolean {
            // If the user is queued: remove the tag for the small application page value (see [start])
            val text = PageValues.plain(said)
            if (text.isBlank()) return false
            val app = context.applicationContext as? com.wangzan101.ultronpro.UltronProApp ?: return false
            val item = QueuedFollowUp(messageId, conversationId, text, System.currentTimeMillis(), source)
            if (!app.followUpQueue.add(item)) return false
            if (startIfIdle) runCatching {
                context.startService(
                    Intent(context, TaskService::class.java).setAction(ACTION_ENQUEUE_FOLLOWUP)
                        .putExtra(EXTRA_GOAL, text).putExtra(EXTRA_CONVERSATION, conversationId)
                        .putExtra(EXTRA_MESSAGE_ID, messageId).putExtra(EXTRA_SOURCE, source.name),
                )
            }
            return true
        }

        /** When opening a conversation: This conversation still has the next item queued and there are no tasks running, so let the service pick up the next item and start it. */
        fun drainFollowUps(context: Context, conversationId: String) {
            val app = context.applicationContext as? com.wangzan101.ultronpro.UltronProApp ?: return
            if (!app.followUpQueue.contains(conversationId)) return
            runCatching {
                context.startService(
                    Intent(context, TaskService::class.java).setAction(ACTION_DRAIN_FOLLOWUPS)
                        .putExtra(EXTRA_CONVERSATION, conversationId),
                )
            }
        }

        /**
         * [checkGoal] is a read-only check goal, [condition] is the original text of the user condition that can be seen by people; the action still uses [goal].
         * When [miniappId] is not null, this is the plan of the mini-application data source. Run can only write this mini-application; [miniappFeed] is the data source, and the lines written in are recorded under its name.
         */
        fun startTrigger(context: Context, goal: String, threadId: String, windowKey: String,
            checkGoal: String? = null, condition: String? = null, preauthorizedCallNumber: String? = null,
            miniappId: String? = null, miniappFeed: String? = null, channelPeer: ChannelPeer? = null) {
            val checking = checkGoal != null
            // CPU: will be out of service as soon as the alarm broadcast is over
            TriggerHandoffWake.hold(context)
            try {
                context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_TRIGGER)
                    .putExtra(EXTRA_GOAL, PageValues.plain(checkGoal ?: goal)).putExtra(EXTRA_CONVERSATION, threadId)
                    .putExtra(EXTRA_TRIGGER_KEY, windowKey).putExtra(EXTRA_TRIGGER_THREAD, threadId)
                    .apply {
                        if (checking) putExtra(EXTRA_TRIGGER_ACTION, PageValues.plain(goal)).putExtra(EXTRA_TRIGGER_CONDITION, condition?.let(PageValues::plain))
                        if (!preauthorizedCallNumber.isNullOrBlank()) {
                            putExtra(EXTRA_PREAUTHORIZED_CALL_NUMBER, preauthorizedCallNumber)
                        }
                        if (miniappId != null) putExtra(EXTRA_MINIAPP, miniappId)
                        if (miniappId != null && miniappFeed != null) putExtra(EXTRA_MINIAPP_FEED, miniappFeed)
                        // The checkout is off the grid: read-only, not on the line; the move is going back to the plan
                        if (channelPeer != null && !checking) putExtra(EXTRA_CHANNEL_ID, channelPeer.channelId)
                            .putExtra(EXTRA_PEER_ID, channelPeer.peerId).putExtra(EXTRA_TRIGGER_CHANNEL_THREAD, channelPeer.threadId)
                            .putExtra(EXTRA_PEER_GROUP, channelPeer.group)
                    })
            } catch (e: Exception) {
                TriggerHandoffWake.release()
                throw e
            }
        }

        /** Tasks handed over from the channel retain the reply address; the message number is persisted and deduplicated by the registry. */
        fun startChannel(context: Context, peer: ChannelPeer, messageId: String, goal: String) {
            context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_CHANNEL)
                .putExtra(EXTRA_GOAL, PageValues.plain(goal)).putExtra(EXTRA_CONVERSATION, peer.threadId)
                .putExtra(EXTRA_CHANNEL_ID, peer.channelId).putExtra(EXTRA_PEER_ID, peer.peerId).putExtra(EXTRA_PEER_GROUP, peer.group)
                .putExtra(EXTRA_PEER_REPLY_REFERENCE, peer.replyReference).putExtra(EXTRA_CHANNEL_MESSAGE_ID, messageId))
        }

        /** The task handed over by the computer ([RemoteTaskHub]): recorded in [conversation], the source is recorded as MCP. */
        fun startMcp(context: Context, goal: String, conversation: String, externalId: String, attendance: Attendance) {
            context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_MCP)
                .putExtra(EXTRA_GOAL, PageValues.plain(goal)).putExtra(EXTRA_CONVERSATION, conversation)
                .putExtra(EXTRA_MCP_ID, externalId).putExtra(EXTRA_ATTENDANCE, attendance.name))
        }

        fun cancelMcp(context: Context, externalId: String) {
            val state = (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).taskState
            if (state.runs.value.none { it.mcpExternalId == externalId }) return
            context.startService(Intent(context, TaskService::class.java).setAction(ACTION_CANCEL_MCP)
                .putExtra(EXTRA_MCP_ID, externalId))
        }

        /**
         * The channel owner issued a stop command: stop the running and queuing tasks in the channel conversation, the queuing messages that have not yet started, and return to stop a few items (counted at this moment).
         * There is no service without tasks.
         */
        fun stopChannelThread(context: Context, peer: ChannelPeer): Int {
            val app = context.applicationContext as? com.wangzan101.ultronpro.UltronProApp ?: return 0
            val count = app.taskState.runs.value.count { it.channelPeer.sameThread(peer) } +
                app.followUpQueue.pendingFor(peer.threadId).count { it.channelPeer.sameThread(peer) }
            if (count == 0) return 0
            runCatching {
                context.startService(Intent(context, TaskService::class.java).setAction(ACTION_STOP_CHANNEL_THREAD)
                    .putExtra(EXTRA_CHANNEL_ID, peer.channelId).putExtra(EXTRA_CONVERSATION, peer.threadId))
            }.onFailure { return 0 }
            return count
        }

        /** [runKey] See [send]; the button in the application carries the task number of the dialogue on the screen and will not fall to other tasks. */
        fun cancel(context: Context, runKey: String? = null) = send(context, ACTION_CANCEL, runKey = runKey)

        /** User clicks "Go on": The transferred App will be moved back to the ULTRON-PRO screen. */
        fun resume(context: Context, runKey: String? = null) = send(context, ACTION_RESUME, runKey = runKey)

        /** "I'm handling it": move App to the main screen and restore its voice. */
        fun takeOver(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_TAKE_OVER, waitKey, runKey)

        /** "Casted": Move back to virtual screen, re-mute, Agent, read screen verification and continue. */
        fun handBack(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_HAND_BACK, waitKey, runKey)

        /** "I'm done myself": moving back to the virtual screen, Agent, checking the results and closing. */
        fun finishedMyself(context: Context, waitKey: Int? = null, runKey: String? = null) =
            send(context, ACTION_FINISHED_MYSELF, waitKey, runKey)

        /** "Stumping": Without handling this step, Agent has changed its way or reported it as it did when it received "no return". */
        fun skip(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_SKIP, waitKey, runKey)

        fun putAside(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_PUT_ASIDE, waitKey, runKey)

        /** Answer Agent (ask_user). */
        fun answer(context: Context, text: String, runKey: String? = null) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ANSWER, text)
                    .apply { if (runKey != null) putExtra(EXTRA_RUN, runKey) },
            )
        }

        /** Agree with the declaration numbered [key] ([ConfirmationNotifier.requestKey]); if it has been replaced by another declaration, it will not count. */
        fun approve(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_APPROVE, key, runKey)

        /** Agree with the declaration numbered [key], and do not ask for similar tasks in this task. */
        fun approveForTask(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_APPROVE_TASK, key, runKey)

        /** Disagree: Agent will no longer try this operation and end after reporting the status quo. */
        fun decline(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_DECLINE, key, runKey)

        internal fun confirm(context: Context, action: String, key: Int, runKey: String?) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(action).putExtra(ConfirmationNotifier.EXTRA_REQUEST, key)
                    .apply { if (runKey != null) putExtra(EXTRA_RUN, runKey) },
            )
        }

        /** The current status of the task; when the task is no longer available, it is Idle (the action is invalid). When [runKey] is empty, it is the displayed task. */
        internal fun stateFor(context: Context, runKey: String?): TaskState {
            val state = (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).taskState
            return if (runKey == null) state.state.value else state.runs.value.firstOrNull { it.key == runKey }?.state?.value ?: TaskState.Idle
        }

        /** When [runKey] is empty, it acts on the task being displayed, otherwise it only acts on the task. */
        internal fun send(context: Context, action: String, waitKey: Int? = null, runKey: String? = null) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(action).apply {
                    if (waitKey != null) putExtra(EXTRA_WAIT_KEY, waitKey)
                    if (runKey != null) putExtra(EXTRA_RUN, runKey)
                },
            )
        }

        internal fun TaskState.isActive() = when (this) {
            TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> false
            else -> true
        }

        internal fun resultDelivery(deliveryId: String, threadId: String, end: TaskState, failureStreak: Int?): Delivery.Result {
            val (title, text) = describe(end)
            return if (failureStreak == null) Delivery.Result(deliveryId, threadId, text, title = title)
            else Delivery.Result(deliveryId, threadId, "$text\n${tr(R.string.trigger_failed_streak_hint)}",
                title = tr(R.string.trigger_failed_streak, failureStreak))
        }

        /** The title and text of the notification; [appLabel] replace the package name with the App name. */
        internal fun describe(state: TaskState, appLabel: (String) -> String = { it }): Pair<String, String> = when (state) {
            TaskState.Idle -> "ULTRON-PRO" to ""
            is TaskState.Running -> tr(R.string.task_running) to (state.progress?.let(StatusCopy::progress) ?: when {
                state.step == 0 -> state.note
                else -> tr(R.string.task_step_note, state.step, state.note).trimEnd(':', ' ')
            })
            is TaskState.Held -> when {
                state.reason == TaskGate.LOCKED -> tr(R.string.task_wait_unlock) to tr(R.string.task_wait_unlock_body)
                state.reason.queued -> tr(R.string.chat_queued) to state.reason.why
                state.reason.waitingSeat -> tr(R.string.task_running) to state.reason.why
                state.reason.resumable -> tr(R.string.chat_paused) to state.reason.why
                else -> tr(R.string.chat_waiting_for_you) to state.reason.why
            }
            is TaskState.WaitingTakeover -> tr(R.string.takeover_title) to state.message
            is TaskState.WaitingInput -> tr(R.string.input_title) to state.prompt
            is TaskState.WaitingConfirmation -> ConfirmationCopy.title(state.request) to ConfirmationCopy.body(state.request, appLabel(state.request.app))
            is TaskState.Succeeded ->
                if (!state.doubtful) tr(R.string.task_done) to state.answer
                else tr(R.string.chat_unverified) to (state.note?.let { tr(R.string.task_reason, it) + "\n" }.orEmpty() + state.answer)
            is TaskState.Failed -> tr(R.string.task_not_done) to state.reason
            TaskState.Cancelled -> tr(R.string.task_stopped) to tr(R.string.task_stopped_body)
        }
    }
}
