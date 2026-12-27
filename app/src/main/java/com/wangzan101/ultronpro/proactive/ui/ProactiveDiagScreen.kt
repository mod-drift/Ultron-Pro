package com.wangzan101.ultronpro.proactive.ui

import com.wangzan101.ultronpro.proactive.LearnFeed
import com.wangzan101.ultronpro.proactive.LearnState
import com.wangzan101.ultronpro.proactive.LearnStatus
import com.wangzan101.ultronpro.proactive.ProactiveRuntime
import com.wangzan101.ultronpro.proactive.TriageState
import com.wangzan101.ultronpro.proactive.TriageStatus

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.cap.phone.a11y.launchableApps
import com.wangzan101.ultronpro.core.proactive.NoticeFilter
import com.wangzan101.ultronpro.core.proactive.NoticeRecord
import com.wangzan101.ultronpro.core.proactive.TriageDecision
import com.wangzan101.ultronpro.core.proactive.TriageConsent
import com.wangzan101.ultronpro.core.proactive.TriageGate
import com.wangzan101.ultronpro.core.proactive.TriageMark
import com.wangzan101.ultronpro.core.proactive.TriageNote
import com.wangzan101.ultronpro.core.proactive.TriageTarget
import com.wangzan101.ultronpro.core.proactive.TriageVerdict
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import com.wangzan101.ultronpro.ui.components.EmptyNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.core.proactive.ObservedContact
import com.wangzan101.ultronpro.core.proactive.NoticeInbox
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Each notification in the inbox preview can display up to several paragraphs of previous text. */
private const val HISTORY_SHOWN = 5

/**
 * Developer Options › Read Notification Diagnostics: Listen status, today's counts and usage, number of feedback to remind you, status of judgments and inductions, induction counts for each app,
 * Recent notifications and findings received. Used for troubleshooting, not on the read notification page.
 */
@Composable
fun ProactiveDiagScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val runtime = (context.applicationContext as UltronProApp).proactive
    val enabled by runtime.enabled.collectAsState()
    val connected by runtime.isConnected.collectAsState()
    val allowed by runtime.allowed.state.collectAsState()
    val inbox by runtime.inbox.state.collectAsState()
    val triage by runtime.triageState.collectAsState()
    val learnState by runtime.learnState.collectAsState()
    val contactsView by runtime.learnContactsView.collectAsState()
    val limit by runtime.triageLimit.collectAsState()
    val hints by runtime.hints.collectAsState()
    var target by remember { mutableStateOf<TriageTarget?>(null) }
    LaunchedEffect(enabled) { target = if (enabled) runtime.triageTarget() else null }
    var authorized by remember { mutableStateOf(runtime.authorized()) }
    LaunchedEffect(connected) { authorized = runtime.authorized() }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        labels = withContext(Dispatchers.IO) {
            runCatching { launchableApps(context.packageManager, context.packageName) }.getOrDefault(emptyList()).toMap()
        }
    }
    var usageTick by remember { mutableStateOf(0) }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsState()
        LaunchedEffect(version) { usageTick++ }
    }
    val (tokens, calls) = remember(enabled, usageTick, triage, learnState) { if (enabled) runtime.triageUsage() else 0L to 0L }
    val budgetOut = enabled && ProactiveBudget.exhausted(tokens, calls, limit) != null
    val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
    val dateFormat = remember { android.text.format.DateFormat.getMediumDateFormat(context) }
    PageScaffold(stringResource(R.string.proactive_diag_title), onBack) {
        Diagnostics(
            runtime, enabled, connected, authorized, TriageGate.of(true, target?.let(TriageConsent::of), target), inbox, triage, learnState, budgetOut, allowed,
            contactsView.contacts,
            stringResource(R.string.proactive_triage_budget, tokenBudgetNumber(tokens), tokenBudgetNumber(limit), calls.toInt(), ProactiveBudget.callLimit(limit).toInt()),
            stringResource(R.string.notice_hint_feedback, hints.seenTotal, hints.dismissedUnseenTotal),
            { labels[it] ?: it }, timeFormat, dateFormat,
        )
    }
}

