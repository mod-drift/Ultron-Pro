package com.wangzan101.ultronpro.core.selfcheck

import com.wangzan101.ultronpro.core.run.record.Redactor

/**
 * An item of compatibility self-check. The order of the columns is the order of running; if there is an item in [needs] that has not been passed (failed or skipped), skip this item and indicate which item is missing.
 * [key] is the English name in the report, [timeoutMs] is the maximum running time for this item (there is also a total time limit for the entire self-check, see [SelfCheckRunner.TOTAL_BUDGET_MS]).
 */
enum class SelfCheck(val key: String, val timeoutMs: Long) {
    /** Model, system version, processor architecture, memory, screen, whether there is wireless debugging, and ULTRON-PRO version. */
    DEVICE("device", 5_000),
    /** Accessibility on and bound, notifications allowed, battery unlimited. */
    PERMISSIONS("permissions", 5_000),
    /** The built-in assistant is running, how it gets started, and how long it takes for a simple call to go back and forth. */
    HELPER("helper", 15_000),
    /** Can create a virtual screen for ULTRON-PRO; starting from Android 14 it does not have its own focus. */
    VIRTUAL_DISPLAY("virtual display", 10_000),
    /** Opens the KK0KT self-check page on the virtual screen, opens the system settings (not looking at points only) and confirms that the KK1KT screen is on and not on the main screen. */
    APP_LAUNCH("app launch", 20_000),
    /** The control tree of the self-test page can be read and all the required controls are there; the screenshot of the virtual screen is not black or empty. */
    SCREEN_READING("screen reading", 10_000),
    /** Click on the self-test page, type in English and Chinese, scroll, return, and read back and check everything. */
    ACTIONS("actions", 20_000),
    /** During the ten seconds that the self-test page has been moving, the virtual screen has been changing and the control tree has been readable. */
    STAYS_ALIVE("stays alive", 25_000),
    /** The task at the top of the home screen remains unchanged from beginning to end. */
    MAIN_SCREEN("main screen", 5_000),
    /** The built-in browser opens a local web page (not connected to the Internet), reads the text, clicks the button and then checks. */
    BROWSER("browser", 15_000),
    /** Run `echo ok` and one line of Python in the sandbox (only on arm64; the running environment is not ready and is partially available, so it is not installed now). */
    SANDBOX("sandbox", 20_000),
    /** How many copies of another user (avatar, work profile) can open the App inside? Only counting, not App, private space does not count. */
    APP_COPIES("app copies", 10_000),
    ;

    /** The number in the report, starting from 1. */
    val number: Int get() = ordinal + 1

    /** A few things to go through first. */
    val needs: List<SelfCheck>
        get() = when (this) {
            DEVICE, PERMISSIONS, BROWSER, SANDBOX -> emptyList()
            HELPER -> listOf(DEVICE)
            VIRTUAL_DISPLAY -> listOf(HELPER)
            APP_LAUNCH -> listOf(PERMISSIONS, VIRTUAL_DISPLAY)
            SCREEN_READING -> listOf(APP_LAUNCH)
            ACTIONS -> listOf(SCREEN_READING)
            STAYS_ALIVE -> listOf(SCREEN_READING)
            MAIN_SCREEN -> listOf(VIRTUAL_DISPLAY)
            APP_COPIES -> listOf(HELPER)
        }
}

enum class CheckStatus {
    Pending, Running, Pass, Partial, Fail, Skipped;

    /** Passed: can be used, or partially can be used. Items that depend on it run as expected. */
    val passed: Boolean get() = this == Pass || this == Partial

    /** The conclusion has been reached (no longer changes). */
    val final: Boolean get() = this != Pending && this != Running
}

/**
 * What kind of situation is the sentence given to the user (the interface takes the localized text according to it, and does not write it in the report). They are all general terms: the reason plus the next step that can be done.
 */
enum class Advice {
    /** The system version is lower than Android 12, so mobile operation cannot be used. */
    PhoneTooOld,
    /** There is no wireless debugging in the system: use the computer to boot via USB instead. */
    NoWirelessDebugging,
    /** In this environment, there are no developer options and wireless debugging, and the apps on the phone cannot be operated; chat, web pages, files, and calculations are still available. */
    PhoneControlUnavailable,
    /** Accessibility is not enabled. */
    TurnOnAccessibility,
    /** Accessibility is on but not running: turn it off and on again. */
    RestartAccessibility,
    /** The announcement was not allowed: no progress and no "you need" reminder. */
    AllowNotifications,
    /** Battery limited: The background may be stopped. */
    AllowBattery,
    /** The built-in assistant is not running: Complete the settings for mobile phone operations first. */
    SetUpPhoneControl,
    /** Unable to create a virtual screen. */
    DisplayFailed,
    /** The assistant runs as root (uid 0): Android does not allow root to create a virtual screen, so the assistant must be started as a shell. */
    RootHelper,
    /** The virtual screens below Android 14 do not have their own focus, and the input focus of the main screen may be temporarily lost during background operations. */
    FocusShared,
    /** The page does not open on the ULTRON-PRO screen. */
    LaunchFailed,
    /** System settings are opened on the home screen. */
    OpenedOnMainScreen,
    /** The system settings are being used on your home screen, so there is no need to open it at this step. */
    SettingsInUse,
    /** The control tree cannot read or is missing controls. */
    ReadFailed,
    /** The screenshot is black or empty. */
    BlankFrames,
    /** Clicking, typing, scrolling or returning has no effect. */
    ActionFailed,
    /** The return and other keys are rejected by the system: the built-in assistant lacks the permission to inject keystrokes (the debugging security switch in the developer options is turned off, #1107). The interface is attached with modifications according to the manufacturer. */
    KeyInjectDenied,
    /** The virtual screen image will stop moving after a while. */
    FramesStopped,
    /** The task at the top of the home screen has changed. */
    MainScreenChanged,
    /** There is no WebView available in the system. */
    NoWebView,
    /** The built-in browser did not read or click. */
    WebFailed,
    /** The sandbox is only available on arm64 phones. */
    SandboxUnsupported,
    /** The running environment is not ready yet. */
    SandboxNotPrepared,
    /** The command did not produce the expected results. */
    SandboxFailed,
    /** This item has timed out. */
    TimedOut,
    /** This item is wrong. */
    Error,
    /** The time for the entire self-test has run out. */
    OutOfTime,
    /** The user canceled. */
    Cancelled,
}

