package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.i18n.ClockFormat
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.task.reminderNotificationsOn
import com.wangzan101.ultronpro.settings.SystemPermissions
import com.wangzan101.ultronpro.ui.components.NoticeBanner
import com.wangzan101.ultronpro.ui.components.TileTone
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.ultronpro.core.trigger.CONDITION_COOLDOWN
import com.wangzan101.ultronpro.core.trigger.CONDITION_NOT_MET
import com.wangzan101.ultronpro.core.trigger.CONDITION_PLAN_DISABLED
import com.wangzan101.ultronpro.core.trigger.CONDITION_PLAN_EDITED
import com.wangzan101.ultronpro.core.trigger.ConditionNotify
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.TriggerSnapshot
import com.wangzan101.ultronpro.core.trigger.TriggerWindow
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState
import com.wangzan101.ultronpro.core.trigger.canToggle
import com.wangzan101.ultronpro.core.trigger.toCopyPlanDraft
import com.wangzan101.ultronpro.core.trigger.upcoming
import com.wangzan101.ultronpro.task.TriggerRuntime
import com.wangzan101.ultronpro.ui.components.ActionSheet
import com.wangzan101.ultronpro.ui.components.BarIconButton
import com.wangzan101.ultronpro.ui.components.EmptyNote
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import com.wangzan101.ultronpro.ui.components.SheetAction
import com.wangzan101.ultronpro.ui.components.SubPage
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import java.time.Instant
import com.wangzan101.ultronpro.i18n.uiLocale
import java.time.ZoneId
import com.wangzan101.ultronpro.chat.ui.draft
import com.wangzan101.ultronpro.settings.ui.models.refresh

/** Prompt when editing, refresh when returning from system settings. Bound message channels can still be delivered independently. */
@Composable
internal fun ReminderNotificationWarning() {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        blocked = !reminderNotificationsOn(context)
        onPauseOrDispose {}
    }
    if (blocked) {
        NoticeBanner(
            tr(R.string.reminder_notifications_off),
            Modifier.padding(vertical = 8.dp).testTag("reminder-notifications-off").clickable {
                val appSettings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                val target = if (!SystemPermissions.notificationsOn(context)) appSettings else
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, TaskService.CHANNEL_RESULT)
                runCatching { context.startActivity(target) }.recoverCatching { context.startActivity(appSettings) }
            },
            tone = TileTone.Warn,
        )
    }
}

/**
 * Saved timed tasks: two " in progress " " disabled, three lines each (doing what, when and next, last result), right switch.
 * Click a line to raise the operation panel and view execution records. You can manually create a new one in the upper right corner; after saving, let the scheduler rearrange the system alarm clock.
 */
