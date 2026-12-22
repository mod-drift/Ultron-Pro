package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.i18n.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.channel.ownerNoticePeer
import com.wangzan101.ultronpro.channel.pushToOwnerChannel
import com.wangzan101.ultronpro.channel.sendOwnerNotice
import com.wangzan101.ultronpro.core.run.DeliveryState
import com.wangzan101.ultronpro.core.trigger.TriggerStore
import com.wangzan101.ultronpro.settings.SystemPermissions
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.ui.MainActivity
import com.wangzan101.ultronpro.core.trigger.Scheduled
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.TriggerEngine
import com.wangzan101.ultronpro.core.trigger.ConditionOutcome
import com.wangzan101.ultronpro.core.trigger.TriggerSnapshot
import com.wangzan101.ultronpro.core.trigger.TriggerWindow
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState
import com.wangzan101.ultronpro.core.trigger.rescheduledTo
import com.wangzan101.ultronpro.core.trigger.reopenedIfRanAndMoved
import com.wangzan101.ultronpro.core.trigger.EditedSchedule
import com.wangzan101.ultronpro.core.trigger.afterCheck
import com.wangzan101.ultronpro.core.trigger.conditionCheckGoal
import com.wangzan101.ultronpro.core.trigger.revertFire
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunPhase
import com.wangzan101.ultronpro.core.run.StoredRun
import com.wangzan101.ultronpro.core.run.neverStartedScheduled
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The fixed reminder only writes the conversation and delivery ledger, the number is used for deduplication and update receipts, and there is no task running record. */
internal const val REMINDER_RUN_PREFIX = "reminder:"

