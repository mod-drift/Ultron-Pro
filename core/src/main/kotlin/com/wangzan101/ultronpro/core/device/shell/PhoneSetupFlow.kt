package com.wangzan101.ultronpro.core.device.shell

/** The six steps of the guide are in the usual order; ULTRON-PRO can move the user to the front without any obstacles when setting up, see [SetupInputs.accessibilityFirst]. */
enum class SetupStep { DeveloperOptions, UsbDebugging, Accessibility, WirelessDebugging, PairingCode, Connect }

/** [Skipped]: The user skipped this step (only accessible). */
enum class StepMark { Done, Current, Todo, Failed, Skipped }

enum class SetupPhase {
    /** Wait for the user to take a certain step. */
    Guide,
    /** Pairing, connecting, starting: display progress. */
    Working,
    Success,
    /** Error: [SetupView.failure] gives the reason and fix, [SetupView.suspect] points out the most likely step to go back and redo. */
    Failed,
    /** There is no way to get an assistant in this environment (see [PhoneSetupFlow.unavailable]): explain it at the beginning and don’t give any steps that won’t work. */
    Unavailable,
}

/** The appearance of the paired notification channel: [Off] is turned off, and notifications cannot be sent; [Lowered] is adjusted by the user so that it does not pop up at the top of the screen, and the notification bar can be pulled down to fill it. */
enum class PairingChannelHealth { Ready, Lowered, Off }

/** The pairing code must be filled in the notification to notify the unprepared areas. */
enum class PairingNotifyIssue {
    /** ULTRON-PRO is not allowed to send notifications (permission or notification switch of the entire App). */
    NotificationsOff,
    /** The "twinning" type of notice was turned off. */
    ChannelOff,
    /** The " pairing" notice will not pop up: no stop, just a reminder. */
    NotHeadsUp,
}

/**
 * Inputs to the guide page: Switches, user-specific confirmations and the status of the assistant read in the system settings.
 * The switch that you read is used to tick and to give tips, not to stop: some phones can't or can't read, and the user says, "I have opened it, and next steps are taken."
 * If [wirelessDebugging] is null, it means that the mobile phone cannot read this switch (do not write the setting item according to the original version): do not block it, it will be regarded as open and go down.
 * [confirmed] refers to the steps that the user said have been completed; [revisit] refers to the user who clicked on a previous step in the list and wants to go back and redo it.
 * [repair] is the user who set the page point to "rematch": even if it is running, go back to the pairing step until the new pair begins.
 * When [usbDebugging] is turned on, the assistant will not stop when Wi-Fi is disconnected or wireless debugging is turned off by the system.
 * [accessibility] is an accessible service for ULTRON-PRO that operates: it reads the pairing code when pairing; users can skip ([accessibilitySkipped]) and return to fill in the notification.
 * [accessibilityFirst]: This mobile phone is capable of setting up the user point system (opener options, open pair windows) and moving accessibility to the first step;
 * Otherwise, follow the order of developer options, USB debugging, and accessibility as before. It is recommended to skip accessibility.
 * [accessibilityConfirmationPending] is only useful when [accessibilityFirst]: accessibility is turned on and the user needs to return to ULTRON-PRO to confirm. After confirmation, ULTRON-PRO clicks.
 * [restrictedSettings] means that the system may prevent accessibility from being opened (apps that are not installed from the App Store must first allow restricted settings in the app information).
 * [notificationsAllowed], [pairingChannel] determine whether the pairing code can be filled in the notification.
 * The following three decisions are made to "start the computer instead" (see [SetupView.usbFallback]):
 * [wirelessMissing] means there is no wireless debugging item in the system at all (this setting is always written when the original version is turned on. If it cannot be read, it means the system does not have this function);
 * [stalledMs] means there has been no progress in wireless debugging, pairing (pairing window has not been found yet), and automatic connection (see [PhoneSetupFlow.stallPoint]);
 * [usbAsked] is a user that has requested "No wireless debugging found?" or a card has appeared (no return after appearance, so that it may not be available for a while).
 * [restart] is what the assistant relies on to get back up after it stops (see [HelperRestart]): if only the USB startup command is used, the two steps of wireless debugging and pairing are recorded as skipped.
 * When the assistant stops, it will stop at the connection step and say it has stopped, give a command, and will not return to the wireless debugging step.
 * [developerSettingsMissing] is a system that cannot open the "Developer Options" page (jumping past Intent without a page connection): when set up with [wirelessMissing], it is a new system that is not available to the user
 * Users cannot enable either USB debugging or wireless debugging, see [PhoneSetupFlow.unavailable].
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

/** The most likely reason when pairing or connection is unsuccessful: [step] Reading in this step is turned off; [unreadable] means the phone cannot read it at all. */
data class SetupSuspect(val step: SetupStep, val unreadable: Boolean)

