package com.wangzan101.ultronpro.core.device.shell

/** Six steps of guidance, in the usual order; ULTRON-PRO can move the user to the front without obstacles when setting points, see [SetupInputs.accessibilityFirst]. */
enum class SetupStep { DeveloperOptions, UsbDebugging, Accessibility, WirelessDebugging, PairingCode, Connect }

/** [Skipped]: The user skipped this step (only accessibility can skip it). */
enum class StepMark { Done, Current, Todo, Failed, Skipped }

enum class SetupPhase {
    /** Wait for the user to take a certain step. */
    Guide,
    /** Pairing, connecting, booting: Display progress. */
    Working,
    Success,
    /** Error: [SetupView.failure] Provides cause and fix, [SetupView.suspect] Indicates the most likely step to go back and redo. */
    Failed,
    /** There is no path to becoming an assistant in this environment (see [PhoneSetupFlow.unavailable]): From the start, it is clear that no steps will be given. */
    Unavailable,
}

/** Pairing notification channel looks like: [Off] is turned off, notifications cannot be sent; [Lowered] Users can set it so that it no longer pops up at the top of the screen, and you can also scroll down the notification bar to fill it in. */
enum class PairingChannelHealth { Ready, Lowered, Off }

/** The pairing code must be entered in the notification to notify any unprepared items. */
enum class PairingNotifyIssue {
    /** ULTRON-PRO is not allowed to send notifications (permission or app-wide notification toggles). */
    NotificationsOff,
    /** Notifications related to "Matching" have been turned off. */
    ChannelOff,
    /** The "Pairing" notification will not pop up: "No blocking, only reminders." */
    NotHeadsUp,
}

/**
 * Input on the boot page: switches read from system settings, user confirmations, and assistant status.
 * The toggles read are only used to automatically check and give prompts, not to block the issue: some phones cannot read or read correctly, so the user clicks "I have turned it on, next" ([confirmed]) to proceed.
 * [wirelessDebugging] If it's null, it means the phone can't read this switch (without using the original settings): don't block it, just keep it on and proceed down.
 * [confirmed] refers to the steps users say have been completed; [revisit] is when the user clicked a previous step in the list and wants to go back and redo it.
 * [repair] The user clicked "Repair" on the settings page: even if it is running, it returns to the pairing step until a new pairing starts.
 * [usbDebugging] When enabled, even if Wi-Fi is disconnected or wireless debugging is disabled by the system, the assistant will not stop.
 * [accessibility] is ULTRON-PRO's accessibility service during operation: it reads the pairing code during pairing; Users can skip ([accessibilitySkipped]) and return to fill in the notification.
 * [accessibilityFirst]: This phone ULTRON-PRO can help users click system settings (open developer options, open pairing window), smoothly moving to step one;
 * Otherwise, follow the original order of developer options, USB debugging, and accessibility. Accessibility is recommended to be skipped.
 * [accessibilityConfirmationPending] is only useful when [accessibilityFirst]: once accessibility is enabled, the user must return to ULTRON-PRO to confirm, and after confirmation, ULTRON-PRO will continue to click.
 * [restrictedSettings] means the system may block accessibility (apps not installed from the app store must first allow restricted settings in the app info).
 * [notificationsAllowed], [[pairingChannel] Decide whether the pairing code can be entered in the notification.
 * The following three decisions determine whether to "switch to computer boot" (see [SetupView.usbFallback]):
 * [wirelessMissing] means the system doesn't have wireless debugging at all (the original version always wrote this setting at startup; if you can't read it, it means the system doesn't have this feature);
 * [stalledMs] is stuck on wireless debugging, pairing (not yet found, pairing window), and automatic connection — how long has it been with no progress (see [PhoneSetupFlow.stallPoint]);
 * [usbAsked] The user clicked "Can't find wireless debugging?" , or the card has already appeared (once it appears, it is not taken back to avoid losing moments).
 * [restart] is what the assistant relies on after stopping it to restart. (see [HelperRestart]): When only USB boot commands are used, wireless debugging and pairing steps are skipped,
 * When the assistant stops, it stops at the connection step to announce it stops and gives commands, but does not return to wireless debugging steps.
 * [developerSettingsMissing] means the system cannot open the "Developer Options" page (the Intent you skipped to has no page): when it is formed together with [wirelessMissing],
 * Users cannot enable USB debugging or wireless debugging, see [PhoneSetupFlow.unavailable].
 */