/** A thin shell for the Android alarm clock; the time and deduplication are determined by the persistent TriggerStore, and the alarm clock broadcast can be repeated. */
object TriggerRuntime {
    private var recovered = false
    /** Save and set the alarm clock; when the system does not allow the alarm clock to be on time (it may not be on time or unable to get up), the user will be guided to turn it on once, and the results will tell you whether there is any prompt. */
    @Synchronized fun schedule(context: Context, definition: TriggerDefinition, original: TriggerDefinition? = null): Scheduled {
        val store = store(context)
        if (original != null) check(store.edit(definition, original)) { tr(R.string.trigger_deleted) }
        else store.upsert(definition)
        engine(context, store).rearm(System.currentTimeMillis())
        val granted = canScheduleExactly(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Only if the notice is sent; no more to try again
        val notified = ExactAlarmGuide.shouldPrompt(granted, prefs.getBoolean(PROMPTED, false)) && promptExactAlarm(context)
        if (notified) prefs.edit().putBoolean(PROMPTED, true).apply()
        return Scheduled(granted, notified, reminderNotificationsBlocked =
            definition.reminderText != null && !reminderNotificationsOn(context))
    }

    /** Model editing is still limited to this conversation; it is saved after review in the same lock, and plans that have been deleted or changed ownership cannot be written back. */
    @Synchronized fun edit(context: Context, threadId: String, id: String,
        change: (TriggerDefinition) -> TriggerDefinition): EditedSchedule? {
        val current = store(context).get(id)?.takeIf { it.threadId == threadId } ?: return null
        val plan = change(current).reopenedIfRanAndMoved(current, store(context).windows())
        if (plan.id != id || plan.threadId != threadId) return null
        return EditedSchedule(plan, schedule(context, plan, original = current))
    }

    /** The system 'alarm clocks and alarms' authorization page (Anjo 12 up). */
    fun exactAlarmSettings(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The first time I created a scheduled task without permission: send a notification and click to open the authorization page (the task runs in the background and does not jump directly to the page). Return notification has been sent. */
    private fun promptExactAlarm(context: Context): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return false
        TaskService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, PROMPTED.hashCode(), exactAlarmSettings(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return runCatching { notifications.notify(PROMPTED.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(ExactAlarmGuide.TITLE)
            .setContentText(ExactAlarmGuide.BODY).setStyle(Notification.BigTextStyle().bigText(ExactAlarmGuide.BODY))
            .setContentIntent(open).setAutoCancel(true).build()) }
            .onFailure { UltronProLog.w("UltronProTrigger", "exact alarm prompt failed", it) }.isSuccess
    }

    @Synchronized fun rearm(context: Context) {
        engine(context, store(context)).rearm(System.currentTimeMillis())
    }

    @Synchronized fun fire(context: Context) {
        engine(context, store(context)).fire(System.currentTimeMillis())
    }

    /** After the device time zone changes, the local time plan following the old device time zone is recalculated to the new time zone; other time zones are explicitly fixed. Without a baseline (first time use) just note the current time zone. */
    @Synchronized fun syncTimeZone(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = ZoneId.systemDefault().id
        val previous = prefs.getString(KEY_DEVICE_ZONE, null)
        prefs.edit().putString(KEY_DEVICE_ZONE, current).apply()
        if (previous == null || previous == current) return
        engine(context, store(context)).rezone(System.currentTimeMillis(), previous, ZoneId.of(current))
    }

    @Synchronized fun delivered(context: Context, key: String) {
        val store = store(context)
        store.mark(key, TriggerWindowState.Delivered)
        store.retireDeliveredOneShots()
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun actionFailed(context: Context, key: String, reason: String) {
        val store = store(context)
        if (store.windows().none { it.key == key }) return
        if (store.mark(key, TriggerWindowState.Failed, reason.take(160))) finishQueuedRuns(context, key)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun interrupted(context: Context, key: String, reason: String) {
        val store = store(context)
        if (!store.mark(key, TriggerWindowState.Unknown, reason)) return
        store.windows().firstOrNull { it.key == key }?.let { window ->
            store.get(window.triggerId)?.let { trigger ->
                if (!hasSavedResult(context, key)) runCatching { reportUncertain(context, trigger, key) }
                    .onFailure { UltronProLog.w("UltronProTrigger", "could not report interrupted task", it) }
            }
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    /** The service can stop after a result is persisted while outcome judging still runs in the app scope. */
    @Synchronized fun recoverAfterServiceStop(context: Context) {
        val store = store(context)
        recoverActive(context, store, "task service stopped before result confirmation")
        rearm(context)
    }

    @Synchronized fun checked(context: Context, key: String, goal: String, threadId: String, outcome: ConditionOutcome) {
        val store = store(context)
        val window = store.windows().firstOrNull { it.key == key && it.state == TriggerWindowState.Dispatched } ?: return
        if (outcome is ConditionOutcome.Error) {
            store.mark(window.key, TriggerWindowState.Failed, outcome.reason)
            return
        }
        outcome as ConditionOutcome.Checked
        val trigger = store.get(window.triggerId) ?: return
        val decision = trigger.afterCheck(outcome, System.currentTimeMillis(), slotMs = window.dueAtMs)
        store.upsert(decision.next)
        if (!decision.fire) {
            store.mark(window.key, TriggerWindowState.Skipped, decision.reason)
            return
        }
        store.mark(window.key, TriggerWindowState.ActionDispatched)
        try { startTrigger(context, trigger, key, checking = false, goal = goal, threadId = threadId) }
        catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e, before = trigger) }
    }

    @Synchronized fun list(context: Context): List<TriggerDefinition> = store(context).all()

    /** This plan failed several times before [key] this time, see [com.wangzan101.ultronpro.core.trigger.failureStreakBefore]. */
    @Synchronized fun failureStreakBefore(context: Context, key: String): Int = com.wangzan101.ultronpro.core.trigger.failureStreakBefore(store(context).windows(), key)

    fun canScheduleExactly(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    @Synchronized fun snapshot(context: Context): TriggerSnapshot = store(context).let {
        TriggerSnapshot(it.all(), it.windows())
    }

    /** Pause or resume; return false when it cannot be changed (there is no such plan, resume the one-time plan that ran), see [TriggerEngine.setEnabled]. */
    @Synchronized fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean =
        store(context).let { engine(context, it).setEnabled(id, enabled, System.currentTimeMillis()) }

    @Synchronized fun remove(context: Context, id: String) {
        val store = store(context)
        store.remove(id)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun reschedule(context: Context, id: String, nextAtMs: Long) {
        val store = store(context)
        store.get(id)?.let { trigger ->
            store.upsert(trigger.rescheduledTo(nextAtMs, store.windows()))
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun runNow(context: Context, id: String) {
        val store = store(context)
        val trigger = store.get(id) ?: error(tr(R.string.trigger_deleted))
        val window = store.claimNow(id, System.currentTimeMillis()) ?: error(tr(R.string.trigger_busy))
        try {
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else startTrigger(context, trigger, window.key)
            store.mark(window.key, TriggerWindowState.Dispatched)
        } catch (e: Exception) {
            reportStartFailure(context, store, trigger, window.key, e)
            throw e
        } finally {
            engine(context, store).rearm(System.currentTimeMillis())
        }
    }

    private fun store(context: Context): FileTriggerStore {
        val store = FileTriggerStore(File(context.filesDir, "triggers-v3.json"))
        if (!recovered) {
            recoverActive(context, store, "process restarted before result was confirmed")
            recovered = true
        }
        return store
    }

    private fun recoverActive(context: Context, store: FileTriggerStore, reason: String) {
        val app = context.applicationContext as UltronProApp
        val runs = app.runStore.all()
        val active = store.windows().filter { it.state in setOf(
            TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched,
        ) }
        val activeKeys = active.mapTo(mutableSetOf()) { it.key }
        // When the window is closed and the process exits, the closing is not completed.
        runs.filter { it.neverStartedScheduled && it.triggerWindowKey !in activeKeys }
            .forEach { run -> runCatching { app.runStore.save(run.copy(phase = RunPhase.Ended)) } }
        active.forEach { window ->
            val trigger = store.get(window.triggerId)
            when {
                window.key in sendingReminders -> Unit // Job service stopped affecting the ongoing delivery of alarms in the application field
                trigger?.reminderText != null && window.state == TriggerWindowState.Dispatched -> {
                    // The previous process may have already sent it, and it cannot be resent according to the currently bound channel.
                    store.mark(window.key, TriggerWindowState.Unknown)
                }
                trigger?.reminderText != null -> runCatching { deliverReminder(context, store, trigger, window.key) }
                    .onFailure { error -> store.mark(window.key, TriggerWindowState.Unknown, error::class.simpleName) }
                // This mission has not been registered (only handover records) or is queuing, and has not started at all: re-dispatch when it is still queuing; no "results to be confirmed" or hints to verify
                trigger != null && neverStartedScheduledRun(runs, window.key) != null ->
                    restartQueued(context, store, trigger, window)
                else -> {
                    if (store.mark(window.key, TriggerWindowState.Unknown, reason)) finishQueuedRuns(context, window.key)
                    if (trigger != null && !hasSavedResult(context, window.key))
                        runCatching { reportUncertain(context, trigger, window.key) }
                            .onFailure { error -> UltronProLog.w("UltronProTrigger", "could not report recovered task", error) }
                }
            }
        }
    }

    /**
     * The task dispatched during this period has not started execution (the task service has not been registered after dispatching, or the process is recycled/restarted while it is still queued, or the task service is lost while queued): resend according to the original period, while it is still queued.
     * Reassignments keep the handover records.([startTrigger]),It's the old record.;I'm gonna have to do it when I can't get out.(Window Log Failed),
     * Not "results to be confirmed.",And don't leave the window in progress.(If you keep it. claimDue/claimNow I'll skip this plan all the time.)。
     */
    private fun restartQueued(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, window: TriggerWindow) {
        // The condition plan is for a read-only check at the check-up stage; the one time the action is checked, press ActionDispatched
        val checking = window.state != TriggerWindowState.ActionDispatched
        try {
            startTrigger(context, trigger, window.key, checking)
        } catch (error: Exception) {
            runCatching { reportStartFailure(context, store, trigger, window.key, error) }
                .onFailure { failure -> UltronProLog.w("UltronProTrigger", "could not report restart failure", failure) }
            return
        }
        // The one who had already been posted before the dispatch, this time, as the TriggerEngine.fire has been sent
        if (window.state == TriggerWindowState.Claimed) runCatching { store.mark(window.key, TriggerWindowState.Dispatched) }
    }

    /**
     * Give [key] to the task service this time according to the plan; when [checking], the conditional plan sends a read-only check first (the unconditional plan is the same).
     * The actions of reaching the point, executing immediately, redistributing after restarting, and passing the conditions all go through here: first leave a handover record ([triggerHandoff]) in the running ledger, and then send it to the task service.
     * When the process is killed between dispatch and registration, recovery can recognize that this time it has not started yet.
     */
    private fun startTrigger(context: Context, trigger: TriggerDefinition, key: String, checking: Boolean = true,
        goal: String = trigger.goal, threadId: String = trigger.threadId) {
        (context.applicationContext as UltronProApp).runStore.save(
            triggerHandoff(key, threadId, goal, ConversationStore.shared(context).epoch(threadId)))
        TaskService.startTrigger(context, goal, threadId, key,
            if (checking) trigger.conditionCheckGoal(ZoneId.systemDefault()) else null,
            if (checking) trigger.conditionGoal else null,
            trigger.preauthorizedCallNumber, trigger.miniappId, trigger.miniappFeed, trigger.channelPeer)
    }

    private fun engine(context: Context, store: FileTriggerStore) = TriggerEngine(store,
        { at -> arm(context, at) }, isIdle = { !((context.applicationContext as UltronProApp).taskState.busy.value) }) { trigger, window ->
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else try { startTrigger(context, trigger, window.key) }
                catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e); throw e }
        }

    private val sendingReminders = mutableSetOf<String>()

    private fun deliverReminder(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, key: String) {
        val text = trigger.reminderText ?: return
        val app = context.applicationContext as UltronProApp
        val conversations = ConversationStore.shared(context)
        val epoch = conversations.epoch(trigger.threadId)
        val posted = notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_reminder), text)
        if (posted) {
            recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Delivered)
            pushToOwnerChannel(app, REMINDER_RUN_PREFIX + key, text, trigger.channelPeer)
            return
        }
        val peer = app.ownerNoticePeer(trigger.channelPeer)
        if (peer == null) {
            recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Failed)
            return
        }
        // Only the channel is available. The network request is executed outside the lock, reread from disks after completion, and edits and other plans between them are maintained.
        // Reminders were posted before leaving the alarm broadcast, and the interruption of the process was readable, but did not claim to have been delivered.
        recordReminder(store, conversations, trigger, key, epoch, DeliveryState.Pending)
        sendingReminders.add(key)
        app.appScope.launch {
            val result = runCatching { app.channels.sendOwnerNotice(app.outbox, REMINDER_RUN_PREFIX + key, text, peer) }
                .getOrDefault(DeliveryState.Uncertain)
            runCatching {
                synchronized(TriggerRuntime) {
                    sendingReminders.remove(key)
                    val current = store(app)
                    if (current.windows().any { it.key == key && it.state == TriggerWindowState.Dispatched }) {
                        recordReminder(current, conversations, trigger, key, epoch, result)
                        engine(app, current).rearm(System.currentTimeMillis())
                    }
                }
            }.onFailure { UltronProLog.w("UltronProTrigger", "could not record reminder delivery", it) }
        }
    }

    private fun reportStartFailure(context: Context, store: FileTriggerStore, trigger: TriggerDefinition,
        key: String, error: Exception, before: TriggerDefinition? = null) {
        val message = tr(R.string.trigger_not_started_body)
        UltronProLog.w("UltronProTrigger", "scheduled task could not start", error)
        if (store.mark(key, TriggerWindowState.Failed, tr(R.string.trigger_start_failed))) finishQueuedRuns(context, key)
        if (before != null) store.get(trigger.id)?.let { store.upsert(it.revertFire(before)) }
        val conversations = ConversationStore.shared(context)
        val runId = "schedule-failed:$key"
        if (conversations.turns(trigger.threadId).none { it.runId == runId }) {
            conversations.append(trigger.threadId, Turn(trigger.goal, message, "failed", runId = runId))
        }
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_not_started), message)
    }

