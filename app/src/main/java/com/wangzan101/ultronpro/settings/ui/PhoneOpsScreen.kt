package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.cap.phone.setup.PhoneSetupCopy
import com.wangzan101.ultronpro.ui.components.UltronProSwitch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.wangzan101.ultronpro.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import com.wangzan101.ultronpro.ui.components.StateCard
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.ultronpro.core.device.shell.HelperRestart
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.Problem
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.components.ValueTone
import com.wangzan101.ultronpro.ui.components.focusHighlightTarget
import com.wangzan101.ultronpro.ui.components.FoldRow
import com.wangzan101.ultronpro.ui.components.LocalFocusTarget
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.memory.ui.Link
import com.wangzan101.ultronpro.core.cap.phone.OperatingPace

/**
 * Settings › Mobile Operation: One page is finished, no more secondary pages; Normally, you don't need to look at it, but it doesn't stay permanently. From top to bottom:
 * - Status card: accessibility, built-in assistant, and system version combined to explain which path is connected to the ready scripture; If there's a problem, write where it's broken, and use the same repair button as the homepage settings.
 * - Connection method: Write which cable to use per line, click to open and open several routes — wireless debugging (write pairing status, click to repair), start from computer (click to display commands),
 *   Shizuku (clicked authorization or watched tutorials), root (only appeared when the phone had root). If you don't connect, or search for wireless debugging / Shizuku when you enter, it expands by default.
 *   Shizuku is not selectable: Once installed and authorized, priority is given to use; if unused, it is returned for wireless debugging. Disconnect and do wireless debugging in the system, but I won't include it here.
 * - When working: app access, folder access, operation rhythm; Next is the pocket mode (always on, no switch).
 *   Payment is always asked first, with no more 'autonomous mode.'
 * - When the screen is off and locked: see ScreenOffSetup.kt.
 * - One card at the bottom of the page: automatically skips splash screen ads (effective when you open the app yourself), compatibility self-check.
 * Keep the online settings (enable accessibility for me, not limited by power-saving restrictions, automatically resume after restart, automatically enable wireless debugging) to stay on without switching;
 * Once the phone's data permissions are connected, they are automatically filled in without taking up a single line.
 */
@Composable
fun PhoneOpsScreen(
    status: SystemStatus,
    androidRelease: String,
    onProblem: (Problem) -> Unit,
    onBack: () -> Unit,
    onRefreshShizuku: () -> Unit = {},
    /** Wireless debugging line: Click to repair. */
    onRepair: () -> Unit = {},
    rootPresent: Boolean = false,
    /** Expand "Start with Computer" and display commands and copy. */
    usbCommand: String = "",
    onCopyUsbCommand: () -> Unit = {},
    onGrantShizuku: () -> Unit = {},
    onOpenShizukuGuide: () -> Unit = {},
    onOpenRoot: () -> Unit = {},
    /** "Automatically skip splash screen ads": When you open the app yourself, ULTRON-PRO will smoothly skip it for you; Not displayed when empty. */
    splashSkip: Boolean = true,
    onSplashSkip: ((Boolean) -> Unit)? = null,
    /** Selected folder, hide entry when passing null. */
    folders: List<String>? = null,
    onOpenFolders: () -> Unit = {},
    /** Bottom of the page 'Compatibility Self-Check': If your phone doesn't work well, run it here. */
    onOpenSelfCheck: () -> Unit = {},
    /** "App Access" line: several apps disabled (0 not written); Not displayed when empty. */
    blockedApps: Int? = null,
    onOpenAppAccess: () -> Unit = {},
    /** "Autonomous Mode" in "When Doing Things" (enabled by default): when enabled, you pay, make calls, uninstall and clear without first asking; Not displayed when empty. It also appears on Android 12 and below (channels and scheduled tasks still work). */
    autonomous: Boolean? = null,
    onAutonomous: (Boolean) -> Unit = {},
    /** Operation rhythm in "When Doing Things": on the right, write the global mode, click to open the operation rhythm page; Not displayed when empty. */
    operatingPace: OperatingPace? = null,
    onOpenPace: () -> Unit = {},
    /** When the phone has distance and light sensors, under 'When working,' you can say pocket mode (always on). */
    pocketAvailable: Boolean = false,
    /** One set of "Screen Off and Lock Screen" (auto unlock, battery, precise alarm), listed under connection methods; Android 12 and below also show alerts, so notifications still ring on time. */
    screenOff: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onRefreshShizuku() }
    val check = Prerequisites.check(status, hasMainModel = true)
    PageScaffold(stringResource(R.string.settings_phone_ops), onBack, scrollState = scrollState) {
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        PhoneOpsStatusCard(status, check.problems, onProblem)
        // Phones below Android 12 cannot perform operations (status card already specified), connection methods, app access, and splash screen ads are not listed
        if (modern) {
            Spacer(Modifier.height(12.dp))
            ConnectionRows(status, rootPresent, usbCommand, onCopyUsbCommand, onRepair, onGrantShizuku, onOpenShizukuGuide, onOpenRoot)
        }
        WorkRows(
            blockedApps.takeIf { modern }, onOpenAppAccess, folders, onOpenFolders,
            autonomous, onAutonomous,
            operatingPace.takeIf { modern }, onOpenPace, modern && pocketAvailable,
        )
        screenOff?.invoke()
        // Several items that are rarely changed are combined into one card, without creating a separate group title
        val splash = if (modern) onSplashSkip else null
        if (splash != null || modern) GroupCard(Modifier.padding(top = 12.dp)) {
            var first = true
            fun takeFirst(): Boolean = first.also { first = false }
            splash?.let { change ->
                val label = stringResource(R.string.settings_splash_skip)
                ListRow(
                    UltronProIcons.TouchControl, label, stringResource(R.string.settings_splash_skip_sub), first = takeFirst(),
                    onClick = { change(!splashSkip) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SPLASH_SKIP),
                ) {
                    UltronProSwitch(splashSkip, change, Modifier.semantics { contentDescription = label })
                }
            }
            if (modern) {
                ListRow(
                    UltronProIcons.ListChecks, stringResource(R.string.selfcheck_title), first = takeFirst(),
                    onClick = onOpenSelfCheck, modifier = Modifier.testTag("phone-self-check"),
                ) { RowChevron() }
            }
        }
    }
}