/**
 * A running conclusion. [detail] is a line of facts written into the report (English, does not include personal data: do not include account number, App list, user content, serial number);
 * [advice] Let the interface give a localized vernacular; it is usually empty when passed.
 */
data class CheckOutcome(val status: CheckStatus, val detail: String, val advice: Advice? = null) {
    companion object {
        fun pass(detail: String) = CheckOutcome(CheckStatus.Pass, detail)
        fun partial(detail: String, advice: Advice) = CheckOutcome(CheckStatus.Partial, detail, advice)
        fun fail(detail: String, advice: Advice) = CheckOutcome(CheckStatus.Fail, detail, advice)
        fun skipped(detail: String, advice: Advice? = null) = CheckOutcome(CheckStatus.Skipped, detail, advice)
    }
}

/**
 * Output when the command fails: the exit code alone cannot tell the reason. It is only used for self-testing the output of fixed commands that you run;
 * Abnormal messages are still not reported (may contain personal data), only the class name is recorded.
 * First code according to the rules of running records (API Key, Bearer, etc.), press the blanks into one line, leaving only at most [MAX_TAIL] characters at the end (error reporting is usually at the end).
 */
object SelfCheckDiagnostics {
    const val MAX_TAIL = 200
    private val SPACES = Regex("\\s+")

    fun tail(text: String?, max: Int = MAX_TAIL): String? {
        val line = text?.let(Redactor::text)?.replace(SPACES, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (line.length <= max) return line
        var start = line.length - max
        // Move one box back when the starting point is between the agents, without half a character
        if (line[start].isLowSurrogate() && line[start - 1].isHighSurrogate()) start++
        return "…" + line.substring(start)
    }
}

/** The status of an item at the moment: not yet running, running, or conclusion; [blockedBy] is the item that was skipped because it has not been passed. */
data class CheckResult(
    val check: SelfCheck,
    val status: CheckStatus = CheckStatus.Pending,
    val detail: String = "",
    val advice: Advice? = null,
    val blockedBy: SelfCheck? = null,
    val durationMs: Long = 0,
)

/**
 * The equipment that is reported to be the subject of the system ' s open interfaces does not contain serial numbers, accounts, etc., which identify persons.
 * [wirelessDebugging] Whether there is wireless debugging in the system, it cannot be read as null; [developerOptionsPage] Whether the developer options page can be opened in the system, it is null if it is not known.
 * [phoneControlUnavailable] means that there is no way to activate the assistant in this environment (the same judgment as the boot page).
 */
data class DeviceFacts(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    val abis: List<String>,
    val ramBytes: Long,
    val screenWidth: Int,
    val screenHeight: Int,
    val wirelessDebugging: Boolean?,
    val appVersion: String,
    val appBuild: String,
    val developerOptionsPage: Boolean? = null,
    val phoneControlUnavailable: Boolean = false,
    /** System skin and version ([com.wangzan101.ultronpro.core.device.DeviceProfile.rom]); I won’t write it if I don’t give it. */
    val rom: String? = null,
) {
    /** Model: Only write the model number when the manufacturer name is included in the model number. */
    val modelName: String get() = com.wangzan101.ultronpro.core.device.DeviceIdentity.modelName(manufacturer, model)

    val arm64: Boolean get() = ARM64 in abis

    companion object {
        const val ARM64 = "arm64-v8a"
        /** The minimum system version for mobile phone operation (Android 12). */
        const val MIN_PHONE_SDK = 31
        /** Starting from Android 14, the virtual screen can have its own focus. */
        const val OWN_FOCUS_SDK = 34
    }
}

/**
 * Android capabilities required for self-testing. The implementation of the interface is in the app; the unit test is replaced with a fake one.
 * Each item may be interrupted due to timeout or user cancellation, so you must be able to stop it in time; if you make an error, you can throw it directly, and press failure on the other side of the run.
 */
interface SelfCheckPort {
    /** The first "device" fact (read-only interface, very soon). */
    suspend fun facts(): DeviceFacts

    /** Run one item (other than [SelfCheck.DEVICE]; that item is determined by [facts]). */
    suspend fun check(check: SelfCheck): CheckOutcome

    /** Let go of everything occupied during the run (virtual screen, self-test page, web page tags, assistant connection). It will be adjusted after running, canceling, or making an error. It may be adjusted more than once. */
    suspend fun release()
}
