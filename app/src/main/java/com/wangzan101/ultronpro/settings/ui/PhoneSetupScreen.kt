package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.cap.phone.setup.PhoneSetupCopy
import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.ui.components.keepsKeyboard
import com.wangzan101.ultronpro.about.Diagnostics
import com.wangzan101.ultronpro.about.DiagnosticsCollector
import com.wangzan101.ultronpro.about.setupInputs
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFailure
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFix
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.HelperRestart
import com.wangzan101.ultronpro.core.device.shell.PairingCode
import com.wangzan101.ultronpro.core.device.shell.PairingNotifyIssue
import com.wangzan101.ultronpro.core.device.shell.PhoneSetupFlow
import com.wangzan101.ultronpro.core.device.shell.SetupPhase
import com.wangzan101.ultronpro.core.device.shell.SetupStep
import com.wangzan101.ultronpro.core.device.shell.SetupView
import com.wangzan101.ultronpro.core.device.shell.StepMark
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.cap.phone.setup.DeveloperOptionsProfile
import com.wangzan101.ultronpro.cap.phone.setup.DeveloperOptionsProfiles
import com.wangzan101.ultronpro.cap.phone.setup.AssistOutcome
import com.wangzan101.ultronpro.cap.phone.setup.runAssistedDeveloperSetup
import com.wangzan101.ultronpro.ui.components.PageBackground
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.TopBar
import com.wangzan101.ultronpro.ui.components.PlainListTheme
import com.wangzan101.ultronpro.ui.components.Hairline
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.BarIconButton
import com.wangzan101.ultronpro.ui.components.ActionSheet
import com.wangzan101.ultronpro.ui.components.SheetAction
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.cardSurface
import com.wangzan101.ultronpro.ui.components.ProgressDots
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.settings.ui.models.refresh
import com.wangzan101.ultronpro.setup.ui.Onboarding
import com.wangzan101.ultronpro.setup.ui.OnboardingStep
import com.wangzan101.ultronpro.ui.DiagnosticsSheet

/** The user confirms the completed steps, which are still there after turning the screen and entering the background. */
private val StepSetSaver = Saver<Set<SetupStep>, String>(
    save = { set -> set.joinToString(",") { it.name } },
    restore = { s -> s.split(',').mapNotNull { n -> SetupStep.entries.firstOrNull { it.name == n } }.toSet() },
)

/**
 * Set Cell Phone Operation guide page: Take a live status. Automatically tick every step, and the user point when it is not readable or not readable: "I have opened it, next step."
 * Click on a previous step in the list to go back and redo it. When you stop at the pairing step, start looking for the pairing window: if barrier-free is turned on, ULTRON-PRO will read the pairing code by itself, otherwise it will send a notification with an input box.
 * For Android 11 or above, when ULTRON-PRO recognizes the settings page of this phone, it will provide an additional layer of automatic assistance: move to the first step without any obstacles. After opening, ULTRON-PRO will click on the developer options for the user.
 * USB debugging and matching windows. Manual buttons are always there; auto-action failed, and return to the original manual step and say one. [repair] is entered from the settings page "Rematching".
 */