/**
 * Diagnostics: listen status, today's count, status of judgments and inductions, failed retrys, induction counts for each app, recent notifications, and judgment results.
 * Use it for troubleshooting, not for everyday use. No notification text will be displayed in the count; "Recent notifications" show those still in memory.
 */
@Composable
private fun Diagnostics(
    runtime: ProactiveRuntime,
    enabled: Boolean,
    connected: Boolean,
    authorized: Boolean,
    gate: TriageGate,
    inbox: NoticeInbox.Snapshot,
    triage: TriageState,
    learn: LearnState,
    budgetOut: Boolean,
    allowed: Set<String>,
    contacts: List<ObservedContact>,
    /** How many tokens were used today, how many requests (and limits) were used? */
    usage: String,
    /** Reminder: the number of messages you have seen and those you handled without looking. */
    hintFeedback: String,
    label: (String) -> String,
    timeFormat: java.text.DateFormat,
    dateFormat: java.text.DateFormat,
) {
    GroupCard {
        val state = when {
            connected -> R.string.proactive_state_connected
            !authorized -> R.string.proactive_state_unauthorized
            else -> R.string.proactive_state_unbound
        }
        ListRow(null, stringResource(R.string.proactive_listener, stringResource(state)), first = true)
        ListRow(null, stringResource(R.string.proactive_counts, inbox.received, inbox.kept))
        ListRow(null, usage)
        ListRow(null, hintFeedback)
        if (enabled && gate == TriageGate.Ready) {
            val c = triage.counts
            val counts = stringResource(R.string.proactive_triage_counts, c.pending + c.sending, c.judged, c.failed, c.cooling)
            val line = when {
                triage.status == TriageStatus.TokensUsedUp -> stringResource(R.string.proactive_triage_state_tokens)
                triage.status == TriageStatus.CallsUsedUp -> stringResource(R.string.proactive_triage_state_calls)
                triage.status == TriageStatus.Busy -> stringResource(R.string.proactive_triage_state_busy)
                triage.status == TriageStatus.Unreachable -> stringResource(R.string.proactive_triage_state_unreachable)
                triage.status == TriageStatus.Sending -> counts + " · " + stringResource(R.string.proactive_triage_sending)
                else -> counts
            }
            ListRow(null, line, counts.takeIf { it != line && triage.status != TriageStatus.Sending })
            // If you can't connect and the system is stopped, also provide this entry: the batch is not recorded as failed (failure count is 0). If not given, users can only wait
            if (c.failed > 0 || triage.status == TriageStatus.Unreachable) {
                ListRow(null, stringResource(R.string.proactive_triage_retry), onClick = { runtime.retryTriage() })
            }
            val learnCounts = stringResource(R.string.proactive_learn_state, learn.pending, learn.buffered)
            val learnLine = when {
                budgetOut || learn.status == LearnStatus.BudgetUsedUp -> stringResource(R.string.proactive_learn_state_budget)
                learn.status == LearnStatus.Busy -> stringResource(R.string.proactive_triage_state_busy)
                learn.status == LearnStatus.StoreUnavailable -> stringResource(R.string.proactive_learn_state_store)
                learn.status == LearnStatus.Sending -> learnCounts + " · " + stringResource(R.string.proactive_learn_state_sending)
                else -> learnCounts
            }
            val last = learn.lastDistilledAtMs?.let {
                stringResource(R.string.proactive_learn_last, dateFormat.format(java.util.Date(it)) + " " + timeFormat.format(java.util.Date(it)))
            } ?: stringResource(R.string.proactive_learn_never)
            ListRow(null, learnLine, if (learnLine == learnCounts) last else "$learnCounts · $last")
        }
    }

    // How many does each app summarize (without showing names): Contacts far exceed names, indicating the notification key is not one for one session
    val counted = allowed.filterNot(NoticeFilter::isSelf).sortedBy { label(it).lowercase() }
    if (counted.isNotEmpty()) {
        GroupLabel(stringResource(R.string.proactive_learn_apps))
        GroupCard {
            counted.forEachIndexed { i, pkg ->
                val f = learn.feed[pkg] ?: LearnFeed()
                val mine = contacts.filter { it.packageName == pkg }
                val reasons = f.contactDropped.entries.sortedBy { it.key.ordinal }.joinToString(", ") { "${it.key.name} ${it.value}" }
                ListRow(
                    null, label(pkg),
                    stringResource(R.string.proactive_learn_feed, f.captured, f.distilled, f.batches, f.failed, f.accepted, f.droppedTotal),
                    first = i == 0,
                    detail = stringResource(
                        R.string.proactive_learn_contacts_feed, mine.size, mine.map { it.name }.distinct().size, f.contactsAccepted, f.contactDroppedTotal,
                    ) + if (reasons.isEmpty()) "" else " ($reasons)",
                )
            }
        }
    }

    GroupLabel(stringResource(R.string.proactive_inbox))
    GroupCard {
        val latest = inbox.records.asReversed().take(20)
        if (latest.isEmpty()) EmptyNote(stringResource(R.string.proactive_inbox_empty))
        latest.forEach { r ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(
                    "${label(r.packageName)} · ${timeFormat.format(java.util.Date(r.postedAtMs))}",
                    style = UltronProType.Hint, color = UltronProTheme.colors.ink3,
                )
                if (r.title.isNotBlank()) Text(r.title, style = UltronProType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // If the same notification was displayed before resending (the last paragraph is the body below, no duplicates); Only show the most recent HISTORY_SHOWN segments, and give the count for earlier ones
                val earlier = inbox.history[r.key].orEmpty().dropLast(1)
                if (earlier.size > HISTORY_SHOWN) {
                    Text(stringResource(R.string.proactive_history_more, earlier.size - HISTORY_SHOWN), style = UltronProType.Hint, color = UltronProTheme.colors.ink3)
                }
                earlier.takeLast(HISTORY_SHOWN).forEach { line ->
                    Text(line.text, style = UltronProType.Hint, color = UltronProTheme.colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (r.said.isNotBlank()) Text(r.said, style = UltronProType.Body, color = UltronProTheme.colors.ink2, maxLines = 6, overflow = TextOverflow.Ellipsis)
                if (enabled) triageLabel(triage.marks, r)?.let { tag ->
                    Text(tag, style = UltronProType.Hint, color = UltronProTheme.colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("proactive-triage-label"))
                }
            }
        }
    }
}

/**
 * Notification Determination Tag: Judgment · Reason (or built-in explanation); Failure is called failure; Those who haven't been judged yet have no labels. Reasons are displayed in plain text.
 * If a new content is added after a judgment (or failed), the previous result is displayed as usual, followed by a sentence like "New content will be judged later."
 * (Put before the reason; if the reason is too long, it won't be the one that gets cut.)
 */
@Composable
private fun triageLabel(marks: Map<String, TriageMark>, r: NoticeRecord): String? {
    val any = marks[r.key] ?: return null
    if (any.postedAtMs != r.postedAtMs) {
        val newer = stringResource(R.string.proactive_triage_newer)
        return when (any) {
            is TriageMark.Done -> verdictLabel(any.verdict, newer)
            is TriageMark.Failed -> stringResource(R.string.proactive_triage_failed) + " · " + newer
        }
    }
    if (any is TriageMark.Failed) return stringResource(R.string.proactive_triage_failed)
    return verdictLabel((any as TriageMark.Done).verdict, null)
}

/** Judgment · [hint] (If any) Reason (or built-in explanation). */
@Composable
private fun verdictLabel(v: TriageVerdict, hint: String?): String {
    val decision = stringResource(when (v.decision) {
        TriageDecision.Ignore -> R.string.proactive_triage_ignore
        TriageDecision.Remember -> R.string.proactive_triage_remember
        TriageDecision.Surface -> R.string.proactive_triage_surface
    })
    val why = when (v.note) {
        TriageNote.NoVerdict -> stringResource(R.string.proactive_triage_no_verdict)
        TriageNote.SurfaceCapped -> stringResource(R.string.proactive_triage_capped)
        null -> v.reason
    }
    return listOfNotNull(decision, hint, why.takeIf { it.isNotBlank() }).joinToString(" · ")
}

/** Display full numbers to avoid a compact format that rounds the budget to another value. */
private fun tokenBudgetNumber(value: Long): String = java.text.NumberFormat.getIntegerInstance().format(value)