data class SetupInputs(
    val developerOptions: Boolean,
    val wirelessDebugging: Boolean?,
    val status: BuiltinShellStatus,
    val discovery: PairingDiscovery = PairingDiscovery.Idle,
    val notificationsAllowed: Boolean = true,
    val pairingChannel: PairingChannelHealth = PairingChannelHealth.Ready,
    val repair: Boolean = false,
    val usbDebugging: Boolean = true,
    val accessibility: Boolean = true,
    val accessibilitySkipped: Boolean = false,
    val restrictedSettings: Boolean = false,
    val confirmed: Set<SetupStep> = emptySet(),
    val revisit: SetupStep? = null,
    val wirelessMissing: Boolean = false,
    val stalledMs: Long = 0L,
    val usbAsked: Boolean = false,
    val restart: HelperRestart = HelperRestart.None,
    val developerSettingsMissing: Boolean = false,
    val accessibilityFirst: Boolean = false,
    val accessibilityConfirmationPending: Boolean = false,
)

/** The most likely reason for unsuccessful pairing or connection: [step] This step is read as closed; [unreadable] Honestly, this phone can't read it at all. */
data class SetupSuspect(val step: SetupStep, val unreadable: Boolean)

data class SetupView(
    val phase: SetupPhase,
    val marks: Map<SetupStep, StepMark>,
    /** The steps to take at this moment (when Guide and Failed); Null when Working/Success. */
    val current: SetupStep?,
    val failure: BuiltinShellStatus.Failed? = null,
    /** The pairing window has been found: prompting the user to enter a code in the notification. */
    val portFound: Boolean = false,
    /** Stop at the moment of pairing to notify the issue here; [needsNotifications] must be fixed before entering the code in the notification. */
    val notifyIssue: PairingNotifyIssue? = null,
    /** Pairing step is enabled without obstacles: ULTRON-PRO reads the pairing code by itself, no need to fill in the notifications. */
    val autoRead: Boolean = false,
    /** When stepping into Barrier-Free Information, the entry for "Allow restricted settings for application information" is provided. */
    val showAppInfo: Boolean = false,
    /** If you fail, the interface will show a button to redo the most likely step before redoing. */
    val suspect: SetupSuspect? = null,
    /** The current step is redone by the user clicking back: the interface says "Go back to the original step." */
    val revisiting: Boolean = false,
    /** At this step, the card that "switched to computer booting" will likely fail to use wireless debugging or will freeze. No rewards when walking normally. */
    val usbFallback: Boolean = false,
    /** After the assistant stops, what does it rely on to get back up again? (Copy [SetupInputs.restart]): The success page reminder, the "Switch to computer startup" card, see what it says. */
    val restart: HelperRestart = HelperRestart.None,
    val canConfirmAccessibility: Boolean = false,
    /** The order of steps in the list is shown in [PhoneSetupFlow.order]. */
    val order: List<SetupStep> = SetupStep.entries,
) {
    /** If notifications cannot be sent (not allowed, or the "matching" notification is disabled): the matching code must be entered in the notification and fixed first. */
    val needsNotifications: Boolean
        get() = notifyIssue == PairingNotifyIssue.NotificationsOff || notifyIssue == PairingNotifyIssue.ChannelOff
}

/**
 * Boot page state machine: Every input change (system settings switch, user confirmation, assistant status, matching window progress) is recalculated, with no intermediate states.
 * Success depends only on the assistant: once connected, it's set up, no matter what you read earlier. After reading the first few steps, check the box automatically once it's done; If you read it incorrectly and the user hasn't confirmed it, it just stops at that step,
 * But users can always click "I'm already opened, Next" to scroll down, so no steps freeze.
 * When the switch is turned off and not confirmed out of time, regardless of what the assistant did before, it reverts to that step.
 */
object PhoneSetupFlow {
    /** Pairing or connection may fail because the previous switch is not turned on (if the pairing code is incorrect, the pairing window is open and not counted). */
    private val SWITCH_RELATED = setOf(BuiltinShellFailure.PairingWindowClosed, BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.Unknown)