@Composable
fun PhoneSetupScreen(status: SystemStatus, repair: Boolean, onFix: (Fix) -> Unit, onboarding: Boolean = false, onClose: () -> Unit) {
    val context = LocalContext.current
    val phone = remember { PhoneServices.of(context) }
    val pairing = phone.pairing
    val discovery by phone.shellControl.pairingDiscovery.collectAsState()
    val scanning by phone.shellManager.scanningPorts.collectAsState()
    val shell = status.builtinShell
    var repairStarted by rememberSaveable { mutableStateOf(false) }
    if (repair && !repairStarted) { repairStarted = true; pairing.startRepair() }
    val repairing by pairing.repairing.collectAsState()
    var confirmed by rememberSaveable(stateSaver = StepSetSaver) { mutableStateOf(emptySet<SetupStep>()) }
    var revisit by rememberSaveable { mutableStateOf<SetupStep?>(null) }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    var accessibilitySkipped by rememberSaveable { mutableStateOf(false) }
    var accessibilityConfirmationPending by rememberSaveable {
        mutableStateOf(status.accessibility != AccessibilityState.On)
    }
    // Accessibility is the first step when automatic assistance is available; no change is made to the list before it is changed
    var accessibilityFirst by rememberSaveable { mutableStateOf(false) }
    // Auto-action failed: this time, the rest of the guide was manually moved
    var assistFailed by rememberSaveable { mutableStateOf(false) }
    // The user chooses the manual settings ( "show" in the user, or "stop" when setting the time)
    var manualChosen by rememberSaveable { mutableStateOf(false) }
    // ULTRON-PRO is clicking for the user in the system settings
    var assisting by remember { mutableStateOf(false) }

    var diagnosticsOpen by rememberSaveable { mutableStateOf(false) }
    var usbAsked by rememberSaveable { mutableStateOf(false) }
    var stalledMs by remember { mutableLongStateOf(0L) }

    val inputs = status.setupInputs(discovery, repairing, accessibilitySkipped, confirmed, revisit, stalledMs, usbAsked)
        .copy(accessibilityFirst = accessibilityFirst, accessibilityConfirmationPending = accessibilityFirst && accessibilityConfirmationPending)
    val confirmationPending = inputs.accessibilityConfirmationPending
    val view = PhoneSetupFlow.view(inputs)
    val navigationScope = rememberCoroutineScope()
    var navigation by remember { mutableStateOf<Job?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activityState by lifecycle.currentStateFlow.collectAsState()
    val profileLookup = remember { CompletableDeferred<DeveloperOptionsProfile?>() }
    var developerProfile by remember { mutableStateOf<DeveloperOptionsProfile?>(null) }
    LaunchedEffect(Unit) {
        developerProfile = DeveloperOptionsProfiles.forDevice()
        profileLookup.complete(developerProfile)
        if (developerProfile != null && status.sdkInt >= Build.VERSION_CODES.R) accessibilityFirst = true
    }
    val assistAvailable = accessibilityFirst && developerProfile != null && !assistFailed && !manualChosen
    val assistDeveloperOptions = assistAvailable && inputs.accessibility && !view.revisiting
    val assistPairing = assistDeveloperOptions &&
        (view.current == SetupStep.PairingCode || (view.current == SetupStep.WirelessDebugging &&
            PhoneSetupFlow.effectiveStatus(shell, repairing) == BuiltinShellStatus.NotPaired))

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { navigation?.cancel() }

    fun openAccessibility() {
        if (!accessibilityFirst) {
            onFix(Fix.OpenAccessibility)
            return
        }
        navigation?.cancel()
        accessibilityConfirmationPending = true
        pairing.end(keepRepairing = true)
        onFix(Fix.OpenAccessibility)
    }

    fun startAssistedSetup(service: ScreenAccessibility) {
        navigation?.cancel()
        navigation = navigationScope.launch {
            val profile = profileLookup.await() ?: return@launch
            if (lifecycle.currentState != Lifecycle.State.RESUMED) return@launch
            assisting = true
            try {
                if (runAssistedDeveloperSetup(phone, context, service, profile) == AssistOutcome.Failed) assistFailed = true
            } finally {
                assisting = false
            }
        }
    }

    fun confirmAccessibility() {
        if (!confirmationPending || lifecycle.currentState != Lifecycle.State.RESUMED) return
        val service = ScreenAccessibility.instance.value ?: return
        accessibilityConfirmationPending = false
        revisit = null
        if (!view.revisiting && assistAvailable) startAssistedSetup(service)
    }

    /** "Start setting auto" "Try setting auto set again": barrier-free, go from head to head, do a few steps, and jump. */
    fun startAssist() {
        val service = ScreenAccessibility.instance.value ?: return
        assistFailed = false
        manualChosen = false
        accessibilityConfirmationPending = false
        revisit = null
        startAssistedSetup(service)
    }

    /** Change to manual settings: stop the auto-action that is being done; and stop at one barrier-free step and go down like the old "jumping." */
    fun chooseManual() {
        navigation?.cancel()
        manualChosen = true
        if (view.current == SetupStep.Accessibility) {
            accessibilityConfirmationPending = false
            accessibilitySkipped = true
            revisit = null
        }
    }

    fun openDeveloperSetting(manual: Fix) {
        val service = ScreenAccessibility.instance.value
        if (!assistDeveloperOptions || service == null) {
            onFix(manual)
            return
        }
        startAssistedSetup(service)
    }

    fun openPairing(assist: Boolean) {
        navigation?.cancel()
        val service = ScreenAccessibility.instance.value
        if (assist && service != null) {
            startAssistedSetup(service)
            return
        }
        pairing.begin()
        onFix(Fix.OpenWirelessDebugging)
    }
    // If you stop at the same place and there is no progress, count the time. If you change the place, count from the beginning; when the time limit is reached, there is no need to count again.
    val stallPoint = PhoneSetupFlow.stallPoint(view)
    LaunchedEffect(stallPoint) {
        stalledMs = 0L
        if (stallPoint == null) return@LaunchedEffect
        val start = SystemClock.elapsedRealtime()
        while (stalledMs < PhoneSetupFlow.STALL_MS) {
            delay(1_000L)
            stalledMs = SystemClock.elapsedRealtime() - start
        }
    }
    // You can keep it if you have a computer-based startup
    LaunchedEffect(view.usbFallback) { if (view.usbFallback) usbAsked = true }
    // Other switches are detected to be back on the way; accessibility sessions await confirmation by users.
    val revisitDetected = revisit?.let { PhoneSetupFlow.detected(it, inputs) }
    var revisitSawOff by rememberSaveable(revisit) { mutableStateOf(false) }
    LaunchedEffect(revisit, revisitDetected) {
        if (revisitDetected == false) revisitSawOff = true
        else if (revisitDetected == true && revisitSawOff && !confirmationPending) revisit = null
    }
    // Starts connection or has succeeded: no longer stopping at the back of the road, depending on the assistant
    LaunchedEffect(view.phase) { if (view.phase == SetupPhase.Working || view.phase == SetupPhase.Success) revisit = null }
    // Step to match: start looking for matching windows; request is not allowed at this time of notice (the pairing code is to be filled in the notice).
    // The matching signal is off to the system setup, not to jump automatically, and to the page, you have to put the button on
    LaunchedEffect(view.current) {
        if (!confirmationPending && view.current == SetupStep.PairingCode) pairing.begin()
    }
    // Stopping on a step-by-step basis and leaving the guide page, most of them cutting themselves to set the system to open the twinning window (not necessarily by "go to wireless debugging"): from this point on, see 10 minutes
    // In order to prevent the guide page from being left open for a long time, the notifications for reading the pairing code and filling in the code have stopped.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (!confirmationPending && view.current == SetupStep.PairingCode) pairing.begin()
    }
    // Access is systematically disconnected when one step is reached: one step is not returned to accessibility, and one step is taken to make the most of the accessibility
    // You're gonna have to do the same thing as you did, and you're gonna do it in the notice, and you're gonna read it yourself
    LaunchedEffect(view.current) {
        if (view.current == SetupStep.PairingCode) accessibilitySkipped = true
    }
    val notificationsOff = view.notifyIssue == PairingNotifyIssue.NotificationsOff
    LaunchedEffect(notificationsOff, activityState) {
        if (!confirmationPending && notificationsOff && !askedNotifications &&
            activityState == Lifecycle.State.RESUMED && navigation?.isActive != true
        ) {
            askedNotifications = true
            onFix(Fix.AllowNotifications)
        }
    }
    LaunchedEffect(view.phase) { if (view.phase == SetupPhase.Success) phone.setupPrompt.clear() }
    // When you open the guide page, get your script ready for "Put it on the computer" (new password for assistant in the absence)
    LaunchedEffect(Unit) { phone.shellManager.usbScript.refresh() }
    val usbCommand = remember { phone.shellManager.usbScript.command() }

    val copyUsbCommand = {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(PhoneSetupCopy.USB_TITLE, usbCommand))
        Toast.makeText(context, PhoneSetupCopy.USB_COPIED, Toast.LENGTH_SHORT).show()
    }
    // Disable of setting: remove matching notifications, stop looking for matching windows (the code is inserted in the notice bar as soon as you have reached the match, and will hang without the switch; end also ends the rematching).
    // It's done while you're doing it. You keep it together
    val close = {
        navigation?.cancel()
        if (view.phase == SetupPhase.Guide || view.phase == SetupPhase.Failed) pairing.end() else pairing.cancelRepair()
        onClose()
    }
    BackHandler(onBack = close)
    val auto = assistAvailable && !view.revisiting
    val canRetryAssist = accessibilityFirst && developerProfile != null && inputs.accessibility && (assistFailed || manualChosen)
    PhoneSetupContent(
        view = view,
        screen = SetupScreens.pick(view, inputs.wirelessMissing, auto, assisting),
        progress = AutoProgress(
            developerOptions = inputs.developerOptions, usbDebugging = inputs.usbDebugging,
            wirelessDebugging = inputs.wirelessDebugging == true, computer = inputs.wirelessMissing,
        ),
        onStartAssist = ::startAssist,
        onManual = if (accessibilityFirst && !manualChosen) ::chooseManual else null,
        onRetryAssist = if (canRetryAssist) ::startAssist else null,
        onStepAction = { step ->
            when (step) {
                SetupStep.DeveloperOptions -> openDeveloperSetting(Fix.OpenAboutPhone)
                SetupStep.UsbDebugging -> openDeveloperSetting(Fix.OpenUsbDebugging)
                SetupStep.Accessibility -> openAccessibility()
                SetupStep.WirelessDebugging -> if (assistPairing) openPairing(true) else onFix(Fix.OpenDeveloperOptions)
                SetupStep.PairingCode -> openPairing(assistPairing)
                SetupStep.Connect -> Unit
            }
        },
        onFailureFix = { fix ->
            when (fix) {
                BuiltinShellFix.Retry -> onFix(Fix.RetryPhoneHelper)
                BuiltinShellFix.RePair -> openPairing(assistPairing)
                BuiltinShellFix.OpenWifi -> onFix(Fix.OpenWifi)
                BuiltinShellFix.OpenWirelessDebugging -> onFix(Fix.OpenWirelessDebugging)
                BuiltinShellFix.RunUsbCommand -> copyUsbCommand()
            }
        },
        onAllowNotifications = { onFix(Fix.AllowNotifications) },
        onOpenPairingChannel = { onFix(Fix.OpenPairingChannel) },
        headsUpLowered = status.notificationsAllowed && (status.attentionLowered || status.resultLowered),
        onOpenHeadsUp = { onFix(if (status.attentionLowered) Fix.OpenAttentionChannel else Fix.OpenResultChannel) },
        onConfirmStep = { step ->
            if (step == SetupStep.Accessibility) confirmAccessibility()
            else { confirmed = confirmed + step; revisit = null }
        },
        onSubmit = { code, port -> pairing.submit(code, port) },
        onClose = close,
        onAppInfo = { onFix(Fix.OpenAppInfo) },
        onSkipAccessibility = { accessibilityConfirmationPending = false; accessibilitySkipped = true; revisit = null },
        onRevisit = { step -> revisit = step },
        onboarding = onboarding,
        onDiagnostics = { diagnosticsOpen = true },
        scanning = scanning,
        onConnectPort = { port ->
            phone.pairing.scope.launch {
                phone.sharedShell.reconnect()
                phone.shellManager.connectWithPort(port)
            }
        },
        usbCommand = usbCommand,
        onAskUsb = { usbAsked = true },
        onCopyUsbCommand = copyUsbCommand,
        assistPairing = assistPairing,
        assistAccessibility = accessibilityFirst && !view.revisiting,
        assistDeveloperOptions = assistDeveloperOptions,
        onManualDeveloperOptions = { onFix(Fix.OpenAboutPhone) },
        assistFailed = assistFailed,
    )
    // The card sends the diagnosis to the author at any point: it's a direct entry at the moment, and the steps confirmed by the user are in it
    if (diagnosticsOpen) {
        DiagnosticsSheet(load = { Diagnostics.render(DiagnosticsCollector.collect(context, status, inputs)) }, onDismiss = { diagnosticsOpen = false })
    }
}