    private fun finishQueuedRuns(context: Context, key: String) {
        val runs = (context.applicationContext as UltronProApp).runStore
        runs.all().filter { it.triggerWindowKey == key && it.neverStartedScheduled }.forEach { queued ->
            runCatching { runs.save(queued.copy(phase = RunPhase.Ended)) }
                .onFailure { error -> UltronProLog.w("UltronProTrigger", "could not close queued run", error) }
        }
    }

    private fun hasSavedResult(context: Context, key: String): Boolean =
        (context.applicationContext as UltronProApp).runStore.all().any {
            it.triggerWindowKey == key && it.reply != null
        }

    private fun reportUncertain(context: Context, trigger: TriggerDefinition, key: String) {
        val message = tr(R.string.trigger_interrupted_body)
        val conversations = ConversationStore.shared(context)
        val runs = (context.applicationContext as UltronProApp).runStore.all()
        writeUncertainTurn(runs, conversations, trigger.threadId, trigger.goal, message, key)
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_unconfirmed), message)
    }

    private fun notifyLocal(context: Context, threadId: String, key: String, title: String, text: String): Boolean = runCatching {
        val notifications = context.getSystemService(NotificationManager::class.java)
        TaskService.ensureChannels(context)
        if (!reminderNotificationsOn(context)) return false
        val open = PendingIntent.getActivity(context, key.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notifications.notify(key.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }.onFailure { UltronProLog.w("UltronProTrigger", "reminder notification failed", it) }.isSuccess

    private fun arm(context: Context, atMs: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, TriggerAlarmReceiver::class.java).setAction(ACTION)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.cancel(pending)
        val at = atMs
        if (at != null) {
            if (canScheduleExactly(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private const val ACTION = "com.wangzan101.ultronpro.task.TRIGGER_ALARM"
    private const val PREFS = "triggers"
    private const val PROMPTED = "exact_alarm_prompted"
    private const val KEY_DEVICE_ZONE = "device_timezone"
}

/** The channel may not be created before creating the plan. When an existing channel is closed individually, the system will also silently discard the notification. */
internal fun reminderNotificationsOn(context: Context): Boolean {
    if (!SystemPermissions.notificationsOn(context)) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(TaskService.CHANNEL_RESULT) ?: return true
    return channel.importance != NotificationManager.IMPORTANCE_NONE &&
        channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } != true
}

internal fun recordReminder(
    store: TriggerStore, conversations: ConversationStore, trigger: TriggerDefinition, key: String, epoch: Long,
    result: DeliveryState,
) {
    val text = requireNotNull(trigger.reminderText)
    val state = when (result) {
        DeliveryState.Pending -> TriggerWindowState.Dispatched
        DeliveryState.Delivered -> TriggerWindowState.Delivered
        DeliveryState.Failed -> TriggerWindowState.Failed
        else -> TriggerWindowState.Unknown
    }
    val reason = when (state) {
        TriggerWindowState.Delivered -> null
        TriggerWindowState.Failed -> tr(R.string.reminder_not_delivered)
        else -> tr(R.string.trigger_unconfirmed)
    }
    val runId = REMINDER_RUN_PREFIX + key
    val status = when (state) {
        TriggerWindowState.Delivered -> "succeeded"
        TriggerWindowState.Failed -> "failed"
        else -> "unverified"
    }
    val outcome = reason?.let { "$it\n$text" } ?: text
    val existing = conversations.turns(trigger.threadId).firstOrNull { it.runId == runId }
    if (existing == null) {
        conversations.append(trigger.threadId, Turn(trigger.goal, outcome, status, runId = runId), runEpoch = epoch)
    } else if (existing.status == "unverified" && result != DeliveryState.Pending) {
        conversations.updateTurn(trigger.threadId, runId) { it.copy(outcome = outcome, status = status) }
    }
    store.mark(key, state, reason)
    if (state == TriggerWindowState.Delivered) store.retireDeliveredOneShots()
}

/**
 * The handover logs that were left before the assignment were sent to the mission: queue, time-number, and lined up time are "not started" ([neverStartedScheduled]).
 * When the task service registers a new run, it replaces it in the same write (see [com.wangzan101.ultronpro.core.run.RunStore.save]);
 * The process is killed between dispatch and registration, and is reissued as queued, not "results to be confirmed". The window ends with finishQueuedRuns.
 */
internal fun triggerHandoff(key: String, threadId: String, goal: String, epoch: Long): StoredRun =
    StoredRun(RunId("trigger-handoff:$key"), threadId, goal, RunPhase.Queued, triggerWindowKey = key, epoch = epoch)

/**
 * Is the run dispatched during this period still queued and never started? If so, it will be re-sent after restarting, and the result will not be unknown.
 * Runs that have already started, are marked as interrupted by the aftermath, or do not exist in the ledger at all, will be accounted for in the original way.
 */
internal fun neverStartedScheduledRun(runs: List<StoredRun>, windowKey: String): StoredRun? =
    runs.firstOrNull { it.triggerWindowKey == windowKey && it.neverStartedScheduled }

/**
 * Write "out of results" in the dialogue and take the dialogue from the start of this operation (see [StoredRun.epoch]):
 * If the conversation is deleted during operation, the times have been incremented by one. This time the supplement will be discarded by [ConversationStore.append], and the deleted conversation will not be written back.
 * If there is no record of this run (record left by the old version) in the ledger, it will be null, and it will be written as before; if there is already this prompt, it will not be written again.
 */
internal fun writeUncertainTurn(
    runs: List<StoredRun>,
    conversations: ConversationStore,
    threadId: String,
    goal: String,
    message: String,
    key: String,
) {
    val runId = "schedule-uncertain:$key"
    if (conversations.turns(threadId).any { it.runId == runId }) return
    val epoch = runs.lastOrNull { it.triggerWindowKey == key }?.epoch
    conversations.append(threadId, Turn(goal, message, "unverified", runId = runId), runEpoch = epoch)
}

/** The guide to the punctual alarm: a reminder is only made once, and is then kept on the time sheet. */
object ExactAlarmGuide {
    val TITLE: String get() = tr(R.string.trigger_alarm_title)
    val BODY: String get() = tr(R.string.trigger_alarm_body)

    fun shouldPrompt(granted: Boolean, prompted: Boolean): Boolean = !granted && !prompted
}

/** During the goAsync of the alarm clock broadcast, the system supports the CPU for the App; the part dispatched to the task service is supported by [TriggerHandoffWake]. */
class TriggerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.wangzan101.ultronpro.task.TRIGGER_ALARM") return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { TriggerRuntime.fire(context.applicationContext) }
            catch (e: Exception) { UltronProLog.e("UltronProTrigger", "alarm dispatch failed", e) }
            finally { pending.finish() }
        }
    }
}
