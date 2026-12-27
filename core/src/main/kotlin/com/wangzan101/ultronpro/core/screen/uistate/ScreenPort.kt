package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.screen.visual.FrameGrid
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val DOUBLE_TAP_UNSUPPORTED = "double_tap_unsupported"

const val LONG_PRESS_UNSUPPORTED = "long_press_unsupported"

/** The interval between two taps: only if it's short enough will it be recognized as a double tap (Android double-click time limit is 300 milliseconds). */
const val DOUBLE_TAP_GAP_MS = 120L

/** Default duration of the swipe gesture. */
const val DEFAULT_SWIPE_MS = 400L

/** The conversion with tap is inverse: n = round(p*999/(size-1)), sandwiched between 0–999. */
fun normalize(p: Int, size: Int): Int {
    if (size <= 1) return 0
    return min(999, max(0, (p * 999.0 / (size - 1)).roundToInt()))
}

/**
 * An element on the screen. ref is like "@e3"; center is the pixel (used internally on the port, replaced with 0–999 before handing over to the model); bounds are [l,t,r,b], normalized to 0–999.
 * [hint]: The input box displays the prompt/prefix (name is it), not the content already entered.
 * [focused]: Input focus (Enter, space applied to it).
 * [secret]: Password box.
 * [placeholder]: the input box's own prompt (it remains after typing, unrelated to the [name] displayed at this moment); Not null.
 * [searchField]: The control is a search box according to its own meaning (for web pages, type=search, role=searchbox, and the Enter key is marked as search; Android search box controls).
 * [states]: The control is currently in the real state (in [UiStates], the name is: selected, checked, expanded, pressed, disabled); When judging action effects, you can see it with just a toggle of the switch.
 * [href]: The target of the webpage link (only paths from the same source as the current page, starting with /); Phones and those not linked are null.
 */
data class UiElement(
    val ref: String,
    val role: String,
    val name: String,
    val centerX: Int,
    val centerY: Int,
    val bounds: List<Int>,
    val resourceId: String?,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val hint: Boolean = false,
    val focused: Boolean = false,
    /** On a webpage, the shortcut keys declared for this control (aria-keyshortcuts, accesskey replaced with Alt+) are written the same way as the key in web_interact. */
    val keyShortcuts: List<String> = emptyList(),
    val secret: Boolean = false,
    val placeholder: String? = null,
    val searchField: Boolean = false,
    val states: Set<String> = emptySet(),
    val href: String? = null,
    /** Can only be long-pressed (the menu bar opens after holding): can serve as a long-press target, but often no response when tapped, so it doesn't count as [clickable]. */
    val longClickable: Boolean = false,
) {
    /** Unnamed and non-interactive nodes have no information about the model. */
    val meaningful: Boolean get() = name.isNotBlank() || clickable || editable || scrollable
}

/** The name of the control state, shared between mobile and web pages. */
object UiStates {
    const val CHECKED = "checked"
    const val SELECTED = "selected"
    const val EXPANDED = "expanded"
    const val PRESSED = "pressed"
    const val DISABLED = "disabled"
    val ALL = setOf(CHECKED, SELECTED, EXPANDED, PRESSED, DISABLED)
}

/**
 * [changedDuringRead]: The interface before and after reading this list is inconsistent (the page moves on its own), so the list may not match the screen.
 * [protected]: There is clear evidence that the current page is protected by system anti-screenshot and cannot be viewed.
 * [captureError]: The screen cannot be used as current content, but there is no basis to assert it is screenshot-proof; The value is a generic error code.
 * At this point, the readable barrier-free elements can still be used, and black frames or old frames cannot be handed over to the visual model.
 * [hasWindow]: There is an App window on the screen (whether the root node can read or not counts); A true blank screen is only when false and no elements exist.
 * [web]: Page information when reading the webpage; The phone is empty when reading the screen.
 * [unreadableApp]: Cannot read window content (security window, startup screen, displayed elsewhere), but when the port knows which frontend app is by the focus window or the topmost task,
 * Its package name; Null when readable or unknown. When it is present, "no element" does not mean "no app opened."
 */