/** The guide page draws which screen at this point, see [SetupScreens.pick]. Success and "can't set" see [SetupPhase], not here. */
enum class SetupScreen {
    /** Start: One word, one "open the barrier." */
    Start,
    /** Accessibility is open, and the user point "starts auto-set" (just back on the barrier or automatically set up a halfway back to ULTRON-PRO). */
    Ready,
    /** ULTRON-PRO is clicking for the user in the system settings, or is connecting. */
    Running,
    /** There is no wireless debugging in the system, developer options and USB debugging have been turned on: use the computer to run the startup command. */
    Computer,
    /** Manual setup: List of steps. */
    Checklist,
}

/** Automatically set the progress of that screen: several switches read; [computer] is really no wireless debugging, and the last one is "to start with a computer". */
data class AutoProgress(
    val developerOptions: Boolean = false,
    val usbDebugging: Boolean = false,
    val wirelessDebugging: Boolean = false,
    val computer: Boolean = false,
)

internal object SetupScreens {
    /** When still stopped at these steps, the mobile phone without wireless debugging should complete them first and then give the computer command. */
    private val BEFORE_COMPUTER = setOf(SetupStep.Accessibility, SetupStep.DeveloperOptions, SetupStep.UsbDebugging)

    /**
     * The user only needs to do one thing (turn on accessibility), and ULTRON-PRO will do the rest automatically; the result is one of three: success, failure (turn to manual list), or no wireless debugging (turn to computer command).
     * [auto] means that the phone can be set automatically, and the user does not have to manually set it; [assisting] means that ULTRON-PRO is currently being clicked in the system settings.
     * When there is no wireless debugging ([wirelessMissing]), regardless of automatic or manual, after completing the first few steps, switch to the computer command screen.
     */
    fun pick(view: SetupView, wirelessMissing: Boolean, auto: Boolean, assisting: Boolean): SetupScreen = when {
        assisting && auto -> SetupScreen.Running
        wirelessMissing && view.current !in BEFORE_COMPUTER -> SetupScreen.Computer
        !auto -> SetupScreen.Checklist
        view.phase == SetupPhase.Working -> SetupScreen.Running
        view.phase == SetupPhase.Failed -> SetupScreen.Checklist
        view.current == SetupStep.Accessibility && !view.canConfirmAccessibility -> SetupScreen.Start
        else -> SetupScreen.Ready
    }
}

/**
 * Boot page without status for easy testing. [screen] Decide which screen to draw (see [SetupScreen]): start, confirm, automatic setting, computer command is to center one screen,
 * A main button at the bottom; [SetupScreen.Checklist] is a manual list of steps: the completed tick "opened" and the current step is going forward, the later ash is going to be left behind
 * One main button in the current step, the rest of which is the subbutton of the shallow gray bottom; rarely the "Is there a problem?"
 * You can read the switch a few steps. [onConfirmStep]("Opened,Next steps.");The steps that are done can be lighted with arrows.,[onRevisit] Go back and do it again.,Pass null It's back to the original step.
 * When [onboarding] is true, it is the last step of getting started for the first time, and there will be an extra row of pagination points at the bottom. [onSubmit] The received code has been verified to be a 6-digit number.
 * When the pairing step notification cannot be sent ([SetupView.needsNotifications]), the first notification is the main button: [onAllowNotifications] or [onOpenPairingChannel].
 * The topbar is "..." "the manual settings."([onManual],Only when setting up automatically)And "replicate diagnostic information."([onDiagnostics]);There are diagnostics in the wrong step of the failure.
 * The following is a list of the steps that can be taken to get out of the country, except for success ( "said later" or return): not to lock users on this page.
 * When [scanning] is true, the connection step indicates that the machine is looking for a port; when it cannot be connected, [onConnectPort] receives the wireless debugging port filled in by the user (verified 1–65535).
 * [usbCommand] does not "go to computer" for free time: there is only one "no wireless debugging found?" in the list
 * When [SetupView.usbFallback] is true, give the command and copy button ([onCopyUsbCommand]) in the current step.
 * [onRetryAssist] is not empty, there is an "Auto-Sett again" at the bottom of the list.
 * This environment is not equipped with mobile phones: only one card and "know" is available, and no steps are listed.
 */