data class SetupView(
    val phase: SetupPhase,
    val marks: Map<SetupStep, StepMark>,
    /** The step to be done at this moment (Guide and Failed); null when Working/Success. */
    val current: SetupStep?,
    val failure: BuiltinShellStatus.Failed? = null,
    /** The pairing window has been found: prompt the user to fill in the code in the notification. */
    val portFound: Boolean = false,
    /** Notify the problem when stopping at the pairing step; when [needsNotifications] is true, it must be fixed before filling in the code in the notification. */
    val notifyIssue: PairingNotifyIssue? = null,
    /** Open without hindrance during the first step of pairing: ULTRON-PRO reads the pairing code by itself, no need to fill it in the notification. */
    val autoRead: Boolean = false,
    /** The portal "To apply information to allow restricted settings" is given when you are able to access. */
    val showAppInfo: Boolean = false,
    /** When it fails, you are most likely to go back and redo the previous step, and the interface will give you a go back button. */
    val suspect: SetupSuspect? = null,
    /** This step is now being repeated by the user point: the interface is "back to the original step." */
    val revisiting: Boolean = false,
    /** This is the first step in the process of "Culturing a Computer" card: Wireless debugging is mostly not working or is stuck. */
    val usbFallback: Boolean = false,
    /** The assistant stopped and then went up (show [SetupInputs.restart]): The alarm on the successful page, the "Cultual Start" card, and how to look at it. */
    val restart: HelperRestart = HelperRestart.None,
    val canConfirmAccessibility: Boolean = false,
    /** For the order of each step in the list, see [PhoneSetupFlow.order]. */
    val order: List<SetupStep> = SetupStep.entries,
) {
    /** Notify cannot be sent (not allowed, or "match" notices are closed): the pairing is to be filled in the notice and fixed. */
    val needsNotifications: Boolean
        get() = notifyIssue == PairingNotifyIssue.NotificationsOff || notifyIssue == PairingNotifyIssue.ChannelOff
}

/**
 * The state machine of the boot page: every input change (system setting switch, user confirmation, assistant status, progress of finding the pairing window) is recalculated, and no intermediate state is saved.
 * Only look at the assistant for success: once connected, it will be set up, regardless of what was read previously. If the previous steps read that it is done, it will automatically check; if it reads that it is not done, and the user has not confirmed it, it will stop at that step.
 * But the user can always order "I've opened it, I'm next" and go down, so it won't get stuck in any way.
 * After reading that the switch is turned off and it is not confirmed, no matter what the assistant did before, it will return to that step.
 */
object PhoneSetupFlow {
    /** Several types of pairing and connection may fail because the front switch is not turned on (the pairing code is incorrect, indicating that the pairing window is open, so it does not count). */
    private val SWITCH_RELATED = setOf(BuiltinShellFailure.PairingWindowClosed, BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.Unknown)

    /** Several steps that the user can click back to redo: the automatic connection step has nothing for the user to do. */
    val REVISITABLE: Set<SetupStep> = SetupStep.entries.toSet() - SetupStep.Connect

    /** There are steps for "I've opened up, I'm going to go next": the system switch is read. */
    val CONFIRMABLE: Set<SetupStep> = setOf(SetupStep.DeveloperOptions, SetupStep.UsbDebugging, SetupStep.WirelessDebugging)

    /** The last time we saw the new computer, we were able to get a computer to start. */
    const val STALL_MS = 45_000L

    /** These types of failures suggest that the wireless debugging of the road is not working, and that "to switch to computer start-up": no matching window, no connection, no computer-booming assistant stopped. */
    private val USB_FAILURES = setOf(BuiltinShellFailure.PairingWindowClosed, BuiltinShellFailure.ConnectFailed, BuiltinShellFailure.UsbHelperStopped)

    fun view(i: SetupInputs): SetupView {
        if (unavailable(i)) return SetupView(SetupPhase.Unavailable, SetupStep.entries.associateWith { StepMark.Todo }, null, restart = i.restart, order = order(i))
        return steps(i).let { it.copy(usbFallback = usbFallback(it, i), restart = i.restart, order = order(i)) }
    }

    /** The order of the list: [SetupInputs.accessibilityFirst] When accessibility is at the front, the rest are as usual. */
    fun order(i: SetupInputs): List<SetupStep> =
        if (i.accessibilityFirst) listOf(SetupStep.Accessibility) + (SetupStep.entries - SetupStep.Accessibility) else SetupStep.entries

    private fun rank(step: SetupStep, i: SetupInputs): Int = order(i).indexOf(step)

    /**
     * Is it possible to set up mobile phone operation in this environment: The developer options page cannot be opened in the system, and there is no wireless debugging item, so there is no way to activate the assistant.
     * (USB debugging and wireless debugging are both in the developer options, and USB debugging is also required when starting the computer). The assistant is already running, is getting up, or has been up before,
     * If there is another way, it does not count.
     */
    fun unavailable(developerSettingsMissing: Boolean, wirelessMissing: Boolean, status: BuiltinShellStatus, restart: HelperRestart): Boolean =
        developerSettingsMissing && wirelessMissing && restart == HelperRestart.None &&
            status != BuiltinShellStatus.Running && status != BuiltinShellStatus.Connecting

