package com.wangzan101.ultronpro.core.selfcheck

import com.wangzan101.ultronpro.core.run.record.Redactor

/**
 * A compatibility self-check. The order of the columns is the order of running; [needs] If there is an item that is not passed (failed or skipped), then skip it, and specify which item is missing.
 * [key] is the English name in the report, [timeoutMs] is the maximum duration for this item (the total time limit for the entire self-test is also limited, see [SelfCheckRunner.TOTAL_BUDGET_MS]).
 */
enum class SelfCheck(val key: String, val timeoutMs: Long) {
    /** Model, system version, processor architecture, memory, screen, wireless debugging available, ULTRON-PRO version. */
    DEVICE("device", 5_000),
    /** Accessible and bound, notified allowed, unrestricted battery. */
    PERMISSIONS("permissions", 5_000),
    /** The built-in assistant is running, how it starts, and how long a simple call lasts for a single call. */
    HELPER("helper", 15_000),
    /** Able to build virtual screens for ULTRON-PRO; Android 14 doesn't have its own focus. */
    VIRTUAL_DISPLAY("virtual display", 10_000),
    /** Open ULTRON-PRO's self-test page on the virtual screen, then open System Settings (just look without clicking), and confirm that it is on the ULTRON-PRO screen, not the main screen. */
    APP_LAUNCH("app launch", 20_000),
    /** The control tree on the self-test page can be read and the required controls are present; Screenshots of virtual screens are not completely black or blank. */
    SCREEN_READING("screen reading", 10_000),
    /** On the self-check page, tap, type English and Chinese, scroll, and return—each item is read back and verified. */
    ACTIONS("actions", 20_000),
    /** During the dozen seconds or so when the self-test page was running, the virtual screen image kept changing, and the control tree remained readable. */
    STAYS_ALIVE("stays alive", 25_000),
    /** The tasks at the top of the main screen remain unchanged from start to finish. */
    MAIN_SCREEN("main screen", 5_000),
    /** The built-in browser opens a page of local webpage (offline offline), reads the text, clicks a button, and verifies. */
    BROWSER("browser", 15_000),
    /** Running `echo ok` and a line of Python in the sandbox (only on arm64; If the runtime environment isn't ready, it's considered partially usable, not installed immediately). */
    SANDBOX("sandbox", 20_000),
    /** How many other user files (alternate accounts, work profiles) can open the app inside; Only count, not apps, private spaces are excluded. */
    APP_COPIES("app copies", 10_000),
    ;

    /** The numbers in the report start from 1. */
    val number: Int get() = ordinal + 1

    /** A few items to pass first. */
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

    /** Passed: can be used, or partially usable. Items that depend on it continue to run. */
    val passed: Boolean get() = this == Pass || this == Partial

    /** A conclusion has already been reached (no longer changed). */
    val final: Boolean get() = this != Pending && this != Running
}

/**
 * What kind of situation does a sentence to the user describe (the interface uses localized text to capture it, not in the report). It's a common saying: reasons plus next steps you can take.
 */
enum class Advice {
    /** The system version is lower than Android 12, so mobile operation is not usable. */
    PhoneTooOld,
    /** No wireless debugging in the system: switch to booting from the computer via USB. */
    NoWirelessDebugging,
    /** In this environment, there are no developer options or wireless debugging, so you can't operate apps on your phone; Chat, web pages, files, and computing remain available as usual. */
    PhoneControlUnavailable,
    /** Barrier-free access is not open. */
    TurnOnAccessibility,
    /** Accessibility enabled but not running: turn it off and then turn it on. */
    RestartAccessibility,
    /** Notifications not allowed: Progress and "Need You" reminders are not visible. */
    AllowNotifications,
    /** Battery limits: The background may be shut down. */
    AllowBattery,
    /** The built-in assistant is not running: first complete the phone's operation settings. */
    SetUpPhoneControl,
    /** You can't build a virtual screen. */
    DisplayFailed,
    /** Assistant runs as root (uid 0): Android does not allow root to create virtual screens; you must start assistants as shell characters. */
    RootHelper,
    /** Below Android 14, virtual screens do not have their own focus, and the home screen's input focus may temporarily disappear during background operations. */
    FocusShared,
    /** The page didn't open on the ULTRON-PRO screen. */
    LaunchFailed,
    /** System settings are now on the home screen. */
    OpenedOnMainScreen,
    /** System Settings is currently in use on your home screen, so I didn't turn it on at this step. */
    SettingsInUse,
    /** Control tree unreadable or missing controls. */
    ReadFailed,
    /** The screenshot is completely black or blank. */
    BlankFrames,
    /** Tapping, typing, scrolling, or backing does not take effect. */
    ActionFailed,
    /** Back and other keys rejected by the system: The built-in assistant lacks permission to inject keys (the debug safety switch in developer options is off, #1107). The interface includes modifications according to the manufacturer. */
    KeyInjectDenied,
    /** The virtual screen screen stopped moving after a while. */
    FramesStopped,
    /** The mission at the top of the main screen has changed. */
    MainScreenChanged,
    /** No available WebView in the system. */
    NoWebView,
    /** The built-in browser didn't read or click it. */
    WebFailed,
    /** The sandbox is only available on arm64 phones. */
    SandboxUnsupported,
    /** The runtime environment is not yet ready. */
    SandboxNotPrepared,
    /** The command did not deliver the expected result. */
    SandboxFailed,
    /** This item is timed out. */
    TimedOut,
    /** This one went wrong. */
    Error,
    /** The entire self-check time has been used up. */
    OutOfTime,
    /** User canceled. */
    Cancelled,
}