@Composable
fun PhoneSetupContent(
    view: SetupView,
    onStepAction: (SetupStep) -> Unit,
    onFailureFix: (BuiltinShellFix) -> Unit,
    onAllowNotifications: () -> Unit,
    onConfirmStep: (SetupStep) -> Unit,
    onSubmit: (code: String, port: Int?) -> Unit,
    onClose: () -> Unit,
    screen: SetupScreen = SetupScreen.Checklist,
    progress: AutoProgress = AutoProgress(),
    onStartAssist: () -> Unit = {},
    onManual: (() -> Unit)? = null,
    onRetryAssist: (() -> Unit)? = null,
    headsUpLowered: Boolean = false,
    onOpenHeadsUp: () -> Unit = {},
    onAppInfo: () -> Unit = {},
    onSkipAccessibility: () -> Unit = {},
    onRevisit: (SetupStep?) -> Unit = {},
    onboarding: Boolean = false,
    onOpenPairingChannel: () -> Unit = {},
    onDiagnostics: (() -> Unit)? = null,
    scanning: Boolean = false,
    onConnectPort: ((Int) -> Unit)? = null,
    usbCommand: String? = null,
    onAskUsb: () -> Unit = {},
    onCopyUsbCommand: () -> Unit = {},
    assistPairing: Boolean = false,
    assistAccessibility: Boolean = false,
    assistDeveloperOptions: Boolean = false,
    onManualDeveloperOptions: () -> Unit = {},
    assistFailed: Boolean = false,
) {
    val canRevisit = view.phase == SetupPhase.Guide || view.phase == SetupPhase.Failed
    fun revisitable(step: SetupStep) = canRevisit && step != view.current && step in PhoneSetupFlow.REVISITABLE &&
        view.marks.getValue(step) in setOf(StepMark.Done, StepMark.Skipped, StepMark.Failed)
    var moreOpen by remember { mutableStateOf(false) }
    // Successful, unscreened; commands are required for the computer command screen
    val shown = when {
        view.phase == SetupPhase.Success || view.phase == SetupPhase.Unavailable -> null
        screen == SetupScreen.Computer && usbCommand == null -> SetupScreen.Checklist
        else -> screen
    }
    val checklist = shown == SetupScreen.Checklist
    val manualEntry = onManual.takeIf { shown != null && !checklist }
    PlainListTheme {
        val c = UltronProTheme.colors
        PageBackground {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
                val moreLabel = stringResource(R.string.more)
                val title = when {
                    !checklist -> ""
                    onRetryAssist != null || assistFailed -> stringResource(R.string.phone_manual)
                    else -> PhoneSetupCopy.BAR_TITLE
                }
                TopBar(
                    title, UltronProIcons.Back, onClose, stringResource(R.string.back),
                    right = if (onDiagnostics != null || manualEntry != null) {
                        { Box(Modifier.testTag("setup-more")) { BarIconButton(UltronProIcons.More, moreLabel, { moreOpen = true }) } }
                    } else null,
                )
                when {
                    view.phase == SetupPhase.Unavailable -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        // This environment has no way of getting an assistant: it just means that it doesn't work
                        GroupCard {
                            Column(Modifier.padding(16.dp).testTag("setup-unavailable")) {
                                Text(PhoneSetupCopy.UNAVAILABLE, style = UltronProType.BodyStrong, color = c.ink)
                                Text(PhoneSetupCopy.UNAVAILABLE_REASON, Modifier.padding(top = 6.dp), style = UltronProType.Caption, color = c.ink2)
                            }
                        }
                    }
                    view.phase == SetupPhase.Success -> Centered(Modifier.weight(1f)) {
                        Hero({ ArtTile(UltronProIcons.Check, dark = true) }, PhoneSetupCopy.SUCCESS_LINE, PhoneSetupCopy.SUCCESS_SUB, Modifier.testTag("setup-success"))
                        Text(
                            PhoneSetupCopy.successNote(view.restart), Modifier.padding(top = 20.dp, start = 24.dp, end = 24.dp),
                            style = UltronProType.Hint, color = c.ink3, textAlign = TextAlign.Center,
                        )
                    }
                    shown == SetupScreen.Start -> Centered(Modifier.weight(1f)) {
                        Hero({ ArtTile(UltronProIcons.Phone, dark = false) }, stringResource(R.string.phone_hero_title), stringResource(R.string.phone_hero_lead), Modifier.testTag("setup-start"))
                    }
                    shown == SetupScreen.Ready -> Centered(Modifier.weight(1f)) {
                        Hero(
                            { ArtTile(UltronProIcons.Check, dark = true) },
                            stringResource(if (view.canConfirmAccessibility) R.string.phone_ready_title else R.string.phone_hero_title),
                            stringResource(R.string.phone_ready_lead), Modifier.testTag("setup-ready"),
                        )
                    }
                    shown == SetupScreen.Running -> Centered(Modifier.weight(1f)) {
                        Hero({ Ring() }, stringResource(R.string.phone_running_title), null, Modifier.testTag("setup-running"))
                        RunList(progress, view.phase == SetupPhase.Working)
                    }
                    shown == SetupScreen.Computer -> ComputerStart(view, usbCommand!!, onCopyUsbCommand, Modifier.weight(1f))
                    else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
                        val working = view.phase == SetupPhase.Working
                        if (assistFailed) {
                            Text(
                                stringResource(R.string.phone_assist_failed), Modifier.padding(start = 6.dp, end = 6.dp, bottom = 12.dp).testTag("setup-assist-failed"),
                                style = UltronProType.Caption, color = c.ink2,
                            )
                        }
                        GroupCard {
                            view.order.forEachIndexed { index, step ->
                                val mark = view.marks.getValue(step)
                                val connecting = working && step == SetupStep.Connect
                                val value = when (mark) {
                                    StepMark.Done -> PhoneSetupCopy.step(step).done
                                    StepMark.Skipped -> PhoneSetupCopy.ACCESSIBILITY_SKIPPED
                                    else -> null
                                }
                                StepRow(
                                    step, index + 1, mark, expanded = step == view.current || connecting, first = index == 0, value = value,
                                    onClick = if (revisitable(step)) ({ onRevisit(step) }) else null,
                                ) {
                                    if (step == view.current) CurrentStepBody(
                                        step, view, onStepAction, onFailureFix, onAllowNotifications, onOpenPairingChannel, headsUpLowered, onOpenHeadsUp,
                                        onConfirmStep, onSubmit, onAppInfo, onSkipAccessibility, onRevisit, onDiagnostics, onConnectPort,
                                        assistPairing, assistAccessibility, assistDeveloperOptions, onManualDeveloperOptions,
                                        onAskUsb = if (usbCommand != null && !view.usbFallback) onAskUsb else null,
                                    )
                                    if (connecting) WorkingLine(scanning)
                                    if (usbCommand != null && view.usbFallback && (step == view.current || connecting)) {
                                        UsbStartCard(view.restart, usbCommand, onCopyUsbCommand)
                                    }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                    if (onboarding) ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Phone), Modifier.padding(bottom = 14.dp))
                    val later = @Composable {
                        UltronProButton(PhoneSetupCopy.LATER, onClose, Modifier.fillMaxWidth().testTag("setup-later"), kind = ButtonKind.Text, size = ButtonSize.Medium)
                    }
                    when {
                        view.phase == SetupPhase.Success -> UltronProButton(
                            if (onboarding) PhoneSetupCopy.START_USING else PhoneSetupCopy.SUCCESS_DONE, onClose,
                            Modifier.fillMaxWidth().testTag("setup-done"),
                        )
                        view.phase == SetupPhase.Unavailable -> UltronProButton(stringResource(R.string.ok_got_it), onClose, Modifier.fillMaxWidth().testTag("setup-got-it"))
                        shown == SetupScreen.Start -> {
                            UltronProButton(stringResource(R.string.phone_hero_action), { onStepAction(SetupStep.Accessibility) }, Modifier.fillMaxWidth().testTag("setup-action"))
                            // App not installed from the app store, system may not open: go to the restricted settings in the application information first
                            if (view.showAppInfo) UltronProButton(
                                PhoneSetupCopy.APP_INFO, onAppInfo, Modifier.padding(top = 10.dp).fillMaxWidth().testTag("setup-app-info"), kind = ButtonKind.Tonal,
                            )
                            later()
                        }
                        shown == SetupScreen.Ready -> {
                            UltronProButton(stringResource(R.string.phone_ready_action), onStartAssist, Modifier.fillMaxWidth().testTag("setup-start-assist"))
                            later()
                        }
                        shown == SetupScreen.Running -> UltronProButton(
                            stringResource(R.string.phone_running_stop), { onManual?.invoke() }, Modifier.fillMaxWidth().testTag("setup-stop-assist"),
                            kind = ButtonKind.Text, size = ButtonSize.Medium,
                        )
                        shown == SetupScreen.Computer -> {
                            WaitLine(if (view.phase == SetupPhase.Working) PhoneSetupCopy.WORKING else stringResource(R.string.phone_computer_waiting))
                            later()
                        }
                        else -> {
                            onRetryAssist?.let {
                                UltronProButton(stringResource(R.string.phone_retry_assist), it, Modifier.fillMaxWidth().testTag("setup-retry-assist"), kind = ButtonKind.Tonal)
                            }
                            later()
                        }
                    }
                }
            }
        }
        if (moreOpen) {
            val actions = listOfNotNull(
                manualEntry?.let { SheetAction(stringResource(R.string.phone_manual), UltronProIcons.Lines, onClick = it) },
                onDiagnostics?.let { SheetAction(PhoneSetupCopy.DIAGNOSTICS, UltronProIcons.Copy, onClick = it) },
            )
            ActionSheet(null, actions, onDismiss = { moreOpen = false })
        }
    }
}