@Composable
fun PlansScreen(
    context: Context, onBack: () -> Unit, onOpenConversation: (String) -> Unit,
    /** On the bottom of the page, "Close the screens may not be available": jump to the group set for "Close and Lock the screens" on the phone. */
    onOpenScreenOff: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var snapshot by remember { mutableStateOf(TriggerRuntime.snapshot(context)) }
    var creating by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TriggerDefinition?>(null) }
    var copying by remember { mutableStateOf<TriggerDefinition?>(null) }
    var deleting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var acting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var viewingHistory by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val deviceAccess = remember(context) {
        (context.applicationContext as? com.wangzan101.ultronpro.UltronProApp)?.deviceAccess?.settings
    }
    //Reread when coming back from system settings
    LifecycleResumeEffect(Unit) {
        snapshot = TriggerRuntime.snapshot(context)
        onPauseOrDispose {}
    }
    fun refresh() { snapshot = TriggerRuntime.snapshot(context) }
    // The task service writes back-office status. The plan is to read again at the point, and then follow up on the "work in progress " and " results to be confirmed " windows.
    LaunchedEffect(Unit) {
        val runs = PlanRunsInFlight()
        while (true) {
            delay(PLAN_POLL_MS)
            if (runs.check(snapshot, System.currentTimeMillis())) refresh()
        }
    }
    fun act(block: () -> Unit = {}): Boolean =
        runCatching { block(); refresh(); error = null }
            .onFailure { error = it.message ?: tr(R.string.op_failed) }
            .isSuccess

    // The one that is on (including running) the last card, the one-off job that is closed and unsuccessful is next; the dial switch changes only in place and does not jump away. See [planSection] in the split
    val nowMs = System.currentTimeMillis()
    val sorted = snapshot.triggers.sortedBy { it.nextAtMs }
    val on = sorted.filter { planSection(it, snapshot.windows, nowMs) == PlanSection.Running }
    val off = sorted.filter { planSection(it, snapshot.windows, nowMs) != PlanSection.Running }
    // The planned target for small-application data sources "is that <Name>」:Press Name miniappId Check.(I've changed my name.),It's not working. id
    val miniAppNames = remember(snapshot) { miniAppNames(context, snapshot.triggers) }
    val feedTitles = remember(snapshot) { feedPlanTitles(context, snapshot.triggers) }

    SubPage(
        tr(R.string.drawer_plans), onBack,
        right = {
            BarIconButton(UltronProIcons.Plus, tr(R.string.plans_add), {
                creating = ConversationStore.shared(context).newConversation()
            })
        },
    ) {
        error?.let { Text(it, Modifier.padding(bottom = 8.dp), style = UltronProType.Caption, color = UltronProTheme.colors.bad) }
        if (snapshot.triggers.any { it.reminderText != null }) ReminderNotificationWarning()
        if (snapshot.triggers.isEmpty()) {
            EmptyNote(tr(R.string.plans_empty))
        }
        listOf(on, off).filter { it.isNotEmpty() }.forEachIndexed { k, plans ->
            if (k > 0) Spacer(Modifier.height(12.dp))
            GroupCard {
                plans.forEachIndexed { i, plan ->
                    val last = latestPlanWindow(snapshot.windows, plan.id)
                    // The one-time plan that expired cannot be drawn (see [canTogglePlan]): the user should change the time to reschedule with "copy one".
                    val canToggleHere = canTogglePlan(plan, snapshot.windows, nowMs)
                    PlanRow(plan, feedTitles[plan.id] ?: plan.reminderText ?: plan.goal, last, first = i == 0, canToggle = canToggleHere,
                        miniApp = plan.miniappId?.let { miniAppNames[it] ?: it },
                        onClick = { acting = plan }, onToggle = { on -> act { TriggerRuntime.setEnabled(context, plan.id, on) } })
                }
            }
        }
        // The screens are out, the screens are closed, and they are only set in line
        if (deviceAccess != null) ScreenOffSummaryRow(deviceAccess, onOpenScreenOff)
        if (snapshot.triggers.isNotEmpty()) FooterNote(tr(R.string.plans_footer))
    }

    acting?.let { plan ->
        ActionSheet(
            feedTitles[plan.id] ?: plan.reminderText ?: plan.goal,
            listOf(
                SheetAction(tr(R.string.plans_open_chat)) { onOpenConversation(plan.threadId) },
                SheetAction(tr(R.string.plans_run_history)) {
                    if (act()) viewingHistory = plan.id
                },
                SheetAction(tr(R.string.plans_run_now)) {
                    if (act { TriggerRuntime.runNow(context, plan.id) }) {
                        Toast.makeText(context, tr(R.string.plans_started_toast), Toast.LENGTH_SHORT).show()
                    }
                },
                SheetAction(tr(R.string.plans_edit_time)) { editing = plan },
                SheetAction(tr(R.string.plans_copy)) { copying = plan },
                SheetAction(tr(R.string.confirm_delete), destructive = true) { deleting = plan },
            ),
            onDismiss = { acting = null },
        )
    }

    viewingHistory?.let { id ->
        PlanRunHistoryDialog(snapshot, id, onDismiss = { viewingHistory = null })
    }

    creating?.let { threadId ->
        PlanEditorDialog(
            original = null,
            newThreadId = threadId,
            onDismiss = { creating = null },
            onSave = { plan ->
                if (act { TriggerRuntime.schedule(context, plan) }) creating = null
            },
            deviceAccess = deviceAccess,
        )
    }

    copying?.let { plan ->
        val draft = remember(plan.id) { plan.toCopyPlanDraft(System.currentTimeMillis()) }
        PlanEditorDialog(
            original = null,
            newThreadId = plan.threadId,
            onDismiss = { copying = null },
            onSave = { copy ->
                if (act { TriggerRuntime.schedule(context, copy) }) copying = null
            },
            initialDraft = draft,
            deviceAccess = deviceAccess,
        )
    }

    editing?.let { plan ->
        PlanEditorDialog(
            original = plan,
            newThreadId = plan.threadId,
            onDismiss = { editing = null },
            onSave = { updated ->
                if (act { TriggerRuntime.schedule(context, updated, original = plan) }) editing = null
            },
            deviceAccess = deviceAccess,
        )
    }
    deleting?.let { plan ->
        UltronProDialog(onDismissRequest = { deleting = null }, title = { Text(tr(R.string.plans_delete_title)) },
            text = { Text(feedTitles[plan.id] ?: plan.goal) },
            confirmButton = { TextButton(onClick = { act { TriggerRuntime.remove(context, plan.id) }; deleting = null }) {
                Text(tr(R.string.confirm_delete), color = UltronProTheme.colors.bad)
            } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancel)) } })
    }
}