/**
 * A conclusion after running the run. [detail] is a line of facts included in the report (in English, excluding personal data: do not include account, app list, user content, serial number);
 * [advice] Let the interface deliver a localized plain language; Generally empty when passing through.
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
 * Output when a command fails: The exit code alone cannot tell the reason. Only for self-checking the output of fixed commands run by itself;
 * Exception messages are still not reported (possibly with personal data), only the class name is recorded.
 * First, code according to the rules of the run record (API Key, Bearer, etc.), press the blank space into a single line, leaving only the last [MAX_TAIL] characters (errors usually appear at the end).
 */
object SelfCheckDiagnostics {
    const val MAX_TAIL = 200
    private val SPACES = Regex("\\s+")

    fun tail(text: String?, max: Int = MAX_TAIL): String? {
        val line = text?.let(Redactor::text)?.replace(SPACES, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (line.length <= max) return line
        var start = line.length - max
        // When the starting point falls between a pair of agents, move back one space without leaving a single character
        if (line[start].isLowSurrogate() && line[start - 1].isHighSurrogate()) start++
        return "…" + line.substring(start)
    }
}

/** A state at the moment: not running, running, or concluding; [blockedBy] is the item you skipped because you didn't pass. */
data class CheckResult(
    val check: SelfCheck,
    val status: CheckStatus = CheckStatus.Pending,
    val detail: String = "",
    val advice: Advice? = null,
    val blockedBy: SelfCheck? = null,
    val durationMs: Long = 0,
)

/**
 * The device facts reported under the head all come from the system's publicly available interfaces; It does not include serial numbers, account numbers, or other items that can identify people.
 * [wirelessDebugging] Whether the system has wireless debugging is inaccurate, it is null; [developerOptionsPage] Whether the developer options page can be opened in the system is unknown, but it's null.
 * [phoneControlUnavailable] means there is no way to start an assistant in this environment (same judgment as the boot page).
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
    /** System skins and versions ([com.wangzan101.ultronpro.core.device.DeviceProfile.rom]); No writing. */
    val rom: String? = null,
) {
    /** Model: If the manufacturer name is included in the model, only write the model number. */
    val modelName: String get() = com.wangzan101.ultronpro.core.device.DeviceIdentity.modelName(manufacturer, model)

    val arm64: Boolean get() = ARM64 in abis

    companion object {
        const val ARM64 = "arm64-v8a"
        /** The lowest system version for mobile operation (Android 12). */
        const val MIN_PHONE_SDK = 31
        /** Starting from Android 14, the virtual screen can have its own focus. */
        const val OWN_FOCUS_SDK = 34
    }
}

/**
 * Self-check Android capabilities. The interface implementation is in the app; Replace unit tests with fake ones.
 * Each item may be interrupted due to timeout or user cancellation, so it must be stopped promptly; If you make a mistake, you can throw directly; the running side presses 'Fail' record.
 */
interface SelfCheckPort {
    /** The first "device" fact (read-only system interface, very fast). */
    suspend fun facts(): DeviceFacts

    /** Run an item ([SelfCheck.DEVICE]; Which item is determined by [[[1]]). */
    suspend fun check(check: SelfCheck): CheckOutcome

    /** Release everything you take up during the run (virtual screen, self-check page, web tabs, assistant connections). After the run, cancellation, or error, it can all be adjusted, possibly more than once. */
    suspend fun release()
}