/** When there is one thing on one screen, the content is in the middle; it can be scrolled when it cannot fit. */
@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/** The big picture, big title and a gray text in the middle. */
@Composable
private fun Hero(art: @Composable () -> Unit, title: String, lead: String?, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        art()
        Text(title, Modifier.padding(top = 24.dp), style = HeroTitle, color = c.ink, textAlign = TextAlign.Center)
        lead?.let { Text(it, Modifier.padding(top = 8.dp), style = UltronProType.Body, color = c.ink2, textAlign = TextAlign.Center) }
    }
}

private val HeroTitle = UltronProType.LargeTitle.copy(fontSize = 23.sp, lineHeight = 30.sp)
private val ArtShape = RoundedCornerShape(32.dp)

/** An icon in a rounded square: [dark] is a light icon with a dark background (ready done), otherwise it is a white background. */
@Composable
private fun ArtTile(icon: ImageVector, dark: Boolean) {
    val c = UltronProTheme.colors
    Box(Modifier.size(104.dp).background(if (dark) c.ink else c.surface, ArtShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(44.dp), tint = if (dark) c.surface else c.ink)
    }
}

/** The circle that rotates during automatic setting, with the mobile phone in the middle. */
@Composable
private fun Ring() {
    val c = UltronProTheme.colors
    Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.fillMaxSize(), color = c.ink, trackColor = c.hair, strokeWidth = 3.dp)
        Icon(UltronProIcons.Phone, null, Modifier.size(36.dp), tint = c.ink)
    }
}

/** Several items that are automatically set: ticking when done, turning in progress, and gray at the back. Only the last item is left when [connecting]. */
@Composable
private fun RunList(p: AutoProgress, connecting: Boolean) {
    val c = UltronProTheme.colors
    val items = buildList {
        add(stringResource(R.string.phone_run_dev) to p.developerOptions)
        add(stringResource(R.string.phone_run_usb) to p.usbDebugging)
        if (p.computer) add(stringResource(R.string.phone_run_computer) to false)
        else {
            add(stringResource(R.string.phone_run_wireless) to (p.wirelessDebugging || connecting))
            add(stringResource(R.string.phone_run_connect) to false)
        }
    }
    val current = items.indexOfFirst { !it.second }
    Column(Modifier.padding(top = 26.dp).width(220.dp).testTag("setup-run-list"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEachIndexed { i, (label, done) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    when {
                        done -> DoneDot(20.dp)
                        i == current -> CircularProgressIndicator(Modifier.size(16.dp), color = c.ink, strokeWidth = 2.dp)
                        else -> Box(Modifier.size(18.dp).border(1.5.dp, c.ink3.copy(alpha = 0.6f), CircleShape))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(label, style = UltronProType.Body, color = if (done || i == current) c.ink else c.ink3)
            }
        }
    }
}

/** Done: a tick in the dark dot. */
@Composable
private fun DoneDot(size: Dp) {
    val c = UltronProTheme.colors
    Box(Modifier.size(size).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
        Icon(UltronProIcons.Check, null, Modifier.size(size * 0.6f), tint = c.surface)
    }
}

/** Bottom line: What are you waiting for? */
@Composable
private fun WaitLine(text: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).testTag("setup-waiting"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        CircularProgressIndicator(Modifier.size(13.dp), color = UltronProTheme.colors.ink2, strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = UltronProType.Caption, color = UltronProTheme.colors.ink2)
    }
}

/**
 * Mobile phones without wireless debugging: Developer options and USB debugging have been turned on, and the only thing left is to connect the computer with a data cable and run a startup command.
 * When the assistant was supposed to start this way, and now stopped ([HelperRestart.UsbCommand]), the title said "Run it again" and it said the reason for the stop.
 */