@Composable
private fun PlanRunHistoryDialog(snapshot: TriggerSnapshot, planId: String, onDismiss: () -> Unit) {
    val windows = remember(snapshot, planId) { snapshot.recentWindows(planId, 10) }
    val is24Hour = systemUses24Hour()
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_run_history)) },
        text = {
            if (windows.isEmpty()) {
                Text(tr(R.string.plans_never_run))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    windows.forEachIndexed { index, window ->
                        ListRow(
                            icon = null,
                            title = formatPlanTime(window.claimedAtMs, is24Hour),
                            subtitle = windowLabel(window),
                            first = index == 0,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr(R.string.ok_got_it)) } },
    )
}

@Composable
private fun PlanRow(plan: TriggerDefinition, title: String, last: TriggerWindow?, first: Boolean, canToggle: Boolean,
    miniApp: String?, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val status = when (planRowStatus(plan, last)) {
        PlanRowStatus.Running -> tr(R.string.drawer_running)
        PlanRowStatus.RunningNow -> tr(R.string.plans_running_now)
        PlanRowStatus.Done -> tr(R.string.plans_done)
        PlanRowStatus.Checked -> tr(R.string.plans_checked)
        PlanRowStatus.Failed -> tr(R.string.step_failed)
        PlanRowStatus.ResultPending -> tr(R.string.plans_result_pending)
        PlanRowStatus.Paused -> tr(R.string.chat_paused)
    }
    val is24Hour = systemUses24Hour()
    val repeat = planRepeatText(plan, is24Hour)
    val subtitle = plan.conditionGoal?.let {
        tr(if (plan.notifyWhen == ConditionNotify.EachTimeMet) R.string.plans_condition_each else R.string.plans_condition, it, repeat)
    } ?: repeat
    val shownSubtitle = listOfNotNull(miniApp?.let { tr(R.string.miniapp_plan_belongs, it) }, subtitle).joinToString(" · ")
    val c = UltronProTheme.colors
    val detailColor = when {
        last?.state == TriggerWindowState.Delivered -> c.ok
        last?.state == TriggerWindowState.Failed -> c.bad
        !plan.enabled && last?.state == TriggerWindowState.Unknown -> c.warn
        else -> c.ink3
    }
    val detail = when {
        last != null -> lastResult(plan, last, is24Hour)
        !plan.enabled -> status
        else -> tr(R.string.plans_never_run)
    }
    ListRow(
        null, title, shownSubtitle, first = first, titleMaxLines = 2,
        detail = detail,
        detailColor = detailColor,
        onClick = onClick,
    ) { UltronProSwitch(plan.enabled, onToggle, enabled = canToggle) }
}

/** Three sections of the plan page: running, stopped, and completed. */
internal enum class PlanSection { Running, Stopped, Completed }

/** Status in the subtitle: Running, Executing, Completed, Checked, Failed, Result Pending Confirmation, Paused. */
internal enum class PlanRowStatus { Running, RunningNow, Done, Checked, Failed, ResultPending, Paused }

/** This time it has been dispatched but has not yet been decided: enabled will be set to false when the one-time plan is claimed, but this does not count as running. */
private val RUN_IN_FLIGHT = setOf(TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched)

/**
 * Which section the plan belongs to. The latest one is still in transit even if it is running, even if enabled is false (this is the case when the one-time plan is claimed at the end).
 * Completed: The single plan (no interval, no calendar time) is turned off, it is not running this time and the time has passed - the scheduler will delete it after the run is completed and delivered;
 * Stopped: The rest are closed, including the single-time plan that is manually paused by the user and has not yet reached the end (it can be opened again).
 */
internal fun planSection(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): PlanSection = when {
    plan.enabled || latestPlanWindow(windows, plan.id)?.state in RUN_IN_FLIGHT -> PlanSection.Running
    plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs -> PlanSection.Completed
    else -> PlanSection.Stopped
}

/** Row status: Open and writing is running; closed but [last] is still running and writing this time, and cannot be written as paused; the rest depends on the last result. */
internal fun planRowStatus(plan: TriggerDefinition, last: TriggerWindow?): PlanRowStatus = when {
    plan.enabled -> PlanRowStatus.Running
    last != null && last.state in RUN_IN_FLIGHT -> PlanRowStatus.RunningNow
    last?.state == TriggerWindowState.Delivered -> PlanRowStatus.Done
    last?.state == TriggerWindowState.Skipped -> PlanRowStatus.Checked
    last?.state == TriggerWindowState.Failed -> PlanRowStatus.Failed
    last?.state == TriggerWindowState.Unknown -> PlanRowStatus.ResultPending
    else -> PlanRowStatus.Paused
}