    /** The steps users can redo by clicking back: the automatic connection step does not require the user to do. */
    val REVISITABLE: Set<SetupStep> = SetupStep.entries.toSet() - SetupStep.Connect

    /** There are steps like "I've turned it on, next": read the system switch (skip it for convenience). */
    val CONFIRMABLE: Set<SetupStep> = setOf(SetupStep.DeveloperOptions, SetupStep.UsbDebugging, SetupStep.WirelessDebugging)

    /** After getting stuck on [stallPoint] for so long with no progress, they just said 'Switch to computer startup.' */
    const val STALL_MS = 45_000L

    /** These types of failures indicate that wireless debugging is not working, and you can say 'start on a computer': can't find pairing window, can't connect, or the assistant started on the computer stops. */
    private val USB_FAILURES = setOf(BuiltinShellFailure.PairingWindowClosed, BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.UsbHelperStopped)

    fun view(i: SetupInputs): SetupView {
        if (unavailable(i)) return SetupView(SetupPhase.Unavailable, SetupStep.entries.associateWith { StepMark.Todo }, null, restart = i.restart, order = order(i))
        return steps(i).let { it.copy(usbFallback = usbFallback(it, i), restart = i.restart, order = order(i)) }
    }

    /** The order of the list: [SetupInputs.accessibilityFirst] is at the very front, while the others remain unchanged. */
    fun order(i: SetupInputs): List<SetupStep> =
        if (i.accessibilityFirst) listOf(SetupStep.Accessibility) + (SetupStep.entries - SetupStep.Accessibility) else SetupStep.entries

    private fun rank(step: SetupStep, i: SetupInputs): Int = order(i).indexOf(step)

    /**
     * Can this environment be set to mobile controls? If the system can't open the developer options page or wireless debugging, there's no way to start the assistant
     * (USB debugging and wireless debugging are both in developer options, and USB debugging is required when the computer boots.) The assistant is already running, getting up, or has been active before,
     * It means there are other paths, but it doesn't count.
     */
    fun unavailable(developerSettingsMissing: Boolean, wirelessMissing: Boolean, status: BuiltinShellStatus, restart: HelperRestart): Boolean =
        developerSettingsMissing && wirelessMissing && restart == HelperRestart.None &&
            status != BuiltinShellStatus.Running && status != BuiltinShellStatus.Connecting

    fun unavailable(i: SetupInputs): Boolean =
        unavailable(i.developerSettingsMissing, i.wirelessMissing, i.status, i.restart)

    /**
     * Where is the stuck timer calculated: stopped at wireless debugging step, stopped at pairing step without finding the pairing window (system has never found pairing service), or automatically connecting.
     * The first few steps require users to find them in system settings; no matter how long it takes, it is normal and does not count; If you change locations, you start over.
     */
    fun stallPoint(v: SetupView): SetupStep? = when {
        v.phase == SetupPhase.Working -> SetupStep.Connect
        v.phase != SetupPhase.Guide -> null
        v.current == SetupStep.WirelessDebugging -> SetupStep.WirelessDebugging
        v.current == SetupStep.PairingCode && !v.portFound -> SetupStep.PairingCode
        else -> null
    }

    /**
     * Should you switch to "computer boot": If the system has no wireless debugging and the user says it can't be found, only after reaching the wireless debugging step (the first two steps must be completed before starting the computer);
     * Pairing or connection failures fall into the above categories, or when the user says to open it, the assistant reads it as closed; Stopped above [[stallPoint] [STALL_MS]. Not at other times.
     */
    private fun usbFallback(v: SetupView, i: SetupInputs): Boolean {
        if (v.phase == SetupPhase.Success) return false
        val reachedWireless = v.phase == SetupPhase.Working || (v.current != null && v.current >= SetupStep.WirelessDebugging)
        return (reachedWireless && (i.wirelessMissing || i.usbAsked)) ||
            v.failure?.reason in USB_FAILURES ||
            (v.phase == SetupPhase.Failed && v.suspect?.step == SetupStep.WirelessDebugging) ||
            (stallPoint(v) != null && i.stalledMs >= STALL_MS)
    }