data class ScreenSnapshot(
    val snapshotId: String,
    val packageName: String?,
    val elements: List<UiElement>,
    val width: Int,
    val height: Int,
    val changedDuringRead: Boolean = false,
    val protected: Boolean = false,
    val hasWindow: Boolean = true,
    val web: WebInfo? = null,
    val unreadableApp: String? = null,
    /** Complete visibility levels of mobile accessibility windows; Web pages and test ports may not be provided. */
    val windows: List<UiWindowTree> = emptyList(),
    /** After the previous action, the app opens on the user's home screen and reads the app just moved back to this screen (see [OpenedElsewhere]); Not null. */
    val opened: OpenedElsewhere? = null,
    /** The screen is unavailable but not verified as anti-screenshot; See the explanation above [captureError]. */
    val captureError: String? = null,
)

/**
 * The action opens an app outside the ULTRON-PRO screen and onto the user's home screen (the app is not opened from the page itself on the ULTRON-PRO screen; the system places it on the home screen).
 * [packageName] The app (the package where the system asks which window to open when asked which one is opened), [app] its display name.
 * [pulledBack]: Moved to the ULTRON-PRO screen, at the top; When set to false, it remains untouched on the user's home screen (the app the user is currently using, or the system is asking for it).
 * [inProfile]: When this app installed two copies (alternate account and work profile), which one was opened? [MAIN_PROFILE] the original one, [[OTHER_PROFILE] the other; Only one copy is loaded or not clearly null.
 * [picker]: The window that opens is asking "Which one to open with?" (two copies of the same app, multiple apps can be opened, etc.). It never moves: leaving it to users to choose on their own screen,
 * Choose to stop the task before and wait; [app] is the name of the app you asked about (when recognized).
 * [closed]: The user has closed that question and nothing has been opened. [byUser]: The selected app must be handled by the user themselves. After finishing on their own screen, the user clicks to continue.
 * [needsUser]: Pop-ups appear on the main screen asking users to handle them manually (login verification, account confirmation, payment confirmation, etc.), leaving them on the screen to tap them.
 */
data class OpenedElsewhere(
    val packageName: String, val app: String?, val pulledBack: Boolean, val inProfile: String? = null, val picker: Boolean = false,
    val closed: Boolean = false, val byUser: Boolean = false, val needsUser: Boolean = false,
) {
    /** At this moment, it is still on the user's home screen (either the user is using it or the system is asking for it). */
    val onUserScreen: Boolean get() = !pulledBack && !closed && !byUser

    fun toJson(): JsonObject = buildJsonObject {
        put("package", packageName)
        app?.let { put("app", it) }
        put("pulledBack", pulledBack)
        if (onUserScreen) put("onUserScreen", true)
        if (needsUser) put("needsUser", true)
        inProfile?.let { put("inProfile", it) }
        if (picker) put("picker", true)
        if (closed) put("closed", true)
        if (byUser) put("byUser", true)
    }

    companion object {
        const val MAIN_PROFILE = "main"
        const val OTHER_PROFILE = "other"
    }
}

/** Interface events received from the virtual screen of the current task; Notification events can come from the entire device. */
data class ScreenEvent(val type: String, val packageName: String?, val text: String?)

/** Targeted search results for 'Skip' in the splash screen (see [ScreenPort.skipScan]): packages in the top App window, a few controls hit by text/control ID; [width]/[[height] are screen pixels. */
data class SkipScan(val packageName: String?, val nodes: List<SkipNode>, val width: Int, val height: Int)

/** A hit control: [bounds] 0–999, [centerX]/[centerY] pixels; [key] Return [ScreenPort.clickSkip]. */
data class SkipNode(val key: Int, val text: String, val id: String?, val bounds: List<Int>, val centerX: Int, val centerY: Int)

/**
 * Remember the control ID of the 'Skip' button that has been clicked off in each app (full 'package name: id/name'), and next time you open it, click it to check—it'll hit the mark in one go.
 * Only small spreadsheets for programming, without app knowledge or prompts; Front row in the nearest point.
 */