@Composable
private fun ComputerStart(view: SetupView, command: String, onCopy: () -> Unit, modifier: Modifier) {
    val c = UltronProTheme.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).testTag("setup-computer")) {
        Hero(
            { ArtTile(UltronProIcons.Desktop, dark = false) },
            stringResource(if (view.restart == HelperRestart.UsbCommand) R.string.phone_usb_again_title else R.string.phone_computer_title),
            stringResource(R.string.phone_computer_lead),
        )
        view.failure?.let { f ->
            val fc = PhoneSetupCopy.failure(f.reason)
            Column(Modifier.padding(top = 20.dp).fillMaxWidth().background(c.surface, UltronProShapes.Chip).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(fc.title, style = UltronProType.BodyStrong, color = c.ink)
                Text(fc.body, Modifier.padding(top = 2.dp), style = UltronProType.Caption, color = c.ink2)
            }
        }
        Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            DoneDot(24.dp)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.phone_computer_done), Modifier.weight(1f), style = UltronProType.Body, color = c.ink2)
            Text(PhoneSetupCopy.step(SetupStep.UsbDebugging).done, style = UltronProType.Caption, color = c.ink3)
        }
        Row(Modifier.padding(top = 18.dp)) {
            Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
                Text("2", style = UltronProType.Label.copy(fontWeight = FontWeight.Bold), color = c.surface)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.phone_computer_run), style = UltronProType.BodyStrong, color = c.ink)
                Text(stringResource(R.string.phone_computer_hint), Modifier.padding(top = 3.dp), style = UltronProType.Caption, color = c.ink2)
                CommandBlock(command, onCopy, Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** Dark-down command, "replicate" in the bottom right corner. */
@Composable
private fun CommandBlock(command: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(CommandBg, UltronProShapes.Chip).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
        Text(command, Modifier.testTag("setup-usb-command"), fontFamily = FontFamily.Monospace, style = UltronProType.Hint, color = CommandInk)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Row(
                Modifier.background(CommandButton, UltronProShapes.Tile).clickable(onClick = onCopy).padding(horizontal = 12.dp, vertical = 6.dp).testTag("setup-usb-copy"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(UltronProIcons.Copy, null, Modifier.size(14.dp), tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text(PhoneSetupCopy.USB_COPY, style = UltronProType.Label, color = Color.White)
            }
        }
    }
}

private val CommandBg = Color(0xFF141416)
private val CommandInk = Color(0xFFD9D9DE)
private val CommandButton = Color(0xFF2C2C30)

/**
 *Another route from the list: Use your computer to start the assistant via a USB cable. Place it in the current step: title, description, command and copy button.
 * When the assistant was supposed to start ([HelperRestart.UsbCommand]), the title said "Run it again".
 */
@Composable
internal fun UsbStartCard(restart: HelperRestart, command: String, onCopy: () -> Unit) {
    val c = UltronProTheme.colors
    val (title, body) = PhoneSetupCopy.usbCard(restart)
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().background(c.bg, UltronProShapes.Chip).padding(12.dp).testTag("setup-usb")) {
        Text(title, style = UltronProType.BodyStrong, color = c.ink)
        Text(body, Modifier.padding(top = 2.dp), style = UltronProType.Caption, color = c.ink2)
        CommandBlock(command, onCopy, Modifier.padding(top = 10.dp))
    }
}

/** A line in the list: on the left is a mark (tick after completion, solid number for the current step, and empty number for the unfinished step), title and gray text status on the right; [expanded] indicates the content of this step below. */
@Composable
private fun StepRow(
    step: SetupStep,
    number: Int,
    mark: StepMark,
    expanded: Boolean,
    first: Boolean,
    value: String?,
    onClick: (() -> Unit)?,
    body: @Composable () -> Unit,
) {
    val c = UltronProTheme.colors
    val title = PhoneSetupCopy.step(step).title
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).testTag("setup-step-${step.name}")) {
        if (!first) Hairline(start = 60.dp)
        Row(
            Modifier.fillMaxWidth().heightIn(min = UltronProSize.RowMin).padding(horizontal = 16.dp),
            verticalAlignment = if (expanded) Alignment.Top else Alignment.CenterVertically,
        ) {
            StepMarker(number, mark, expanded)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).padding(vertical = if (expanded) 15.dp else 11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, Modifier.weight(1f), style = if (expanded) UltronProType.BodyStrong else UltronProType.Body,
                        color = if (mark == StepMark.Todo || mark == StepMark.Skipped) c.ink3 else c.ink,
                    )
                    value?.let { Text(it, Modifier.padding(start = 12.dp), style = UltronProType.Caption, color = c.ink3) }
                    if (onClick != null) {
                        Spacer(Modifier.width(10.dp))
                        RowChevron()
                    }
                }
                body()
            }
        }
    }
}

@Composable
private fun StepMarker(n: Int, mark: StepMark, expanded: Boolean) {
    val c = UltronProTheme.colors
    Box(Modifier.width(30.dp).then(if (expanded) Modifier.padding(top = 14.dp) else Modifier), contentAlignment = Alignment.Center) {
        when (mark) {
            StepMark.Done -> DoneDot(24.dp)
            StepMark.Failed -> Icon(UltronProIcons.Exclaim, null, Modifier.size(20.dp), tint = c.bad)
            StepMark.Current -> Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
                Text("$n", style = UltronProType.Label.copy(fontWeight = FontWeight.Bold), color = c.surface)
            }
            StepMark.Todo, StepMark.Skipped -> Box(
                Modifier.size(24.dp).border(1.dp, c.ink3.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center,
            ) {
                Text(if (mark == StepMark.Skipped) "–" else "$n", style = UltronProType.Hint.copy(fontWeight = FontWeight.SemiBold), color = c.ink3)
            }
        }
    }
}

/** A button in the current step: the first [primary] is drawn as the main button, and the rest are text links. */
private class StepAction(val text: String, val tag: String, val primary: Boolean, val onClick: () -> Unit)