    private fun steps(i: SetupInputs): SetupView {
        val status = effectiveStatus(i.status, i.repair)
        if (status == BuiltinShellStatus.Running) return SetupView(SetupPhase.Success, marks(SetupStep.entries.size, i), null)
        val natural = natural(i, status)
        // Progress is based on connection during connection; When the previous step is turned off, return to that step first
        val back = i.revisit?.takeIf { it in REVISITABLE && status != BuiltinShellStatus.Connecting } ?: return natural
        val earlier = natural.phase == SetupPhase.Guide && natural.current != null && rank(natural.current, i) < rank(back, i)
        if (earlier) return natural
        // If other steps fail to check or mark as usual, the previously stalled step will be reverted to pending action
        val marks = natural.marks.mapValues { (_, m) -> if (m == StepMark.Current) StepMark.Todo else m } + (back to StepMark.Current)
        return guide(back, i).copy(marks = marks, revisiting = true)
    }

    /**
     * No look back as it was when redone. Connecting (including assistant handovers, just starting up, etc.) is based on the progress and not reverting just because the wireless debugging is off:
     * The assistant installed on the computer can enable wireless debugging for users, so users don't need to do so. The assistant that started the USB boot command stopped, and also did not proceed to wireless debugging.
     */
    private fun natural(i: SetupInputs, status: BuiltinShellStatus): SetupView {
        if (i.accessibilityFirst && (i.accessibilityConfirmationPending || blocks(SetupStep.Accessibility, i))) return guide(SetupStep.Accessibility, i)
        if (blocks(SetupStep.DeveloperOptions, i)) return guide(SetupStep.DeveloperOptions, i)
        if (blocks(SetupStep.UsbDebugging, i)) return guide(SetupStep.UsbDebugging, i)
        if (blocks(SetupStep.Accessibility, i)) return guide(SetupStep.Accessibility, i)
        if (status == BuiltinShellStatus.Connecting) return working(i)
        if (status is BuiltinShellStatus.Failed && status.reason == BuiltinShellFailure.UsbHelperStopped) {
            return SetupView(
                SetupPhase.Failed, marks(rank(SetupStep.Connect, i), i, current = SetupStep.Connect, mark = StepMark.Failed), SetupStep.Connect,
                failure = status,
            )
        }
        // If the switch cannot be read, the assistant's statement shall prevail; If the user confirms, they won't block it
        val wirelessConfirmed = SetupStep.WirelessDebugging in i.confirmed
        val wirelessOff = !wirelessConfirmed &&
            (i.wirelessDebugging == false || (i.wirelessDebugging == null && status == BuiltinShellStatus.WirelessDebuggingOff))
        if (wirelessOff) return guide(SetupStep.WirelessDebugging, i)
        // The user speaks up, but the assistant reads that it's closed and not connected: it doesn't keep spinning, points out which step it is, and gives a button to return
        if (status == BuiltinShellStatus.WirelessDebuggingOff && wirelessConfirmed && i.wirelessDebugging != true) {
            return SetupView(
                SetupPhase.Failed, marks(rank(SetupStep.Connect, i), i, current = SetupStep.Connect, mark = StepMark.Failed), SetupStep.Connect,
                suspect = SetupSuspect(SetupStep.WirelessDebugging, unreadable = i.wirelessDebugging == null),
            )
        }
        return when (status) {
            BuiltinShellStatus.Running -> error("handled above")
            BuiltinShellStatus.Connecting -> error("handled above")
            // Paired, wireless debugging enabled but status not yet updated: Implementation will automatically connect immediately, first showing "Connecting"
            BuiltinShellStatus.WirelessDebuggingOff -> working(i)
            BuiltinShellStatus.NotPaired -> guide(SetupStep.PairingCode, i)
            is BuiltinShellStatus.Failed -> {
                val step = if (status.reason.duringPairing || status.fix == BuiltinShellFix.RePair) SetupStep.PairingCode else SetupStep.Connect
                SetupView(
                    SetupPhase.Failed, marks(rank(step, i), i, current = step, mark = StepMark.Failed), step, failure = status,
                    portFound = step == SetupStep.PairingCode && i.discovery is PairingDiscovery.Found,
                    notifyIssue = notifyIssue(step, i),
                    autoRead = step == SetupStep.PairingCode && i.accessibility,
                    suspect = if (status.reason in SWITCH_RELATED) suspect(i) else null,
                )
            }
        }
    }