interface SplashMemory {
    fun ids(pkg: String): List<String>
    fun remember(pkg: String, id: String)

    object None : SplashMemory {
        override fun ids(pkg: String) = emptyList<String>()
        override fun remember(pkg: String, id: String) {}
    }
}

/** The native OCR reads text lines from the current screen image, with boundaries using the same 0–999 coordinates as accessibility elements; [confidence] is the confidence level given by the identification, not null. */
data class VisibleTextLine(val text: String, val bounds: List<Int>, val confidence: Float? = null)

/** The result of the built-in assistant executing commands as an Android shell. */
data class SystemCommandResult(val exitCode: Int, val output: String)

/** After input, read back the verification result from the input box; Cannot read back (password box, node not read) is UNKNOWN. */
enum class Verification(val wire: String) { MATCH("match"), MISMATCH("mismatch"), UNKNOWN("unknown") }

sealed interface ActionResult {
    /**
     * Action has been issued. The remaining fields are facts the port verified afterward; null/false means it was not verified or not applicable:
     * [changed] Whether the interface changes before and after the action; [appSwitched] Current package name when the foreend is no longer the target app;
     * [relocated] The number has expired. After retrieving the original element's characteristics in a new interface, execute [relocatedTo] is the current name of the recovered element;
     * [switchedByTarget] The new frontend is opened by the target app within its own tasks (such as sharing to another app), not by external interruptions; [verification] Enter the readback result;
     * [hint] Port provides supplementary explanations of the results (such as why verification fails), and forwards them to the model as-is;
     * [secret] The target entered is the password box (the original text is not recorded in the runtime log);
     * [settled] When a webpage has DevTools and the action waits until the network is idle and the page is quiet, it is true; if it has not quieted down at the limit, it is false; otherwise, it is null;
     * [coveredBy] When the app is already at the top, but the window of another package is overlaid above it (permission popup, account selector);
     * [chooser] After opening the app, the system first asks "Which one to open" (e.g., two copies installed on the same app). Before choosing, the app hasn't reached the frontend;
     * [opened] This action opens an app on the user's home screen (see [OpenedElsewhere]);
     * [[inProfile] When I first arrived at the front end, I installed two copies of the app and opened which one it opened. (See [OpenedElsewhere.inProfile]): After the system asked which one to open,
     * And if the target app lists another copy or wants another one, it reports it every time; [profileUser] is the user ID currently displayed on the screen,
     * [requestedUser] is the user required when opening (the original version is null).
     */
    data class Ok(
        val changed: Boolean? = null,
        val appSwitched: String? = null,
        val relocated: Boolean = false,
        val relocatedTo: String? = null,
        val switchedByTarget: Boolean = false,
        val verification: Verification? = null,
        val hint: String? = null,
        val secret: Boolean = false,
        val settled: Boolean? = null,
        val coveredBy: String? = null,
        val chooser: LaunchChoice? = null,
        val opened: OpenedElsewhere? = null,
        val inProfile: String? = null,
        val profileUser: Int? = null,
        val requestedUser: Int? = null,
    ) : ActionResult

    /** When the reference has expired, reason is "ref_expired". [hint] is a supplementary description of the port (such as what covers the target), appended as is after the error description. */
    data class Failed(val reason: String, val hint: String? = null) : ActionResult
}

/** When you open the app, it is currently being used by another task (the same app can only be on one screen at the same time). */
const val APP_IN_USE_BY_OTHER_TASK = "app_in_use_by_other_task"

/** [ScreenPort.awaitAppFree] result. */
enum class AppWait {
    /** Let go, you can open it now. */
    Free,
    /** When the time limit is still occupied. */
    TimedOut,
    /** The app in the hands of the task is waiting for it: if you keep waiting, no one will get it, not wait. */
    WouldDeadlock,
    /** This port doesn't compete with other tasks for apps, so there's nothing to wait for. */
    Unsupported,
}

