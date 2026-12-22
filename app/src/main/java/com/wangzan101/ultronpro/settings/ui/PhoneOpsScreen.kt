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
 * Settings › Mobile phone operation: Finished on one page, no longer divided into two pages; lines that are not needed to be read under normal circumstances are not retained. From top to bottom:
 * - Status card: Accessibility, built-in assistant, and system version are combined to tell which path is connected when ready to write; if there is a problem, tell where it is broken, and give the same repair button as the setting homepage.
 * - Connection method: Write which one to use in one line, click to open several paths - wireless debugging (write the pairing status, click to re-pair), start with computer (click to display the command),
 * Shizuku (click on authorization or watch the tutorial), root (only appears if the phone is rooted). It is not connected, or it is expanded by default when searching for wireless debugging/Shizuku.
 *   Shizuku is not selected: priority is given to the installation and authorization, and the wireless debugging is not returned. The off-lined system is wireless debugged, Shizuku, and it is not set here.
 * - When doing things: application access, folder access, operation rhythm; the following sentence talks about pocket mode (always on, no switch).
 *   The payment is always made first, and there is no longer an "autonomous model".
 * - When the screen is turned off and locked: see ScreenOffSetup.kt.
 * - A card at the bottom of the page: Automatically skip opening screen ads (effective when you open the app yourself), compatibility self-check.
 * Keep online items (turn on accessibility for me, not subject to power saving restrictions, automatically restore after restart, automatically turn on wireless debugging) are always on without switching them on;
 * Permissions for mobile phone data are automatically completed after connection and do not occupy a single line.
 */
@Composable
fun PhoneOpsScreen(
    status: SystemStatus,
    androidRelease: String,
    onProblem: (Problem) -> Unit,
    onBack: () -> Unit,
    onRefreshShizuku: () -> Unit = {},
    /** Wireless debugging line: Click to re-pair. */
    onRepair: () -> Unit = {},
    rootPresent: Boolean = false,
    /** The commands and copyings that are shown after the "computer starts" is being expanded. */
    usbCommand: String = "",
    onCopyUsbCommand: () -> Unit = {},
    onGrantShizuku: () -> Unit = {},
    onOpenShizukuGuide: () -> Unit = {},
    onOpenRoot: () -> Unit = {},
    /** "Auto-jump-open-screen ad": When you open App, ULTRON-PRO skips through the barrier; it is not shown when you are empty. */
    splashSkip: Boolean = true,
    onSplashSkip: ((Boolean) -> Unit)? = null,
    /** The selected folder, hide the entry when null is passed. */
    folders: List<String>? = null,
    onOpenFolders: () -> Unit = {},
    /** The end of the page, "Compatibility Self-censorship", is here to run when mobile phones are not working well. */
    onOpenSelfCheck: () -> Unit = {},
    /** The application access line: several Apps (0 does not write); is not shown when you are empty. */
    blockedApps: Int? = null,
    onOpenAppAccess: () -> Unit = {},
    /** The "self-contained mode" in "doing business" (defaultly open): pays, calls, unloading and emptying without asking first; it is not shown when it is empty. Andre 12 is also shown below (channels, timed tasks are used). */
    autonomous: Boolean? = null,
    onAutonomous: (Boolean) -> Unit = {},
    /** Operational rhythm in "Doing something": write global slots on the right, click on the operating rhythm page; not shown when you are empty. */
    operatingPace: OperatingPace? = null,
    onOpenPace: () -> Unit = {},
    /** When the cell phone has distance and light sensors, the "doing business" goes on and goes on and on in the pocket mode. */
    pocketAvailable: Boolean = false,
    /** The "Close and Lock " group (automatic unlocking, battery, precise alarm clock) is placed below the connection; the following is also shown below Andrey 12, which is the only means by which the alarm will ring on time. */
    screenOff: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onRefreshShizuku() }
    val check = Prerequisites.check(status, hasMainModel = true)
    PageScaffold(stringResource(R.string.settings_phone_ops), onBack, scrollState = scrollState) {
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        PhoneOpsStatusCard(status, check.problems, onProblem)
        // The following mobile phone operations are not available (state card specified), unlisted connection, application access and screen opening ads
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
        // Combine several items that are rarely changed into one card without creating a new group title.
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

/** The group "Doing Business" is: application access, folder access (which Apps can touch on the phone, which folders), autonomy mode, operational rhythm, and the next sentence, pocket mode. */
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
 * Connection method: Write in one line which road is connected at the moment. Click to open several roads to activate the built-in assistant. Write the status of each on this phone on the right.
 * When not connected, or search for wireless debugging from the search/repair button, Shizuku will be expanded by default when it comes in. Root only appears if the phone is rooted.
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
        // The point is to re-match: pairing is the same thing, not two lines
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
                // When the assistant is connected, it doesn't matter if he's not equipped to debug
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
        // Shizuku is running but not ready (probably not authorized), so there is a problem
        val bad = !shizuku.ready && shizuku.running
        ListRow(
            UltronProIcons.Shield, stringResource(R.string.phone_shizuku_group),
            tone = if (shizuku.ready) TileTone.Ok else if (bad) TileTone.Bad else TileTone.Neutral,
            // You want to authorize, you get it, you open it, you get it, you get it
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
 * The status card on the top of the mobile phone operation page: First, let’s talk about the problems that block the operation of the mobile phone (the system is too old, built-in assistant, accessibility), and secondly, it is just a reminder (cutting apps may steal the focus);
 * The "Cellphone" is not used to "work" or "the way." The statement and fix buttons are the same as the one set on the top of the front page ([StatusCopy.banner]).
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

/** The inner assistant is connected by which road at this point (cell phone operating page status card): Shizuku is ready to go, or it's going to start; it's not going to write. */
@Composable
internal fun helperChannel(status: SystemStatus): String? = when {
    status.shizuku.ready -> stringResource(R.string.phone_transport_shizuku)
    status.helperRestart == HelperRestart.Wireless -> stringResource(R.string.phone_transport_wireless)
    status.helperRestart == HelperRestart.UsbCommand || status.helperRestart == HelperRestart.LocalPort -> stringResource(R.string.phone_via_usb)
    else -> null
}