/** "When doing things" group: app access, folder access (which apps and folders the ULTRON-PRO can access), autonomous mode, operation rhythm, and the following section covers pocket mode. */
@Composable
private fun WorkRows(
    blockedApps: Int?, onOpenAppAccess: () -> Unit,
    folders: List<String>?, onOpenFolders: () -> Unit,
    autonomous: Boolean?, onAutonomous: (Boolean) -> Unit,
    operatingPace: OperatingPace?, onOpenPace: () -> Unit,
    pocketAvailable: Boolean,
) {
    if (blockedApps == null && folders == null && autonomous == null && operatingPace == null) return
    GroupLabel(stringResource(R.string.phone_ops_group_work))
    GroupCard(note = if (pocketAvailable) stringResource(R.string.pocket_mode_summary) else null) {
        var first = true
        fun takeFirst(): Boolean = first.also { first = false }
        blockedApps?.let { n ->
            ListRow(UltronProIcons.Apps, stringResource(R.string.appaccess_title), first = takeFirst(), onClick = onOpenAppAccess, modifier = Modifier.testTag("phone-app-access")) {
                if (n > 0) RowValue(stringResource(R.string.appaccess_blocked_count, n))
                RowChevron()
            }
        }
        folders?.size?.let { count ->
            ListRow(
                UltronProIcons.Folder, stringResource(R.string.device_dirs_entry), first = takeFirst(),
                onClick = onOpenFolders, modifier = Modifier.testTag("phone-folders"),
            ) {
                RowValue(if (count == 0) stringResource(R.string.settings_not_set) else pluralStringResource(R.plurals.device_dirs_count, count, count))
                RowChevron()
            }
        }
        autonomous?.let { on ->
            val label = stringResource(R.string.dev_autonomy)
            ListRow(
                UltronProIcons.Route, label, stringResource(R.string.dev_autonomy_sub), first = takeFirst(),
                onClick = { onAutonomous(!on) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.AUTONOMOUS),
            ) {
                UltronProSwitch(on, onAutonomous, Modifier.testTag("work-autonomous").semantics { contentDescription = label })
            }
        }
        operatingPace?.let { pace ->
            ListRow(
                UltronProIcons.Clock, stringResource(R.string.settings_pace), first = takeFirst(),
                onClick = onOpenPace,
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.OPERATING_PACE).testTag("work-pace"),
            ) {
                RowValue(paceName(pace))
                RowChevron()
            }
        }
    }
}

/**
 * Connection method: One line indicates which path connects the phone at this moment, then tap to open several paths to launch the built-in assistant, and on the right side, write the status of each on the phone.
 * When not connected, or when searching for wireless debugging via the search/repair button, or when Shizuku enters, it expands by default. root only appears when the phone has root.
 */