    fun unavailable(i: SetupInputs): Boolean =
        unavailable(i.developerSettingsMissing, i.wirelessMissing, i.status, i.restart)

    /**
     * Where does the stuck timing count: stopped at the wireless debugging step, stopped at the pairing step but has not found the pairing window (the system has no pairing service), and is automatically connecting.
     * The first steps require the user to look in the system setting itself, as long as it takes; change the location and start at the beginning.
     */
    fun stallPoint(v: SetupView): SetupStep? = when {
        v.phase == SetupPhase.Working -> SetupStep.Connect
        v.phase != SetupPhase.Guide -> null
        v.current == SetupStep.WirelessDebugging -> SetupStep.WirelessDebugging
        v.current == SetupStep.PairingCode && !v.portFound -> SetupStep.PairingCode
        else -> null
    }

    /**
     * Whether to "go to a computer": the system is not debugged, the user says it is not available, but only after the move to debug it (the computer is also two steps ahead);
     * Pairing and connection failed in the above categories, or the user said it was on, but the assistant read it was off; it stopped at [stallPoint] and above [STALL_MS]. Not at other times.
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
        // Checking progress when connected; back when read to the front when the off
        val back = i.revisit?.takeIf { it in REVISITABLE && status != BuiltinShellStatus.Connecting } ?: return natural
        val earlier = natural.phase == SetupPhase.Guide && natural.current != null && rank(natural.current, i) < rank(back, i)
        if (earlier) return natural
        // The other steps were the same or failed. The other steps were set back
        val marks = natural.marks.mapValues { (_, m) -> if (m == StepMark.Current) StepMark.Todo else m } + (back to StepMark.Current)
        return guide(back, i).copy(marks = marks, revisiting = true)
    }

    /**
     * There is no going back and redoing what it looked like. Connecting (including handovers such as when the assistant changes hands, just getting up, etc.) is based on the progress. Do not go back to that step just because you read that wireless debugging is turned off:
     * When the computer assistant can turn on wireless debugging for the user, the user does not need to turn it on. The assistant started by the USB boot command stopped, and it also did not boot to wireless debugging.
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
        // If you cannot read the switch, use the assistant 's statement; user confirmed no stop
        val wirelessConfirmed = SetupStep.WirelessDebugging in i.confirmed
        val wirelessOff = !wirelessConfirmed &&
            (i.wirelessDebugging == false || (i.wirelessDebugging == null && status == BuiltinShellStatus.WirelessDebuggingOff))
        if (wirelessOff) return guide(SetupStep.WirelessDebugging, i)
        // Users say it's open, and the assistant reads it off, and it doesn't go on: not round, pointing out which step and giving back the button
        if (status == BuiltinShellStatus.WirelessDebuggingOff && wirelessConfirmed && i.wirelessDebugging != true) {
            return SetupView(
                SetupPhase.Failed, marks(rank(SetupStep.Connect, i), i, current = SetupStep.Connect, mark = StepMark.Failed), SetupStep.Connect,
                suspect = SetupSuspect(SetupStep.WirelessDebugging, unreadable = i.wirelessDebugging == null),
            )
        }
        return when (status) {
            BuiltinShellStatus.Running -> error("handled above")
            BuiltinShellStatus.Connecting -> error("handled above")
            // Matching, wireless debugging, still in place: automatic connection immediately on the move, first showing "in the process of connecting"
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

    /** After reading this step, it was not done well and the user did not confirm it (it can be skipped if it is accessible): Stop at this step. */
    private fun blocks(step: SetupStep, i: SetupInputs): Boolean =
        detected(step, i) == false && step !in i.confirmed && !(step == SetupStep.Accessibility && i.accessibilitySkipped)

    /** The step read from the system settings has not been done well; it is null when it cannot be read or this step is not a switch. */
    fun detected(step: SetupStep, i: SetupInputs): Boolean? = when (step) {
        SetupStep.DeveloperOptions -> i.developerOptions
        SetupStep.UsbDebugging -> i.usbDebugging
        SetupStep.Accessibility -> i.accessibility
        SetupStep.WirelessDebugging -> i.wirelessDebugging
        SetupStep.PairingCode, SetupStep.Connect -> null
    }

    /** Pairing and connection depend on developer options and wireless debugging: find the first one in order that is read and closed (the user only comes here after confirmation) or cannot be read. */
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

    /** Only two steps that were not taken when starting the assistant using the USB boot command. */
    private val WIRELESS_STEPS = setOf(SetupStep.WirelessDebugging, SetupStep.PairingCode)

    /** Front [done] Step it out.(♪ Jumping barrier-free, ♪USB The undisable debugging and pairing recorded as skipping at startup),[current] This is the first step. [mark],The rest is to be done. */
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

    /** When "re-matching" is done, the assistant was not paired before he was running. */
    fun effectiveStatus(status: BuiltinShellStatus, repair: Boolean): BuiltinShellStatus =
        if (repair && status !is BuiltinShellStatus.Connecting) BuiltinShellStatus.NotPaired else status
}