/** Comparison of recent windows: first by claim time, then by expiration time, consistent with the sorting of [TriggerSnapshot.recentWindows]. */
private val LATEST_WINDOW_ORDER: Comparator<TriggerWindow> =
    compareBy<TriggerWindow> { it.claimedAtMs }.thenBy { it.dueAtMs }

/**
 * The most recent planned window: Priority is given to the in-transit window, and the rest are based on the claim time and then the expiration time to get the latest (consistent with [TriggerSnapshot.recentWindows]).
 * The in-transit window is normally the most recently claimed one (a new one will not be claimed if it is forfeited). It will also be selected when the manual execution ends early and is claimed after the original period;
 * But an unfinished record that is earlier than the most recent record cannot cover the window that ends later, otherwise segmentation, row status and polling will conflict with each other.
 * You cannot select by expiration time: the expiration time of the original period is earlier, and the ended manual execution window will be selected.
 */
internal fun latestPlanWindow(windows: List<TriggerWindow>, planId: String): TriggerWindow? {
    val mine = windows.filter { it.triggerId == planId }
    val latest = mine.maxWithOrNull(LATEST_WINDOW_ORDER) ?: return null
    return mine.filter { it.state in RUN_IN_FLIGHT && it.claimedAtMs >= latest.claimedAtMs }
        .maxWithOrNull(LATEST_WINDOW_ORDER) ?: latest
}

/**
 * Whether the switch can be flipped. Schedules that are deactivated, one-time (without interval and calendar time) and have passed nextAt cannot be reopened:
 * It may be triggered by an error by manual execution still in "run" or by a previous failure of / skipping to "completed"; opening the clock will be reset by an expired nextAt.
 * The rest is left to [canToggle], the loop plan and the unreached point plan maintain the original behavior.
 */
internal fun canTogglePlan(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): Boolean =
    if (!plan.enabled && plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs) false
    else plan.canToggle(windows)

/** The time in the list: write today and tomorrow directly, and use the medium format of the interface language for the other dates; the hour follows the 12/24-hour format of the system. */
internal fun formatPlanTime(ms: Long, use24Hour: Boolean): String {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val date = PlanTimeFormat.formatFriendlyDate(zdt.toLocalDate(), java.time.LocalDate.now(zdt.zone), tr(R.string.plans_today), tr(R.string.plans_tomorrow), uiLocale())
    return "$date ${ClockFormat.formatTime(zdt.toLocalTime(), use24Hour, uiLocale())}"
}

/** The id → name of the small application used in the list; if there is no plan for the small application, the registration will not be read. If it cannot be read out, the id will be used. */
private fun miniAppNames(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    if (plans.none { it.miniappId != null }) return emptyMap()
    return runCatching { com.wangzan101.ultronpro.miniapp.MiniApps.get(context).store.list().associate { it.id to it.name } }
        .getOrDefault(emptyMap())
}

/**
 * The plan id of the data source row → the title for people to see (the name of the data source, see [com.wangzan101.ultronpro.core.miniapp.Feeds.planTitle]);
 * The planned goal is for unattended Run, with fixed ending and small application id. If there is no such plan, the list will not be read. If it cannot be read, it will not be in the list and the goal will still be displayed.
 */
private fun feedPlanTitles(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    val feedPlans = plans.filter { it.miniappId != null && it.miniappFeed != null }
    if (feedPlans.isEmpty()) return emptyMap()
    val store = runCatching { com.wangzan101.ultronpro.miniapp.MiniApps.get(context).store }.getOrNull() ?: return emptyMap()
    val manifests = feedPlans.mapNotNull { it.miniappId }.distinct().associateWith { id -> runCatching { store.manifest(id) }.getOrNull() }
    return feedPlans.mapNotNull { plan ->
        com.wangzan101.ultronpro.core.miniapp.Feeds.planTitle(plan, manifests[plan.miniappId])?.let { plan.id to it }
    }.toMap()
}

/**
 * When did you run, you wrote in humans: "08:00 every day, "08:00 every Monday, Wednesday, "30 minutes, "09:00 December 15th?
 * The time zone and the mobile phone are not written at the same time; the one-time date and time is not written "next time".
 */
