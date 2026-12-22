package com.wangzan101.ultronpro.proactive

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.proactive.ui.ProactiveAppsScreen
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.phone.a11y.launchableApps
import com.wangzan101.ultronpro.core.proactive.GrantResult
import com.wangzan101.ultronpro.core.proactive.NoticeFilter
import com.wangzan101.ultronpro.core.proactive.TriageConsent
import com.wangzan101.ultronpro.core.proactive.TriageGate
import com.wangzan101.ultronpro.core.proactive.TriageTarget
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.RowChevron
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Read notifications. Only put things that require users to make up their minds:
 * Status card (general switch, a current state; an "authorized" button when not authorized) → Remarkable (unseeable only) → Read which App (a few in a row; click in)
 * Select in [ProactiveAppsScreen]) → one sentence at the end of the page (who to send it to, how long to keep it for). When you open it, the model selected in the model page will be used without additional confirmation.
 * The summarized topics, contacts and various levels of summary are not on the interface and are used by ULTRON-PRO itself (judgment, task search notification); they are deleted when the switch is turned off.
 * You can always ask for notifications in tasks; sensitive class inference is not performed; the daily upper limit is set by ULTRON-PRO; diagnosis is in the developer options ([ProactiveDiagScreen]).
 */
@Composable
fun ProactiveScreen(
    onBack: () -> Unit,
    /** If there is no notification of usage rights, jump to the Settings › Permissions line; if it is empty, authorize locally (built-in assistant or system page). */
    onOpenPermission: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as UltronProApp
    val runtime = app.proactive
    val enabled by runtime.enabled.collectAsState()
    val connected by runtime.isConnected.collectAsState()
    val allowed by runtime.allowed.state.collectAsState()
    val appsAuto by runtime.appsAuto.collectAsState()
    val inbox by runtime.inbox.state.collectAsState()
    val triage by runtime.triageState.collectAsState()
    val learnState by runtime.learnState.collectAsState()
    val limit by runtime.triageLimit.collectAsState()
    // Identify and summarize the actual service providers and models that will be used: take them when the function is on (offset the model configuration; open the switch and take them separately); read them again when you return to this page
    var target by remember { mutableStateOf<TriageTarget?>(null) }
    var targetRead by remember { mutableStateOf(0) }
    LaunchedEffect(enabled, targetRead) { target = if (enabled) runtime.triageTarget() else null }
    // Open the selected model (without a model to collect first, not send anything); turn off the directs, read it together and delete it
    val toggle: (Boolean) -> Unit = { on -> runtime.setEnabled(on) }
    var authorized by remember { mutableStateOf(runtime.authorized()) }
    // Optional App; read before null
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    // Change "Read or Not" is not on the list (stolen and otherwise): Cue to select again. As long as the list is unwritten, do not read
    // The last time I ran, I saw more than the last time -- the other time, the App, it was done, and the hints were not taken away
    var unsaved by remember { mutableStateOf(runtime.allowed.dirty) }
    val setReading: (String, Boolean) -> Unit = { pkg, read ->
        unsaved = !runtime.setAppReading(pkg, read) || runtime.allowed.dirty
    }
    // "Authorization": an in-house assistant opens the notice access for you if it can; it does not work or does not work; it opens the system ' s notice access page. Run in circles, no more
    val phone = remember { PhoneServices.of(context) }
    val shellStatus by phone.shellControl.status.collectAsState()
    val helperShell by phone.hub.shell.collectAsState()
    val helperUsable = helperShell != null || shellStatus != BuiltinShellStatus.NotPaired
    var granting by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    val openSystemAccess = {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Unit
    }
    val grant: () -> Unit = {
        if (onOpenPermission != null) onOpenPermission(com.wangzan101.ultronpro.settings.ui.SettingsFocusKey.PERM_NOTIFICATION_ACCESS)
        else if (!helperUsable) openSystemAccess()
        else {
            granting = true
            uiScope.launch {
                val r = runtime.grantViaHelper()
                authorized = runtime.authorized()
                granting = false
                if (r != GrantResult.Granted && !authorized) openSystemAccess()
            }
        }
    }
    // The time-out order may still be in effect: the listening authorization is read again when it is on the line
    LaunchedEffect(connected) { authorized = runtime.authorized() }
    //Reread authorization and model when coming back from system settings and model page
    LifecycleResumeEffect(Unit) {
        authorized = runtime.authorized()
        targetRead++
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        // ULTRON-PRO's own installation packages (official, .dev, etc.) are not selected
        apps = withContext(Dispatchers.IO) {
            runCatching { launchableApps(app.packageManager, app.packageName) }.getOrDefault(emptyList())
                .filterNot { NoticeFilter.isSelf(it.first) }
        }
    }
    // Model configuration and volume books only work when the active capacity is on
    var usageTick by remember { mutableStateOf(0) }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsState()
        LaunchedEffect(version) { usageTick++ }
    }
    val (tokens, calls) = remember(enabled, usageTick, triage, learnState) { if (enabled) runtime.triageUsage() else 0L to 0L }
    val budgetOut = enabled && ProactiveBudget.exhausted(tokens, calls, limit) != null
    // "What App read" is the next page; after all remember, the page is still in its state when it returns
    var appsOpen by rememberSaveable { mutableStateOf(false) }
    if (appsOpen) return ProactiveAppsScreen(
        apps, allowed, auto = appsAuto, unreadable = !runtime.allowed.readable, unsaved = unsaved,
        onReading = setReading, onBack = { appsOpen = false },
    )
    val gate = TriageGate.of(true, target?.let(TriageConsent::of), target)

    PageScaffold(stringResource(R.string.proactive_title), onBack) {
        // ---- Status card: switch, and a sentence about the current status; a button when there is no authorization ----
        GroupCard {
            ListRow(null, stringResource(R.string.proactive_switch), first = true, onClick = { toggle(!enabled) }) {
                UltronProSwitch(enabled, toggle, Modifier.testTag("proactive-switch"))
            }
            if (enabled) when {
                !authorized -> ListRow(null, stringResource(R.string.proactive_unauthorized), onClick = if (granting) null else grant) {
                    if (granting) CircularProgressIndicator(Modifier.size(20.dp).testTag("proactive-helper-grant-busy"), strokeWidth = 2.dp)
                    else UltronProButton(
                        stringResource(if (onOpenPermission != null) R.string.perm_go else R.string.proactive_grant), onClick = grant,
                        kind = ButtonKind.Tonal, size = ButtonSize.Small, modifier = Modifier.testTag("proactive-grant"),
                    )
                }
                gate == TriageGate.NoModel -> ListRow(null, stringResource(R.string.proactive_triage_no_model))
                budgetOut -> ListRow(null, stringResource(R.string.proactive_learn_state_budget))
                // I can't get a model for the test. I'm not writing "working."
                triage.status == TriageStatus.Unreachable -> ListRow(null, stringResource(R.string.proactive_triage_state_unreachable))
                !connected -> ListRow(null, stringResource(R.string.proactive_listener, stringResource(R.string.proactive_state_unbound)))
                else -> ListRow(null, stringResource(R.string.proactive_status_working, inbox.received))
            }
        }
        // Entrance worth reminding (enter here when the capsule cannot be displayed): It will only appear if you have not seen it.
        val hints by runtime.hints.collectAsState()
        if (enabled && hints.unseen > 0) NoticeHintEntry(hints)

        // ---- Which apps to read: One line, write and read a few; click to select ----
        val reading = allowed.filterNot(NoticeFilter::isSelf)
        Spacer(Modifier.height(12.dp))
        GroupCard {
            ListRow(
                null, stringResource(R.string.proactive_apps_title),
                first = true, onClick = { appsOpen = true }, modifier = Modifier.testTag("proactive-apps"),
            ) {
                RowValue(pluralStringResource(R.plurals.proactive_apps_count, reading.size, reading.size))
                RowChevron()
            }
        }
        if (!runtime.allowed.readable || unsaved) FooterNote(stringResource(if (unsaved) R.string.proactive_apps_unsaved else R.string.proactive_apps_unreadable))

        // ---- End of page: Who to send this sentence to and how long to keep it ----
        FooterNote(stringResource(R.string.proactive_footer))
    }
}