    private fun working(i: SetupInputs) = SetupView(SetupPhase.Working, marks(rank(SetupStep.Connect, i), i, current = SetupStep.Connect), null)

    /** If you don't do this step properly and the user doesn't confirm (accessibility can be skipped), stop at this step. */
    private fun blocks(step: SetupStep, i: SetupInputs): Boolean =
        detected(step, i) == false && step !in i.confirmed && !(step == SetupStep.Accessibility && i.accessibilitySkipped)

    /** Did you do this step correctly as read from the system settings? Cannot be read, or is null when this step is not a switch. */
    fun detected(step: SetupStep, i: SetupInputs): Boolean? = when (step) {
        SetupStep.DeveloperOptions -> i.developerOptions
        SetupStep.UsbDebugging -> i.usbDebugging
        SetupStep.Accessibility -> i.accessibility
        SetupStep.WirelessDebugging -> i.wirelessDebugging
        SetupStep.PairingCode, SetupStep.Connect -> null
    }

    /** Pairing and connection depend on developer options and wireless debugging: find the first one in order to read it off (user confirms before reaching here) or not read it. */
    private fun suspect(i: SetupInputs): SetupSuspect? = when {
        !i.developerOptions -> SetupSuspect(SetupStep.DeveloperOptions, unreadable = false)
        i.wirelessDebugging != true -> SetupSuspect(SetupStep.WirelessDebugging, unreadable = i.wirelessDebugging == null)
        else -> null
    }

    private fun guide(step: SetupStep, i: SetupInputs) = SetupView(
        SetupPhase.Guide, marks(rank(step, i), i, current = step), step,
        portFound = step == SetupStep.PairingCode && i.discovery is PairingDiscovery.Found,
        notifyIssue = notifyIssue(step, i),
        autoRead = step == SetupStep.PairingCode && i.accessibility,
        showAppInfo = step == SetupStep.Accessibility && i.restrictedSettings,
        canConfirmAccessibility = step == SetupStep.Accessibility && i.accessibilityFirst && i.accessibilityConfirmationPending && i.accessibility,
    )

    private fun notifyIssue(step: SetupStep, i: SetupInputs): PairingNotifyIssue? = when {
        step != SetupStep.PairingCode -> null
        !i.notificationsAllowed -> PairingNotifyIssue.NotificationsOff
        i.pairingChannel == PairingChannelHealth.Off -> PairingNotifyIssue.ChannelOff
        i.pairingChannel == PairingChannelHealth.Lowered -> PairingNotifyIssue.NotHeadsUp
        else -> null
    }

    /** Only use USB boot commands to start the two steps left off during the assistant. */
    private val WIRELESS_STEPS = setOf(SetupStep.WirelessDebugging, SetupStep.PairingCode)

    /** After completing the previous step [done] (skipping accessibility, wireless debugging and pairing that didn't go during USB startup, mark it as skipped), [current] is set to [mark], and the rest are to be done. */
    private fun marks(done: Int, i: SetupInputs, current: SetupStep? = null, mark: StepMark = StepMark.Current): Map<SetupStep, StepMark> =
        SetupStep.entries.associateWith { s ->
            val before = rank(s, i) < done
            when {
                before && s == SetupStep.Accessibility && !i.accessibility && s !in i.confirmed -> StepMark.Skipped
                before && s in WIRELESS_STEPS && (i.restart == HelperRestart.UsbCommand || i.restart == HelperRestart.LocalPort) -> StepMark.Skipped
                before -> StepMark.Done
                s == current -> mark
                else -> StepMark.Todo
            }
        }

    /** During "re-pairing," before pairing starts ([BuiltinShellStatus.Connecting]), whether the assistant is running or not is considered not paired. */
    fun effectiveStatus(status: BuiltinShellStatus, repair: Boolean): BuiltinShellStatus =
        if (repair && status !is BuiltinShellStatus.Connecting) BuiltinShellStatus.NotPaired else status
}