/** The Agent is the only entry point to observe and operate the phone screen, implemented by the Android module. */
interface ScreenPort {
    val appAccess: com.wangzan101.ultronpro.core.device.access.AppAccessPolicy get() = com.wangzan101.ultronpro.core.device.access.AppAccessPolicy.ALLOW

    /** Only verify window ownership; do not read screen content. Empty screens are usable; Reject windows with unknown ownership. */
    suspend fun checkAppAccess() {}

    suspend fun snapshot(): ScreenSnapshot

    /** Read one screen without registering the number (refs in the model's hands are not affected); Irreversible determination is used. */
    suspend fun peek(): ScreenSnapshot = snapshot()
    suspend fun screenshotPng(): ByteArray?
    /** Optional native text recognition; null means the current screen is unreadable or the port has no OCR. */
    suspend fun readVisibleText(): List<VisibleTextLine>? = null
    suspend fun tapRef(ref: String, snapshotId: String): ActionResult
    suspend fun tapXY(x: Int, y: Int): ActionResult
    /** Double-click (the interval between two clicks is within the system's time limit for double-clicking); Unsupported ports report double_tap_unsupported. */
    suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = ActionResult.Failed(DOUBLE_TAP_UNSUPPORTED)
    suspend fun doubleTapXY(x: Int, y: Int): ActionResult = ActionResult.Failed(DOUBLE_TAP_UNSUPPORTED)
    /**
     * Long press: Press and hold [holdMs] on the target for milliseconds then raise your hand, used to open menus only when long-pressed.
     * If a control has its own long-press action, it will be triggered; if not, it will be held in place at the center of the control; Unsupported port report long_press_unsupported.
     */
    suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult = ActionResult.Failed(LONG_PRESS_UNSUPPORTED)
    suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult = ActionResult.Failed(LONG_PRESS_UNSUPPORTED)
    suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult
    suspend fun clearText(ref: String?, snapshotId: String?): ActionResult

    /**
     * Type into the input box at this point ([x], [[y] is the pixel): click it first, and when the input box holding the focus appears, type as usual. If you can't see the input box in the tree, paste it from the clipboard,
     * Compare the characters on the screen before and after typing; After pasting, the point before and after the paste does not change to point_not_typed (that point is probably not an input box or the focus is missing).
     * By default, tap first and then press focus to type, without checking that point.
     */
    suspend fun typeAt(x: Int, y: Int, text: String): ActionResult =
        tapXY(x, y).let { if (it is ActionResult.Ok) typeText(null, null, text) else it }

