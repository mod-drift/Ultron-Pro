package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.HelperRestart
import com.wangzan101.ultronpro.core.device.shell.PairingChannelHealth
import com.wangzan101.ultronpro.core.device.shell.ShizukuPlatformState

enum class AccessibilityState {
    Off,
    /** System settings show it on, but services are not running (this is common after the app is forcibly stopped), so you need to close it and reopen it. */
    EnabledNotRunning,
    On,
}

data class SystemStatus(
    val sdkInt: Int,
    /** Status of the built-in assistant. */
    val builtinShell: BuiltinShellStatus,
    val accessibility: AccessibilityState,
    val notificationsAllowed: Boolean,
    /** The "Need You to Handle" notification channel has been set below high priority by the user or system (no pop-up, possibly silent). */
    val attentionLowered: Boolean = false,
    /** The same applies to the "Task Result" notification channel. */
    val resultLowered: Boolean = false,
    /** "Pairing" notification channel: Enter the pairing code here. When it is turned off or set to not pop up, the guide page will say it. */
    val pairingChannel: PairingChannelHealth = PairingChannelHealth.Ready,
    /** The system's "Developer Options" was enabled. */
    val developerOptions: Boolean = false,
    /** The system's "Wireless Debugging" is enabled. */
    val wirelessDebugging: Boolean = false,
    /** The system does not have a "wireless debugging" option (it doesn't have this feature); the boot page then tells you to "boot from a computer" accordingly. */
    val wirelessDebuggingMissing: Boolean = false,
    /** If the system cannot open the "Developer Options" page: When activated together with [wirelessDebuggingMissing], this environment cannot set up mobile operations. */
    val developerSettingsMissing: Boolean = false,
    /** System "USB Debugging" is on: Wi-Fi disconnect assistant keeps running while on. */
    val usbDebugging: Boolean = true,
    /** The user has enabled "Start Mobile Assistant with Root" and can now use: Watch Dog via Su Assistant (without Wi-Fi or wireless debugging). */
    val rootStart: Boolean = false,
    /** The system might block accessibility (starting from Android 13, apps not installed from the App Store must first allow restricted settings). */
    val restrictedSettings: Boolean = false,
    /** After the assistant stops, what does it rely on to start again? When only USB boot commands are used, no wireless debugging is used anywhere, and it clearly states that the command needs to be run again. */
    val helperRestart: HelperRestart = HelperRestart.None,
    /** After booting, the user has never unlocked it once ([android.os.UserManager.isUserUnlocked] is false): accessibility services cannot be linked at this point. */
    val userLocked: Boolean = false,
    /** The installation, operation, and authorization status of Shizuku. */
    val shizuku: ShizukuPlatformState = ShizukuPlatformState.Unavailable,
    /** Whether wireless debugging is paired; Empty means continue to use [builtinShell]. */
    val wirelessPaired: Boolean? = null,
    /** At this moment, should the assistant be launched first via Shizuku? */
    val shizukuStart: Boolean = false,
)


sealed interface Problem {
    /** Phones running Android 12 or below do not have ULTRON-PRO enabled. */
    data object SystemTooOld : Problem
    /** The built-in assistant is not running (not set, wireless debugging is off, connecting, error). */
    data class PhoneHelper(val status: BuiltinShellStatus) : Problem
    /** [userLocked] When true, it is not running because it has not been unlocked after booting; [restrictedSettings] When set to true, the system may block binding. */
    data class Accessibility(val state: AccessibilityState, val userLocked: Boolean = false, val restrictedSettings: Boolean = false) : Problem
    data object NoModel : Problem
    /** It doesn't block tasks, but you can't see progress or "Need You" reminders. */
    data object NotificationsOff : Problem
    /** Notifications for "Need Your Attention" (takeover, question, confirmation) or "Task Result" have been lowered and not popped up, so they may not be visible; [attention], [[result] indicate which one it is. */
    data class AttentionLowered(val attention: Boolean, val result: Boolean) : Problem
    /** Do not block tasks: The virtual screen on Android 12 and 13 does not have an independent focus, so background operations may cause the home screen's input focus to be temporarily lost. */
    data object FocusMayLeak : Problem
}

/** Pre-mission checks; The interface prompted accordingly, blocking the quest entrance. */
object Prerequisites {
    /** The lowest version of the mobile app operation; Chat, web pages, and sandboxes do not require this capability. */
    const val MIN_SDK = 31
    /** Starting from Android 14, the virtual screen can have its own focus and no longer affects the home screen. */
    const val OWN_FOCUS_SDK = 34
    private fun isWarning(p: Problem) = p == Problem.NotificationsOff || p == Problem.FocusMayLeak || p is Problem.AttentionLowered

    data class Check(val problems: List<Problem>) {
        /** Issues blocking the mission. The system version for mobile operation, built-in assistant, and accessibility are only required when operating the mobile app. */
        val blockers: List<Problem> get() = problems.filter { !isWarning(it) && !phoneOnly(it) }
        val canStartTask: Boolean get() = blockers.isEmpty()
        /** Able to operate mobile apps. */
        val phoneReady: Boolean get() = problems.none(::phoneOnly)
        /**
         * Set the prompt at the top of the homepage: only select issues that need to be addressed before use. Notifications and Spotlight, which don't block tasks, are preferred,
         * Say it on your own line and page, but don't take the top spot.
         */
        val headline: Problem? get() = problems.firstOrNull { !isWarning(it) }
    }

    private fun phoneOnly(p: Problem) = p is Problem.SystemTooOld || p is Problem.PhoneHelper || p is Problem.Accessibility

    fun check(status: SystemStatus, hasMainModel: Boolean): Check = Check(
        buildList {
            if (status.sdkInt < MIN_SDK) add(Problem.SystemTooOld)
            // Phones below Android 12 are unavailable, as explained by SystemTooOld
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
