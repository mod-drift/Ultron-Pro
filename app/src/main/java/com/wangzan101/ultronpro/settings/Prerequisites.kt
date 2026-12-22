package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.HelperRestart
import com.wangzan101.ultronpro.core.device.shell.PairingChannelHealth
import com.wangzan101.ultronpro.core.device.shell.ShizukuPlatformState

enum class AccessibilityState {
    Off,
    /** The service is turned on in the system settings, but the service is not running (common after the App is forcibly stopped). It needs to be turned off and on again. */
    EnabledNotRunning,
    On,
}

data class SystemStatus(
    val sdkInt: Int,
    /** The status of the built-in helper. */
    val builtinShell: BuiltinShellStatus,
    val accessibility: AccessibilityState,
    val notificationsAllowed: Boolean,
    /** The "needs you to handle" notification channel has been transferred to a higher priority (no pops up, no noises) by the user or system. */
    val attentionLowered: Boolean = false,
    /** The news channel "The results of the mission" is the same. */
    val resultLowered: Boolean = false,
    /** "Pairy" notification channel: The pairing code is filled here, and the guide page is closed or not to pop up. */
    val pairingChannel: PairingChannelHealth = PairingChannelHealth.Ready,
    /** The system "developer options" is on. */
    val developerOptions: Boolean = false,
    /** The system is on. */
    val wirelessDebugging: Boolean = false,
    /** There is no "wire debug" in the system (without this function): the guide page is used to "re-start with a computer." */
    val wirelessDebuggingMissing: Boolean = false,
    /** The system cannot open the Developer Options page: When set up with [wirelessDebuggingMissing], this environment cannot set up mobile phones. */
    val developerSettingsMissing: Boolean = false,
    /** The system "USB debugging" is on: the Wi-Fi cut-off assistant is also on the way. */
    val usbDebugging: Boolean = true,
    /** Users have opened the "root Start Cellular Assistant" and can use it right now: Watchdog Dogs are using su Starter (not Wi-Fi and Wireless debugging) */
    val rootStart: Boolean = false,
    /** The system may prevent accessibility from opening (starting from Android 13, apps that are not installed from the App Store must first allow restricted settings). */
    val restrictedSettings: Boolean = false,
    /** What to rely on to get up again after the assistant is stopped: only the USB boot command is used, and wireless debugging is not booted anywhere. Please make it clear that you want to run the command again. */
    val helperRestart: HelperRestart = HelperRestart.None,
    /** The user has not unlocked it once after booting ([android.os.UserManager.isUserUnlocked] is false): the accessibility service cannot be bound at this time. */
    val userLocked: Boolean = false,
    /** The installation, running and authorization status of Shizuku. */
    val shizuku: ShizukuPlatformState = ShizukuPlatformState.Unavailable,
    /** Whether wireless debugging has been paired; if empty, it means [builtinShell] will be used. */
    val wirelessPaired: Boolean? = null,
    /** Whether to give priority to starting the assistant via Shizuku at this moment. */
    val shizukuStart: Boolean = false,
)


sealed interface Problem {
    /** Android 12 and below does not enable ULTRON-PRO’s mobile phone operation capabilities. */
    data object SystemTooOld : Problem
    /** The built-in assistant is not running (no settings, wireless debugging is off, connecting, error). */
    data class PhoneHelper(val status: BuiltinShellStatus) : Problem
    /** When [userLocked] is true, it is not running because it has not been unlocked after booting; when [restrictedSettings] is true, the system may prevent binding. */
    data class Accessibility(val state: AccessibilityState, val userLocked: Boolean = false, val restrictedSettings: Boolean = false) : Problem
    data object NoModel : Problem
    /** I don't want to get in the way of the mission, but I can't see the progress and the "need you" warning. */
    data object NotificationsOff : Problem
    /** The "you need to handle" (take over, ask questions, confirm) or "mission results" were lowered, not pop up, and may not be seen; [attention], [result] indicates which. */
    data class AttentionLowered(val attention: Boolean, val result: Boolean) : Problem
    /** Do not block tasks: The virtual screen of Android 12 and 13 does not have independent focus, and background operations may cause the input focus of the main screen to be temporarily lost. */
    data object FocusMayLeak : Problem
}

/** Check before starting the task; the interface prompts accordingly and the task entrance is blocked accordingly. */
object Prerequisites {
    /** Minimum version for mobile app operation; chat, web, and sandbox do not require this capability. */
    const val MIN_SDK = 31
    /** Starting from Android 14, the virtual screen can have its own focus and no longer affects the main screen. */
    const val OWN_FOCUS_SDK = 34
    private fun isWarning(p: Problem) = p == Problem.NotificationsOff || p == Problem.FocusMayLeak || p is Problem.AttentionLowered

    data class Check(val problems: List<Problem>) {
        /** Problem blocking tasks. The system version, built-in assistant, and accessibility that the mobile phone operates are only required when operating the mobile app. */
        val blockers: List<Problem> get() = problems.filter { !isWarning(it) && !phoneOnly(it) }
        val canStartTask: Boolean get() = blockers.isEmpty()
        /** Can operate mobile apps. */
        val phoneReady: Boolean get() = problems.none(::phoneOnly)
        /**
         * Set the prompt at the top of the homepage: only select issues that need to be dealt with before they can be used. Reminders such as notifications and focus that do not block tasks are preferences.
         * Say it on its own line and page, not at the top.
         */
        val headline: Problem? get() = problems.firstOrNull { !isWarning(it) }
    }

    private fun phoneOnly(p: Problem) = p is Problem.SystemTooOld || p is Problem.PhoneHelper || p is Problem.Accessibility

    fun check(status: SystemStatus, hasMainModel: Boolean): Check = Check(
        buildList {
            if (status.sdkInt < MIN_SDK) add(Problem.SystemTooOld)
            // Anjo 12 not available, explained by SystemTooOld
            if (status.sdkInt >= MIN_SDK && status.builtinShell != BuiltinShellStatus.Running) {
                add(Problem.PhoneHelper(status.builtinShell))
            }
            if (status.sdkInt >= MIN_SDK && status.accessibility != AccessibilityState.On) {
                add(Problem.Accessibility(status.accessibility, status.userLocked, status.restrictedSettings))
            }
            if (!hasMainModel) add(Problem.NoModel)
            if (!status.notificationsAllowed) add(Problem.NotificationsOff)
            else if (status.attentionLowered || status.resultLowered) add(Problem.AttentionLowered(status.attentionLowered, status.resultLowered))
            if (status.sdkInt in MIN_SDK until OWN_FOCUS_SDK) add(Problem.FocusMayLeak)
        },
    )
}