    /** Clear the input box at this point, following the same method as [typeAt]. */
    suspend fun clearAt(x: Int, y: Int): ActionResult =
        tapXY(x, y).let { if (it is ActionResult.Ok) clearText(null, null) else it }
    suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = DEFAULT_SWIPE_MS): ActionResult

    /**
     * While pausing it, gently scroll ([fraction] screen or viewport height, exactly downward), without tapping anything. Native input on the webpage is the same as scrolling down, without moving the pointer;
     * The phone slowly carved a small section of scrollable content that took up most of the screen. If scrolling is inconvenient now (with pop-ups, input methods on, input boxes holding focus, or scrollable content is not visible),
     * Returns false; Rolled to true. By default, it does not roll.
     */
    suspend fun idleScroll(fraction: Double): Boolean = false
    /** Gestures with multiple points; Each path consists of pixels arranged in chronological order, with all fingers moving simultaneously. */
    suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = ActionResult.Failed("unsupported")
    suspend fun back(): ActionResult
    suspend fun pressKey(keyCode: Int): ActionResult
    suspend fun openApp(packageName: String, cold: Boolean = false): ActionResult

    /**
     * Open the [packageName] (alternate accounts, work profiles, see [appCopies]) installed in another user [userId]); The rest are the same as [openApp].
     * The user cannot use it, or the app is not installed there when it fails copy_not_found. Unsupported ports return unsupported.
     */
    suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean = false): ActionResult = ActionResult.Failed("unsupported")

    /**
     * [packageName] (The other one in user [userId]; null is the original one) when it is being used by another task ([APP_IN_USE_BY_OTHER_TASK]),
     * At most, wait [timeoutMs] until it releases. Just wait, don't open: wait until the caller opens it again. Taking on its task, I was waiting for it to be in my hands
     * When the app (waiting for each other, no one can wait), it returns on the spot [AppWait.WouldDeadlock]. Do not compete with other tasks for the app's port return [[AppWait.Unsupported].
     */
    suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait = AppWait.Unsupported

    /**
     * Open a link or Android settings page on the Agent's screen (press VIEW to open [[uri]] when [action] is null); [packageName] Limit which app is enabled.
     * Reasons for failure: link_unresolved (no app to open), invalid_link, app_in_use_by_user. Unsupported ports return unsupported.
     */
    suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = ActionResult.Failed("unsupported")

    /**
     * Share a piece of text to [packageName](ACTION_SEND text/plain) and open its share page on the Agent's screen; Only open, no release.
     * This app fails cannot_share when it does not accept pages that accept text sharing; The rest is the same as [openApp] (screen created, user is in use, system asks which one to open). Unsupported ports return unsupported.
     */
    suspend fun shareText(packageName: String, text: String): ActionResult = ActionResult.Failed("unsupported")

    /** Can this port share audio? If not, the mobile tool does not provide phone_share_audio. */
    val canShareAudio: Boolean get() = false

    /**
     * Share a segment of audio from the workspace to [packageName](ACTION_SEND + EXTRA_STREAM, the content URI allows the recipient to read it), then open its share page on the Agent's screen;
     * Only open, no release. This app fails cannot_share when there is no audio sharing page; Unsupported ports return unsupported.
     */
    suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")
    /** Can this port share images (ACTION_SEND + EXTRA_STREAM); If not, the mobile tool does not provide phone_share_image. */
    val canShareImage: Boolean get() = false

    /**
     * Share an image from the workspace to [packageName] (ACTION_SEND + EXTRA_STREAM, the content URI allows the recipient to read it), then open its share page on the Agent's screen;
     * Only open, no release. This app failed cannot_share when it did not have an image sharing page; Unsupported ports return unsupported.
     */
    suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")

    /** Can this port share videos? If not, the mobile tool does not provide phone_share_video. */
    val canShareVideo: Boolean get() = false

    /**
     * Share a video from the workspace to [packageName](ACTION_SEND + EXTRA_STREAM, content URI allows the recipient to read), then open the share page on the Agent's screen;
     * Only open, no release. This app fails cannot_share when there is no page for video sharing; Unsupported ports return unsupported.
     */
    suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")

    /**
     * Perform a system action via the Android standard interface (see [SystemAction]): first check if an app is connected, if no not_supported is reported; If you have it, hand it over to it on the Agent's screen
     * (The screen is created the first time the user is using the app on the home screen; do not open it when the user is using that app on the home screen.) Unsupported ports return unsupported.
     */
    suspend fun systemAction(action: SystemAction): SystemActionResult = SystemActionResult(ActionResult.Failed("unsupported"))

    /**
     * The Android calendar provider writes a batch of events at a time without opening the calendar interface. The caller has fully verified all events;
     * If permissions are insufficient, there is no writable calendar, or the write result is uncertain, the corresponding failure reason is returned; no automatic path rerouting is required.
     */
    suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        SystemActionResult(ActionResult.Failed(SystemActionResult.NOT_SUPPORTED))

    /**
     * Turn the scroll wheel (or any item in the scroll wheel) numbered [ref] to display [value]: Complete this in the port (input if possible, roll one grid at a time if possible,
     * If none of these work, then drag it by one bar or more), read back every few times. Unsupported ports report unsupported.
     */
    suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome =
        WheelOutcome(false, null, null, 0, "none", error = "unsupported")
    /** Interface event counting is only used to check if there are new events between two readings. Untraceable port returns null. */
    suspend fun uiRevision(): Long? = null
    suspend fun waitStable(timeoutMs: Long): Boolean
    /**
     * waiting for the next interface change on this screen, at most [timeoutMs]; Wait until it returns true. Event-driven ports wake up when there are interface events (accessibility events, page changes),
     * Unsupported ports return false when the time limit is reached, and the caller rereads them at intervals.
     */
    suspend fun awaitChange(timeoutMs: Long): Boolean { delay(timeoutMs.coerceAtLeast(0)); return false }
    /** Wait for event-driven interface conditions; condition: appear/disappear/activity/stable。 */
    suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean = false
    /** Monitor interface events on virtual screens or global notifications; Subscribe only during the call. */
    suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = null
    /** Continuously collecting events over a period of time; A single subscription does not miss changes between two events. */
    suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> =
        listOfNotNull(nextEvent(kind, packageName, durationMs))
    /** Execute commands directly through the shell assistant held by the task. */
    suspend fun systemCommand(command: String): SystemCommandResult? = null
    suspend fun listApps(): List<Pair<String, String>> // Package name, display name

    /** Apps installed in another user of this phone (alternate accounts, work profiles, etc.): Package Name → Names of those users. Empty if not found or unsupported. */
    suspend fun otherProfiles(): Map<String, List<String>> = emptyMap()

    /** Another app that can be opened (installed in another user account such as alternate accounts or work profiles; rules see [AppCopies]); Empty if not found or unsupported. */
    suspend fun appCopies(): List<AppCopy> = emptyList()

    /**
     * What to do with this app at the end of the task (see [AfterTaskMarks]): Just write it down, don't touch anything at this moment. Unsupported ports (without retention or removal at the end of the task) are null.
     */
    val afterTask: AfterTaskMarks? get() = null

    /** Connect the app currently open on the user's home screen to the Agent's screen and continue working; Unsupported ports report unsupported. */
    suspend fun takeUserApp(): ActionResult = ActionResult.Failed("unsupported")

    /** Move the app currently in use on the Agent screen to the top of the user's home screen (return it to the user). */
    suspend fun presentToUser(): ActionResult = ActionResult.Failed("unsupported")

    /** Screen diagnostics; If a port is unsupported, it is null, roughly determined by the caller based on the element list. */
    suspend fun checkScreen(): ScreenCheck? = null

    /** Whether the current page is protected by system screenshot protection. */
    suspend fun isProtected(): Boolean = false

    /**
     * Targeted search for splash screen ads: have the system search within the app process by clicking words like "skip" and common ad control IDs, returning only a few hits without reading the entire tree (large pages are faster).
     * [thorough] is false, only the most common words are searched (each query requires the app to answer once; it is busy when it first starts).
     * [ids] is the button ID to remember (see [SplashMemory]), which is checked first in each round. If the current round is hit, the character search is stopped. Unsupported ports are null.
     */
    suspend fun skipScan(thorough: Boolean = true, ids: List<String> = emptyList()): SkipScan? = null

    /** Skip buttons for all the apps remembered on this phone; Forget unsupported ports. */
    val splashMemory: SplashMemory get() = SplashMemory.None

    /** At the top of the app window, there are text or clickable controls; count to [cap] and then stop: used for "splash screen page / normal page". Large pages should be picked up one by one, slow (at the second level), and not placed on paths that require speed. */
    suspend fun pageContent(cap: Int): Int? = null

    /** Tap [skipScan] The most recent given [[key]: Send an accessibility click to a control (or a clickable upper layer); if not, gesture again in the center. */
    suspend fun clickSkip(key: Int): Boolean = false

    /** Quickly tap ([[x],[y]) to check the effect (skip the button and tap the second time, so be quick); Default is [tapXY]. */
    suspend fun tapSkip(x: Int, y: Int): Boolean = tapXY(x, y) is ActionResult.Ok

    /** This on-screen interface signals (content, page, window) have changed, serving as a reminder without content; Unsupported ports have no signal. */
    fun uiChanges(): kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow()

    /** At this moment, the image is reduced to a brightness grid (used to judge motion effects, see [FrameGrid.sample]); Null when no screen or port unsupported. Cheap: No encoding of images. */
    suspend fun frameGrid(): FrameGrid? = null
}