@Composable
private fun CurrentStepBody(
    step: SetupStep,
    view: SetupView,
    onStepAction: (SetupStep) -> Unit,
    onFailureFix: (BuiltinShellFix) -> Unit,
    onAllowNotifications: () -> Unit,
    onOpenPairingChannel: () -> Unit,
    headsUpLowered: Boolean,
    onOpenHeadsUp: () -> Unit,
    onConfirmStep: (SetupStep) -> Unit,
    onSubmit: (String, Int?) -> Unit,
    onAppInfo: () -> Unit,
    onSkipAccessibility: () -> Unit,
    onRevisit: (SetupStep?) -> Unit,
    onDiagnostics: (() -> Unit)?,
    onConnectPort: ((Int) -> Unit)?,
    assistPairing: Boolean,
    assistAccessibility: Boolean,
    assistDeveloperOptions: Boolean,
    onManualDeveloperOptions: () -> Unit,
    onAskUsb: (() -> Unit)?,
) {
    val c = UltronProTheme.colors
    val copy = PhoneSetupCopy.step(step)
    if (view.canConfirmAccessibility && step == SetupStep.Accessibility) {
        BodyText(stringResource(R.string.phone_step_a11y_confirm_body))
        StepActions(listOf(StepAction(PhoneSetupCopy.TURNED_ON_NEXT, "setup-confirm", true) { onConfirmStep(step) }))
        return
    }
    val actions = mutableListOf<StepAction>()
    var manualOpen by rememberSaveable(step) { mutableStateOf(false) }
    // The rare case of error, which step to go back to, and notification is problematic. Only when it occurs, it's a light base
    view.failure?.let { f ->
        val fc = PhoneSetupCopy.failure(f.reason)
        Column(Modifier.padding(top = 8.dp).fillMaxWidth().background(c.badSoft, UltronProShapes.Chip).padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(fc.title, style = UltronProType.BodyStrong, color = c.bad)
            Text(fc.body, Modifier.padding(top = 2.dp), style = UltronProType.Caption, color = c.ink2)
        }
        // When running USB again, the following card contains commands and copy buttons, and no more repeats
        if (f.fix != BuiltinShellFix.RunUsbCommand || !view.usbFallback) {
            actions += StepAction(PhoneSetupCopy.fixLabel(f.fix), "setup-fix", true) { onFailureFix(f.fix) }
        }
        if (view.phase == SetupPhase.Failed) onDiagnostics?.let { actions += StepAction(PhoneSetupCopy.DIAGNOSTICS, "setup-diagnostics-failed", false, it) }
    }
    // Which of the steps is the most likely reason for failure: to say so, the button to return
    view.suspect?.let { s ->
        Notice(PhoneSetupCopy.suspect(s), "setup-suspect")
        actions += StepAction(PhoneSetupCopy.goBackTo(s.step), "setup-suspect-back", view.failure == null) { onRevisit(s.step) }
    }
    // The Pyramids without accessibility can only be filled in the notification: the notification is fixed without sending it, which is the main button for this step
    val fixNotificationsFirst = step == SetupStep.PairingCode && view.needsNotifications && !view.autoRead
    if (step == SetupStep.PairingCode) {
        when (view.notifyIssue) {
            PairingNotifyIssue.NotificationsOff -> {
                Notice(PhoneSetupCopy.NEED_NOTIFICATIONS, null)
                actions += StepAction(PhoneSetupCopy.ALLOW_NOTIFICATIONS, "setup-notify-fix", fixNotificationsFirst, onAllowNotifications)
            }
            PairingNotifyIssue.ChannelOff -> {
                Notice(PhoneSetupCopy.PAIRING_CHANNEL_OFF, null)
                actions += StepAction(PhoneSetupCopy.OPEN_PAIRING_CHANNEL, "setup-notify-fix", fixNotificationsFirst, onOpenPairingChannel)
            }
            // You can also pull down to fill in without popping up: only remind, not grab the main button; no notification is needed when accessibility is turned on, no mention
            PairingNotifyIssue.NotHeadsUp -> if (!view.autoRead) {
                Notice(PhoneSetupCopy.PAIRING_LOWERED, "setup-pairing-lowered")
                actions += StepAction(PhoneSetupCopy.OPEN_HEADS_UP, "setup-pairing-lowered-open", false, onOpenPairingChannel)
            }
            null -> Unit
        }
        if (headsUpLowered && !view.needsNotifications) {
            Notice(PhoneSetupCopy.HEADS_UP_LOWERED, "setup-heads-up")
            actions += StepAction(PhoneSetupCopy.OPEN_HEADS_UP, "setup-heads-up-open", false, onOpenHeadsUp)
        }
    }

    // A note. A step in pair: Open the door and say ULTRON-PRO read it; not open it is three lines "Clify in the notice."
    val assistedDeveloper = assistDeveloperOptions && step == SetupStep.DeveloperOptions
    val a11y = step == SetupStep.Accessibility
    when {
        step == SetupStep.PairingCode && (assistPairing || view.autoRead) -> BodyText(
            if (assistPairing) stringResource(R.string.phone_step_pair_assisted_body) else PhoneSetupCopy.AUTO_READ_HINT, "setup-pairing-hint",
        )
        step == SetupStep.PairingCode -> NotifyGuide()
        a11y && assistAccessibility -> BodyText(stringResource(R.string.phone_step_a11y_assisted_body))
        assistedDeveloper -> BodyText(stringResource(R.string.phone_step_dev_assisted_body))
        assistPairing && step == SetupStep.WirelessDebugging -> BodyText(stringResource(R.string.phone_step_wireless_assisted_body))
        // The error on the connection was already said
        step == SetupStep.Connect && view.failure != null -> Unit
        else -> BodyText(copy.body)
    }
    if (step == SetupStep.PairingCode && view.portFound && !view.autoRead) {
        Text(PhoneSetupCopy.PORT_FOUND, Modifier.padding(top = 4.dp), style = UltronProType.Caption, color = c.ok)
    }

    // One main button, the rest are text links
    // When automatic assistance is not available, as is the case: one step without barrier, then ULTRON-PRO opens it and is not stopped by "restricted settings"
    val skipFirst = a11y && !assistAccessibility
    if (skipFirst) actions += StepAction(PhoneSetupCopy.ACCESSIBILITY_SKIP, "setup-skip-a11y", true, onSkipAccessibility)
    if (view.failure == null && copy.action != null) {
        val action = when {
            assistedDeveloper -> stringResource(R.string.phone_step_dev_assisted_action)
            assistPairing -> stringResource(R.string.phone_pair_assisted_action)
            else -> copy.action
        }
        actions += StepAction(action, "setup-action", !skipFirst && !fixNotificationsFirst) { onStepAction(step) }
        if (assistedDeveloper) actions += StepAction(PhoneSetupCopy.DEV_MANUAL, "setup-dev-manual", false, onManualDeveloperOptions)
    }
    if (a11y && view.showAppInfo) actions += StepAction(PhoneSetupCopy.APP_INFO, "setup-app-info", false, onAppInfo)
    if (a11y && !skipFirst) actions += StepAction(PhoneSetupCopy.ACCESSIBILITY_SKIP_MANUAL, "setup-skip-a11y", false, onSkipAccessibility)
    // The switch read is a reference: the user says it's open and goes down, and it won't get stuck
    if (step in PhoneSetupFlow.CONFIRMABLE) actions += StepAction(PhoneSetupCopy.TURNED_ON_NEXT, "setup-confirm", false) { onConfirmStep(step) }
    if (step == SetupStep.PairingCode) actions += StepAction(PhoneSetupCopy.MANUAL_TOGGLE, "setup-manual", false) { manualOpen = !manualOpen }
    if (view.revisiting) actions += StepAction(PhoneSetupCopy.REVISIT_BACK, "setup-revisit-back", false) { onRevisit(null) }
    StepActions(actions)
    if (step == SetupStep.WirelessDebugging) onAskUsb?.let { AskLink(PhoneSetupCopy.USB_ASK, "setup-usb-ask", it) }

    if (step == SetupStep.PairingCode && manualOpen) ManualCode(askPort = !view.portFound, onSubmit = onSubmit)
    // Port not found automatically: allow user to fill in the "wire debug" page
    if (step == SetupStep.Connect && view.failure?.reason == BuiltinShellFailure.ConnectFailed) onConnectPort?.let { ConnectPort(it) }
    Trouble(PhoneSetupCopy.trouble(step, assistedDeveloper, view.autoRead))
}

@Composable
private fun BodyText(text: String, tag: String? = null) {
    Text(text, Modifier.padding(top = 6.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier), style = UltronProType.Caption, color = UltronProTheme.colors.ink2)
}