internal fun planRepeatText(plan: TriggerDefinition, use24Hour: Boolean): String {
    val zone = plan.calendarZone.takeIf { plan.calendarTime != null && it != ZoneId.systemDefault().id }?.let { " ($it)" }.orEmpty()
    return when {
        plan.calendarTime != null -> {
            val days = if (plan.calendarDays.isEmpty()) tr(R.string.plans_every_day) else plan.calendarDays.joinToString(tr(R.string.list_sep)) {
                if (it in 1..7) java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()) else "?"
            }
            "$days ${plan.calendarClocks().joinToString(tr(R.string.list_sep))}$zone"
        }
        plan.intervalMs != null -> trPlural(R.plurals.plans_every_minutes, (plan.intervalMs!! / 60_000).toInt())
        // The moment when the actual running is: the words are pushed back by "only running" and now the point is written
        else -> tr(R.string.plans_once_at, formatPlanTime(upcoming(plan, System.currentTimeMillis(), 1).firstOrNull() ?: plan.nextAtMs, use24Hour))
    }
}

/** Last result: time, result; displayed together when the value was recorded in that check (there is no value for the check that failed and the result is unknown, and earlier recharges will not be used). */
private fun lastResult(plan: TriggerDefinition, w: TriggerWindow, use24Hour: Boolean): String {
    val value = plan.lastValue?.takeIf { w.state in setOf(TriggerWindowState.Skipped, TriggerWindowState.ActionDispatched, TriggerWindowState.Delivered) }
    return if (value != null) tr(R.string.plans_last_value, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w), value)
    else tr(R.string.plans_last, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w))
}

private fun windowLabel(w: TriggerWindow): String = when (w.state) {
    TriggerWindowState.Delivered -> tr(R.string.plans_delivered)
    TriggerWindowState.Skipped -> when (w.reason) {
        CONDITION_NOT_MET -> tr(R.string.plans_not_met)
        CONDITION_COOLDOWN -> tr(R.string.plans_cooldown)
        CONDITION_PLAN_EDITED -> tr(R.string.trace_cancelled)
        CONDITION_PLAN_DISABLED -> tr(R.string.trace_cancelled)
        else -> tr(R.string.plans_unchanged)
    }
    TriggerWindowState.Failed -> failedReason(w)?.let { tr(R.string.plans_failed_reason, it) } ?: tr(R.string.step_failed)
    TriggerWindowState.Unknown -> tr(R.string.plans_result_pending)
    TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched -> tr(R.string.plans_running_now)
}

/** The reason for the failure was recorded in that case (design § 17: the plan page shows the reason for the failure), and the line was pressed; the null was not recorded, only blank or not failed, and the usual words were "not successful". */
internal fun failedReason(w: TriggerWindow): String? =
    w.reason?.takeIf { w.state == TriggerWindowState.Failed }?.trim()?.replace(Regex("\\s*\\n\\s*"), " ")?.ifBlank { null }

/**
 * The plan is enabled to reach points and reread when entering an executable window.
 * Only delivery, skip, and failure will not change (same as `TriggerStore.mark`).
 * "Results to be confirmed" are two types: mission service is suspended after the result is saved, the outcome is changed to service or failure within seconds, and it is read in the main;
 * The kind of pre-dispatch process that restarts and sends the wrong note never goes away. It can't be distinguished from the first time you see it on the page, but you can read it again, at most, when it's fixed.
 */
internal class PlanRunsInFlight(private val pendingMaxMs: Long = PENDING_POLL_MAX_MS) {
    private val pendingSince = mutableMapOf<String, Long>()

    fun check(snapshot: TriggerSnapshot, nowMs: Long): Boolean {
        val latest = snapshot.windows.groupBy { it.triggerId }.mapNotNull { (planId, ws) -> latestPlanWindow(ws, planId) }
        val pending = latest.filter { it.state == TriggerWindowState.Unknown }.map { it.key }.toSet()
        pendingSince.keys.retainAll(pending)
        return latest.any { w ->
            when (w.state) {
                in SETTLED -> false
                TriggerWindowState.Unknown -> nowMs - pendingSince.getOrPut(w.key) { nowMs } < pendingMaxMs
                else -> true
            }
        } || snapshot.triggers.any { it.enabled && it.nextAtMs <= nowMs && it.executionAtOrAfter(nowMs) <= nowMs }
    }
}

private val SETTLED = setOf(TriggerWindowState.Delivered, TriggerWindowState.Skipped, TriggerWindowState.Failed)

/** The result is to be confirmed, and it's not going to take much longer to read it: the outcome (which may be asking another model) is not going to take long. */
private const val PENDING_POLL_MAX_MS = 3 * 60_000L

/** Intervals for scheduled rereads at runtime. */
private const val PLAN_POLL_MS = 2_000L