@Composable
private fun ConnectionRows(
    status: SystemStatus,
    rootPresent: Boolean,
    usbCommand: String,
    onCopyUsbCommand: () -> Unit,
    onRepair: () -> Unit,
    onGrantShizuku: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onOpenRoot: () -> Unit,
) {
    var usbOpen by rememberSaveable { mutableStateOf(false) }
    val focusId = LocalFocusTarget.current?.current?.id
    var open by rememberSaveable {
        mutableStateOf(status.builtinShell != BuiltinShellStatus.Running || focusId == SettingsFocusKey.WIRELESS || focusId == SettingsFocusKey.SHIZUKU)
    }
    val helper = status.builtinShell
    val paired = status.wirelessPaired ?: (helper != BuiltinShellStatus.NotPaired)
    val shizuku = status.shizuku
    val installed = shizuku.installed || shizuku.running
    GroupCard {
        FoldRow(
            title = stringResource(R.string.phone_connection),
            expanded = open,
            onToggle = { open = !open },
            icon = UltronProIcons.Globe,
            trailingText = if (helper == BuiltinShellStatus.Running) helperChannel(status) else null,
            first = true,
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("phone-connection"),
        ) {
        // Clicking means rematching: pairing status and rematching are the same thing, not separated by two lines
        ListRow(
            UltronProIcons.Globe, stringResource(R.string.phone_transport_wireless), onClick = onRepair,
            modifier = Modifier.testTag("phone-wireless").focusHighlightTarget(SettingsFocusKey.WIRELESS),
        ) {
            RowValue(
                when {
                    helper == BuiltinShellStatus.WirelessDebuggingOff -> stringResource(R.string.phone_wireless_off)
                    paired -> stringResource(R.string.phone_wireless_paired)
                    else -> stringResource(R.string.phone_wireless_not_paired)
                },
                // When the assistant is connected via another route (USB, Shizuku, root), wireless debugging without pairing is not a problem
                if (paired || helper == BuiltinShellStatus.Running) ValueTone.Plain else ValueTone.Bad,
            )
            RowChevron()
        }
        ListRow(
            UltronProIcons.Desktop, stringResource(R.string.phone_start_usb),
            onClick = { usbOpen = !usbOpen }, modifier = Modifier.testTag("helper-start-usb"),
        ) { RowChevron() }
        if (usbOpen) {
            Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                UsbStartCard(status.helperRestart, usbCommand, onCopyUsbCommand)
            }
        }
        // Shizuku was running but not ready (probably without authorization), which is why the problem was calculated
        val bad = !shizuku.ready && shizuku.running
        ListRow(
            UltronProIcons.Shield, stringResource(R.string.phone_shizuku_group),
            tone = if (shizuku.ready) TileTone.Ok else if (bad) TileTone.Bad else TileTone.Neutral,
            // If you want to authorize, then grant it; if installed, open it; if not, watch the tutorial
            onClick = if (installed) onGrantShizuku else onOpenShizukuGuide,
            modifier = Modifier.testTag("phone-shizuku-status").focusHighlightTarget(SettingsFocusKey.SHIZUKU),
        ) {
            RowValue(
                stringResource(
                    when {
                        !installed -> R.string.phone_shizuku_not_installed
                        !shizuku.running -> R.string.phone_shizuku_not_running
                        !shizuku.permissionGranted -> R.string.phone_shizuku_perm_needed
                        else -> R.string.phone_shizuku_ready
                    }
                ),
                when {
                    shizuku.ready -> ValueTone.Ok
                    bad -> ValueTone.Bad
                    else -> ValueTone.Plain
                },
            )
            RowChevron()
        }
        // root only appears when the phone has root
        if (rootPresent) ListRow(
            UltronProIcons.Key, PhoneSetupCopy.ROOT_GROUP,
            onClick = onOpenRoot, modifier = Modifier.testTag("helper-start-root"),
        ) {
            RowValue(PhoneSetupCopy.ROOT_AVAILABLE)
            RowChevron()
        }
        }
    }
}

/**
 * Status card at the top of the phone operation page: first mention issues blocking phone operation (system too old, built-in assistant, accessibility), then just reminders (switching apps might steal focus);
 * None of them just say "can operate this phone" and which road to take. The description and repair buttons are the same as those at the top of the settings homepage ([StatusCopy.banner]).
 */
@Composable
private fun PhoneOpsStatusCard(status: SystemStatus, problems: List<Problem>, onProblem: (Problem) -> Unit) {
    val problem = problems.firstOrNull { it is Problem.SystemTooOld || it is Problem.PhoneHelper || it is Problem.Accessibility }
        ?: problems.firstOrNull { it == Problem.FocusMayLeak }
    if (problem == null) {
        val via = if (status.builtinShell == BuiltinShellStatus.Running) helperChannel(status) else null
        StateCard(
            UltronProIcons.Check, stringResource(R.string.phone_ops_ready),
            via?.let { stringResource(R.string.phone_helper_via, it) }, TileTone.Ok, Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
        )
        return
    }
    val copy = StatusCopy.banner(problem)
    val calm = problem == Problem.FocusMayLeak ||
        (problem as? Problem.PhoneHelper)?.status == BuiltinShellStatus.Connecting
    StateCard(
        UltronProIcons.Exclaim, copy.title, copy.detail, if (calm) TileTone.Neutral else TileTone.Bad,
        Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
    ) {
        UltronProButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    }
}

/** The built-in assistant is currently connected via which path (used for status cards on the phone's control page): Shizuku is ready and goes; otherwise, watch how it is built; You might not write at all. */
@Composable
internal fun helperChannel(status: SystemStatus): String? = when {
    status.shizuku.ready -> stringResource(R.string.phone_transport_shizuku)
    status.helperRestart == HelperRestart.Wireless -> stringResource(R.string.phone_transport_wireless)
    status.helperRestart == HelperRestart.UsbCommand || status.helperRestart == HelperRestart.LocalPort -> stringResource(R.string.phone_via_usb)
    else -> null
}