/** Reminder that only appears when it occurs: a piece of light yellow background, one or two sentences. */
@Composable
private fun Notice(text: String, tag: String?) {
    Text(
        text,
        Modifier.padding(top = 8.dp).fillMaxWidth().background(UltronProTheme.colors.warnSoft, UltronProShapes.Chip)
            .padding(horizontal = 12.dp, vertical = 9.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        style = UltronProType.Caption, color = UltronProTheme.colors.ink,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepActions(actions: List<StepAction>) {
    if (actions.isEmpty()) return
    val c = UltronProTheme.colors
    val primary = actions.firstOrNull { it.primary }
    val ordered = listOfNotNull(primary) + actions.filter { it !== primary }
    FlowRow(
        Modifier.padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ordered.forEach { a ->
            UltronProButton(
                a.text, a.onClick, Modifier.testTag(a.tag),
                kind = if (a === primary) ButtonKind.Primary else ButtonKind.Tonal, size = ButtonSize.Medium,
            )
        }
    }
}

/** A line with gray text and an arrow, click to expand another path. */
@Composable
private fun AskLink(text: String, tag: String, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    Row(Modifier.padding(top = 10.dp).heightIn(min = 36.dp).clickable(onClick = onClick).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = UltronProType.Caption, color = c.ink2)
        Spacer(Modifier.width(6.dp))
        RowChevron()
    }
}

/** "Attempted? " : usually, the dots are a few rare lines of treatment. */
@Composable
private fun Trouble(lines: List<String>) {
    if (lines.isEmpty()) return
    val c = UltronProTheme.colors
    var open by rememberSaveable(lines) { mutableStateOf(false) }
    Text(
        PhoneSetupCopy.TROUBLE, Modifier.padding(top = 6.dp).clickable { open = !open }.padding(vertical = 4.dp).testTag("setup-trouble"),
        style = UltronProType.Hint, color = c.ink3,
    )
    if (!open) return
    lines.forEach { Text("· $it", Modifier.padding(top = 2.dp), style = UltronProType.Hint, color = c.ink2) }
}

/** Accessibility is not turned on: Three lines clearly explain how to fill in the pairing code into the notification without leaving the pairing window. */
@Composable
private fun NotifyGuide() {
    val c = UltronProTheme.colors
    Column(Modifier.padding(top = 6.dp).testTag("setup-pairing-guide"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        PhoneSetupCopy.NOTIFY_GUIDE.forEachIndexed { i, line ->
            Row {
                Text("${i + 1}.", Modifier.width(18.dp), style = UltronProType.Caption, color = c.ink3)
                Text(line, Modifier.weight(1f), style = UltronProType.Caption, color = c.ink2)
            }
        }
    }
}

/** What to do when the notification does not pop up: fill in the code directly in the App (and fill in the port when the pairing window cannot be found). */
@Composable
private fun ManualCode(askPort: Boolean, onSubmit: (String, Int?) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Text(PhoneSetupCopy.MANUAL_HINT, Modifier.padding(top = 4.dp), style = UltronProType.Hint, color = UltronProTheme.colors.ink3)
    UltronProTextField(
        code, { code = it; error = null }, Modifier.fillMaxWidth().padding(top = 6.dp).keepsKeyboard().testTag("setup-code"),
        label = { Text(PhoneSetupCopy.CODE_LABEL) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    if (askPort) {
        UltronProTextField(
            port, { port = it; error = null }, Modifier.fillMaxWidth().padding(top = 6.dp).keepsKeyboard().testTag("setup-port"),
            label = { Text(PhoneSetupCopy.PORT_LABEL) }, supportingText = { Text(PhoneSetupCopy.PORT_HINT) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    error?.let { Text(it, Modifier.padding(top = 4.dp), style = UltronProType.Hint, color = UltronProTheme.colors.bad) }
    PillButton(PhoneSetupCopy.SUBMIT, primary = true, tag = "setup-submit") {
        val c = PairingCode.normalize(code)
        val p = if (askPort && port.isNotBlank()) PairingCode.port(port) else null
        error = when {
            c == null -> PhoneSetupCopy.CODE_INVALID
            askPort && port.isNotBlank() && p == null -> PhoneSetupCopy.PORT_INVALID
            else -> null
        }
        if (error == null && c != null) onSubmit(c, p)
    }
}

/** User filled wireless debug port: The whole section may have been glued to "IP address and port" (takes the last colon), with spaces or full-angled numbers; not 1-65535 is null. */
internal object ConnectPortInput {
    fun parse(text: String): Int? {
        val tail = text.substringAfterLast(':').substringAfterLast('：')
        val digits = tail.filterNot { it.isWhitespace() }.map { c -> if (c in '０'..'９') '0' + (c - '０') else c }.joinToString("")
        return PairingCode.port(digits)
    }
}

/** Unconnected: Fill out the port on the "wire debug" page, dot "connect" */
@Composable
private fun ConnectPort(onConnect: (Int) -> Unit) {
    var port by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    UltronProTextField(
        port, { port = it; invalid = false }, Modifier.fillMaxWidth().padding(top = 10.dp).keepsKeyboard().testTag("setup-connect-port"),
        label = { Text(PhoneSetupCopy.CONNECT_PORT_LABEL) },
        supportingText = { Text(if (invalid) PhoneSetupCopy.PORT_INVALID else PhoneSetupCopy.CONNECT_PORT_HINT, color = if (invalid) UltronProTheme.colors.bad else UltronProTheme.colors.ink3) },
        singleLine = true, isError = invalid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    PillButton(PhoneSetupCopy.CONNECT_PORT_SUBMIT, primary = false, tag = "setup-connect-port-submit") {
        val p = ConnectPortInput.parse(port)
        invalid = p == null
        if (p != null) onConnect(p)
    }
}

@Composable
private fun WorkingLine(scanning: Boolean) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(14.dp), color = UltronProTheme.colors.accent, strokeWidth = 2.dp)
        Text(
            if (scanning) PhoneSetupCopy.SCANNING_PORTS else PhoneSetupCopy.WORKING, Modifier.testTag("setup-working"),
            style = UltronProType.Caption, color = UltronProTheme.colors.ink2,
        )
    }
}

@Composable
private fun PillButton(text: String, primary: Boolean, tag: String? = null, onClick: () -> Unit) {
    UltronProButton(
        text, onClick, Modifier.padding(top = 10.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        kind = if (primary) ButtonKind.Primary else ButtonKind.Tonal, size = ButtonSize.Small,
    )
}

// - - set the page "Advanced" - - -

// ---------- Dialogue page ----------

/** The line below the task card when the task requires the use of a mobile phone and the mobile phone operation is not ready. */
@Composable
fun PhoneSetupLine(onOpen: () -> Unit) {
    val shape = UltronProShapes.Card
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).cardSurface(UltronProTheme.colors, shape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(PhoneSetupCopy.DEGRADED_LINE, Modifier.weight(1f), style = UltronProType.Caption, color = UltronProTheme.colors.ink2)
        Text(
            PhoneSetupCopy.DEGRADED_ACTION, Modifier.clickable(onClick = onOpen).padding(4.dp).testTag("phone-setup-open"),
            style = UltronProType.Body.copy(fontWeight = FontWeight.SemiBold), color = UltronProTheme.colors.ink,
        )
    }
}
