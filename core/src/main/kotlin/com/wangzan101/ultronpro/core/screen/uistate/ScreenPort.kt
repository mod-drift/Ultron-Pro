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

/** The interval between two hits: short enough to be recognized as double-click (Anzor's double-click time limit is 300 ms). */
const val DOUBLE_TAP_GAP_MS = 120L

/** The default duration of the swipe gesture. */
const val DEFAULT_SWIPE_MS = 400L

/** Conversion to tap is reciprocal: n = round(p*999/(size-1)), sandwiched between 0–999. */
fun normalize(p: Int, size: Int): Int {
    if (size <= 1) return 0
    return min(999, max(0, (p * 999.0 / (size - 1)).roundToInt()))
}

/**
 * An element on the screen. ref is in the shape of "@e3"; center is a pixel (used internally in the port, and is changed to 0-999 before being handed to the model); bounds is [l,t,r,b], which has been normalized to 0-999.
 * [hint]: What is displayed in the input box is the prompt/preset word (name is it), not the content that has been entered.
 * [focused]: There is input focus (carriage return and space act on it).
 * [secret]: Password box.
 * [placeholder]: The prompt of the input box itself (it is still there after typing, regardless of the [name] displayed at the moment); if not, it is null.
 * [searchField]: Controls are search boxes by their own semantics (type=search on the web page, role=searchbox, return keys are marked for search; Andre's search box controls).
 * [states]: The control is in the true state at the moment (the name in [UiStates]: selected, hooked, expanded, pressed, unavailable); when judging the action effect, you can see it by flipping the switch.
 * [href]: The target of the web page link (only the path from the same source as the current page, starting with /); null if the mobile phone is not a link.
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
    /** The shortcut keys declared for this control on the web page (aria-keyshortcuts, accesskey replaced by Alt+key), written in the same way as the key of web_interact. */
    val keyShortcuts: List<String> = emptyList(),
    val secret: Boolean = false,
    val placeholder: String? = null,
    val searchField: Boolean = false,
    val states: Set<String> = emptySet(),
    val href: String? = null,
    /** Can only be long-pressed (press and hold to bring up the list line of the menu): It can be used as the target of long-pressed. It often does not respond when clicked, so it is not considered [clickable]. */
    val longClickable: Boolean = false,
) {
    /** Unnamed and non-interactive nodes have no information about the model. */
    val meaningful: Boolean get() = name.isNotBlank() || clickable || editable || scrollable
}

/** The name of the control state, shared by mobile phones and web pages. */
object UiStates {
    const val CHECKED = "checked"
    const val SELECTED = "selected"
    const val EXPANDED = "expanded"
    const val PRESSED = "pressed"
    const val DISABLED = "disabled"
    val ALL = setOf(CHECKED, SELECTED, EXPANDED, PRESSED, DISABLED)
}

/**
 * [changedDuringRead]: The interface before and after reading this list is inconsistent (the page is moving by itself), and the list may not match the screen.
 * [protected]: There is a clear basis to determine that the current page is protected by the system against screenshots and the screen cannot be seen.
 * [captureError]: The screen cannot be used as the current content, but there is no basis to assert that it is anti-capture; the value is a general error code.
 * At this time, the read accessibility elements can still be used, and black frames or old frames cannot be handed over to the visual model.
 * [hasWindow]: There is an App window on the screen (it does not matter whether the root node is readable or not); when it is false and there are no elements, the screen is truly empty.
 * [web]: Page information when reading the web page; empty when reading the screen on the mobile phone.
 * [unreadableApp]: When the window content (safe window, startup screen, displayed elsewhere) cannot be read, but the port knows which App is in the foreground according to the focus window or the top task,
 * Its package name; null when read or not known. When it is there, "no element" does not mean "no App " .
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
    /** The complete visible level of the mobile accessibility window; web pages and test ports may not be provided. */
    val windows: List<UiWindowTree> = emptyList(),
    /** The last action is not taken until the user screen has been moved back to App (see [OpenedElsewhere]); it is not. */
    val opened: OpenedElsewhere? = null,
    /** Screen unavailable but not confirmed anti-capture; see [captureError] description above. */
    val captureError: String? = null,
)

/**
 * Move one. App Here we go. UltronPro outside screen, on the main screen of the user(App Not from yourself. UltronPro Open it on the screen page,The system was on the main screen.)。
 * [packageName] That App (when the system asks which one to open, it asks for the package where the window is located), [app] its display name.
 * [pulledBack]: The screen has been moved to the top of ULTRON-PRO; it remains on the main screen of the user (the one that the user is using, or the system is asking the user).
 * [inProfile]: When two copies of this App are installed (avatar, work profile), which one is opened, [MAIN_PROFILE] the original one, [OTHER_PROFILE] the other one; if only one copy is installed or cannot be seen, it is null.
 * [picker]: The system is asking which window to open (the same App is open with two, several Apps, etc.). It never moves: leave the user to choose on his screen
 * Select the previous task and wait; [app] is the name of the App you asked (if you recognize it).
 * [closed]: The user closed the question and nothing was opened. [byUser]: The selected App requires the user to handle it manually. After the user has finished processing it on their own screen, they click to continue.
 * [needsUser]: The pop-up windows that appear on the home screen require users to handle them personally (login verification, account confirmation, payment confirmation, etc.), and leave them on the home screen for them to click.
 */
data class OpenedElsewhere(
    val packageName: String, val app: String?, val pulledBack: Boolean, val inProfile: String? = null, val picker: Boolean = false,
    val closed: Boolean = false, val byUser: Boolean = false, val needsUser: Boolean = false,
) {
    /** It is also on the user's main screen (the user is using it, or the system is asking the user). */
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

/** Interface events received from the virtual screen of the current task; notification events can come from the entire device. */
data class ScreenEvent(val type: String, val packageName: String?, val text: String?)

/** Open-screen "jump" orientation search results(See [ScreenPort.skipScan]):Top App Package, Press Text / Controls id Only a few commands;[width]/[height] It's screen pixels. */
data class SkipScan(val packageName: String?, val nodes: List<SkipNode>, val width: Int, val height: Int)

/** A hit control: [bounds] 0–999, [centerX]/[centerY] pixels; [key] returns [ScreenPort.clickSkip]. */
data class SkipNode(val key: Int, val text: String, val id: String?, val bounds: List<Int>, val centerX: Int, val centerY: Int)

/**
 * Remember each and every one. App A trigger "jump" button that was lit id(Full `Package Name:id/Name`),Next time, press it.,One hit.
 * It is just a small table used by the program, and does not include App knowledge and prompt words; the closest point is ranked first.
 */
interface SplashMemory {
    fun ids(pkg: String): List<String>
    fun remember(pkg: String, id: String)

    object None : SplashMemory {
        override fun ids(pkg: String) = emptyList<String>()
        override fun remember(pkg: String, id: String) {}
    }
}

/** The line of text read by native OCR from the current screen image, the boundary uses the same 0–999 coordinates as the accessible element; [confidence] is the 0–1 confidence given by the recognition, if not null. */
data class VisibleTextLine(val text: String, val bounds: List<Int>, val confidence: Float? = null)

/** The result of a built-in helper executing a command as the Android shell. */
data class SystemCommandResult(val exitCode: Int, val output: String)

/** Read back the verification result of the input box after input; if it cannot be read back (password box, node cannot be read), it will be UNKNOWN. */
enum class Verification(val wire: String) { MATCH("match"), MISMATCH("mismatch"), UNKNOWN("unknown") }

sealed interface ActionResult {
    /**
     * The action has been issued. The remaining fields are facts verified by the port afterwards, null/false means not verified or not applicable:
     * [changed] Whether the interface changes before and after the action; [appSwitched] The current package name when the foreground is no longer the target App;
     * [relocated] The number has expired and will be executed after retrieval in the new interface according to the characteristics of the original element. [relocatedTo] is the current name of the retrieved element;
     * [switchedByTarget] The new frontend is opened by the target App in its own task (such as sharing to another App), not external interruption; [verification] Enter the readback result;
     * [hint] The port’s additional explanation of this result (for example, why it cannot be verified) will be forwarded to the model as is;
     * [secret] The input target is the password box (the original text will not be recorded in the running record accordingly);
     * [settled] When the web page has DevTools, it is true when the network is idle and the page is quiet after the action, if it has not quieted down until the upper limit, it is false, and the rest is null;
     * [coveredBy] When the opened App is already on top, but the window of another package is covered on it (permission pop-up window, account selector), that package;
     * [chooser], after opening App, asks "which one is open" (the same App has two sets of the same, etc.), before App is in the front desk;
     * This move by [opened] has enabled a App to be on the user's main screen (see [OpenedElsewhere]);
     * [inProfile] Which one was opened when there were two copies of the App that just arrived at the front desk (see [OpenedElsewhere.inProfile]): After the system asks which one to open,
     * Report every time when the target App has listed another profile, or wants another profile; [profileUser] is the user number that belongs to the profile on the screen at the moment,
     * [requestedUser] is the user requested when opening (the original copy requested is null).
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

    /** Reason is "ref_expired" when the reference has expired. [hint] is a supplementary description of the port (such as what is covering the target), appended as it is to the error description. */
    data class Failed(val reason: String, val hint: String? = null) : ActionResult
}

/** When the app is opened, the app is being used by another task (the same app can only be on one screen at the same time). */
const val APP_IN_USE_BY_OTHER_TASK = "app_in_use_by_other_task"

/** Result of [ScreenPort.awaitAppFree]. */
enum class AppWait {
    /** Let go and you can open it. */
    Free,
    /** Wait until the time limit is still occupied. */
    TimedOut,
    /** The task occupying it is waiting for the App in the hand of this task: no one can wait if you wait, there is no waiting. */
    WouldDeadlock,
    /** This port does not compete with other tasks for App, there is nothing to wait for. */
    Unsupported,
}

/** The only entrance for Agent to observe and operate the mobile phone screen, implemented by the Android module. */
interface ScreenPort {
    val appAccess: com.wangzan101.ultronpro.core.device.access.AppAccessPolicy get() = com.wangzan101.ultronpro.core.device.access.AppAccessPolicy.ALLOW

    /** Only checks the window ownership and does not read the screen content. Available if the screen is empty; rejected if there is a window but its ownership is unknown. */
    suspend fun checkAppAccess() {}

    suspend fun snapshot(): ScreenSnapshot

    /** Read a screen without registering a number (ref in the model ' s hand is not affected); is not subject to reversible determination. */
    suspend fun peek(): ScreenSnapshot = snapshot()
    suspend fun screenshotPng(): ByteArray?
    /** Optional native text recognition; null means the current screen is unreadable or the port does not have OCR. */
    suspend fun readVisibleText(): List<VisibleTextLine>? = null
    suspend fun tapRef(ref: String, snapshotId: String): ActionResult
    suspend fun tapXY(x: Int, y: Int): ActionResult
    /** Double-click (the interval between two clicks is within the time limit for the system to recognize double-click); unsupported ports report double_tap_unsupported. */
    suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = ActionResult.Failed(DOUBLE_TAP_UNSUPPORTED)
    suspend fun doubleTapXY(x: Int, y: Int): ActionResult = ActionResult.Failed(DOUBLE_TAP_UNSUPPORTED)
    /**
     * Long press: Press and hold [holdMs] on the target for milliseconds and then raise your hand, used to open the menu control only when long pressed.
     * If the control has its own long press action, it will be sent. If not, just press and hold in the center of the control; unsupported ports report long_press_unsupported.
     */
    suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult = ActionResult.Failed(LONG_PRESS_UNSUPPORTED)
    suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult = ActionResult.Failed(LONG_PRESS_UNSUPPORTED)
    suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult
    suspend fun clearText(ref: String?, snapshotId: String?): ActionResult

    /**
     * Type into the input box at this point ([x], [y] is pixels): click it first, then click on the input box with focus and type as usual. If the input box cannot be seen in the tree, paste it through the clipboard.
     * Check the words on the screen before and after typing; after pasting, the points before and after have not changed to point_not_typed (that point is probably not an input box, or has not received focus).
     * By default, click first and then press the focus to type, without checking that point.
     */
    suspend fun typeAt(x: Int, y: Int, text: String): ActionResult =
        tapXY(x, y).let { if (it is ActionResult.Ok) typeText(null, null, text) else it }

    /** Clear the input box at this point, the method is the same as [typeAt]. */
    suspend fun clearAt(x: Int, y: Int): ActionResult =
        tapXY(x, y).let { if (it is ActionResult.Ok) clearText(null, null) else it }
    suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = DEFAULT_SWIPE_MS): ActionResult

    /**
     * When staying, scroll gently ([fraction] screens or viewport heights, right down) without clicking anything. The same native input as scrolling down the web page, without moving the pointer;
     * The mobile phone slowly draws a small section on the scrollable content that takes up half of the screen. Do not scroll when it is inconvenient to scroll (there is a pop-up box, the input method is open, the input box has the focus, and no scrollable content is visible).
     * Returns false; rolled to true. The default is not to roll.
     */
    suspend fun idleScroll(fraction: Double): Boolean = false
    /** Multi-point gesture; each path is a sequence of pixels arranged in time, and all fingers move at the same time. */
    suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = ActionResult.Failed("unsupported")
    suspend fun back(): ActionResult
    suspend fun pressKey(keyCode: Int): ActionResult
    suspend fun openApp(packageName: String, cold: Boolean = false): ActionResult

    /**
     * Open the [packageName] installed in another user [userId] (for clones and work information, see [appCopies]); the rest are the same as [openApp].
     * Copy_not_found fails when the user cannot use the copy or the App is not installed there. Unsupported ports return unsupported.
     */
    suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean = false): ActionResult = ActionResult.Failed("unsupported")

    /**
     * When [packageName] (the one in another user [userId]; null is the original one) is being used by another task ([APP_IN_USE_BY_OTHER_TASK]),
     * At most, wait for [timeoutMs] to release it. Just wait, don't open it: open it again when the caller is here. The task that's taking hold of it is waiting for the task itself
     * App (one can wait for another) varies, and returns on-site to [AppWait.WouldDeadlock]. No other task is contested to App 's port to [AppWait.Unsupported].
     */
    suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait = AppWait.Unsupported

    /**
     * Opens a link or an Android settings page on the screen of Agent (VIEW when [action] is null); [packageName] limits which App opens.
     * Reasons for failure: link_unresolved (no App can be opened), invalid_link, app_in_use_by_user. Unsupported ports return unsupported.
     */
    suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = ActionResult.Failed("unsupported")

    /**
     * Shares a text to [packageName](ACTION_SEND text/plain), opens its share page on the screen of Agent; only open, does not send.
     * This App fails cannot_share when there is no text sharing page; the rest is the same as [openApp] (screen creation, the user is using it, and the system asks which one to open). Unsupported ports return unsupported.
     */
    suspend fun shareText(packageName: String, text: String): ActionResult = ActionResult.Failed("unsupported")

    /** Whether this port can share audio; if not, the phone tool does not provide phone_share_audio. */
    val canShareAudio: Boolean get() = false

    /**
     * Share a piece of audio in the workspace with [packageName](ACTION_SEND + EXTRA_STREAM,content URI Allow each other to read),Yes. Agent . On the screen open its shared page;
     * Only open, not issued. This app fails cannot_share when there is no audio sharing page; the unsupported port returns unsupported.
     */
    suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")
    /** Whether this port can share pictures (ACTION_SEND + EXTRA_STREAM); if not, the phone tool does not provide phone_share_image. */
    val canShareImage: Boolean get() = false

    /**
     * Share a picture of the workspace with you. [packageName](ACTION_SEND + EXTRA_STREAM,content URI Allow each other to read),Yes. Agent . On the screen open its shared page;
     * Only open, not issued. This app fails cannot_share when there is no page for image sharing; the unsupported port returns unsupported.
     */
    suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")

    /** Whether this port can share videos; if not, the phone tool does not provide phone_share_video. */
    val canShareVideo: Boolean get() = false

    /**
     * Share a video from the workspace with [packageName](ACTION_SEND + EXTRA_STREAM,content URI Allow each other to read),Yes. Agent Open share page on screen;
     * Only open, not issued. This app fails cannot_share when there is no video sharing page; the unsupported port returns unsupported.
     */
    suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")

    /**
     * A system action through the Anjo Standard interface (see [SystemAction]): Check first for App access, not not_supported; hand it over on the screen of Agent
     * (Create the screen when using it for the first time, and do not open it when the user is using the app on the home screen). Unsupported ports return unsupported.
     */
    suspend fun systemAction(action: SystemAction): SystemActionResult = SystemActionResult(ActionResult.Failed("unsupported"))

    /**
     * Write a batch of schedules at once through the Android calendar provider without opening the calendar interface. The caller has completely verified all events;
     * When permissions are insufficient, there is no writable calendar, or the writing result is uncertain, the corresponding failure reason will be returned, and the path will not be automatically changed for rewriting.
     */
    suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        SystemActionResult(ActionResult.Failed(SystemActionResult.NOT_SUPPORTED))

    /**
     * Turn the wheel with number [ref] (or an item in the wheel) to display [value]: Complete it in the port at once (enter if you can, scroll one grid if you can scroll without any obstacles,
     * If you can't do it, just press one square high) and read it back every few times. Unsupported port report unsupported.
     */
    suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome =
        WheelOutcome(false, null, null, 0, "none", error = "unsupported")
    /** Interface event count, only used to determine whether there are new events between two readings. Untraceable ports return null. */
    suspend fun uiRevision(): Long? = null
    suspend fun waitStable(timeoutMs: Long): Boolean
    /**
     * Wait for the next interface change of this screen, up to [timeoutMs]; wait until it returns true. The event-driven port wakes up when there are interface events (accessibility events, page changes),
     * If the unsupported port wait time is full, false will be returned, and the caller will reread it at intervals.
     */
    suspend fun awaitChange(timeoutMs: Long): Boolean { delay(timeoutMs.coerceAtLeast(0)); return false }
    /** Wait for event-driven interface conditions; condition: appear/disappear/activity/stable. */
    suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean = false
    /** Listen to virtual screen interface events or global notifications; only subscribe during the call. */
    suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = null
    /** Continuously collect events over a period of time; a single subscription will not miss changes between two events. */
    suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> =
        listOfNotNull(nextEvent(kind, packageName, durationMs))
    /** Execute the command directly via the shell assistant held by the task. */
    suspend fun systemCommand(command: String): SystemCommandResult? = null
    suspend fun listApps(): List<Pair<String, String>> // Package Name, Display Name

    /** Apps that are also installed in another user of this phone (avatar, work profile, etc.): package name → the names of those users. Empty if not found or not supported. */
    suspend fun otherProfiles(): Map<String, List<String>> = emptyMap()

    /** Another App that can be opened (installed in another user such as a clone or work profile, see [AppCopies] for rules); empty if it cannot be found or is not supported. */
    suspend fun appCopies(): List<AppCopy> = emptyList()

    /**
     * What to do with this app when the task ends (see [AfterTaskMarks]): Just write it down and do nothing at the moment. Unsupported ports (no destination at the end of the task) are null.
     */
    val afterTask: AfterTaskMarks? get() = null

    /** Connecting App on the user main screen to the TV1KT screen and continuing; unsupported port report unsupported. */
    suspend fun takeUserApp(): ActionResult = ActionResult.Failed("unsupported")

    /** Moves the current App on the Agent screen to the top of the user screen (return to the user). */
    suspend fun presentToUser(): ActionResult = ActionResult.Failed("unsupported")

    /** Screen diagnosis; null when the port is not supported, rough judgment by the caller based on the element list. */
    suspend fun checkScreen(): ScreenCheck? = null

    /** Whether the current page is protected by the system against screenshots. */
    suspend fun isProtected(): Boolean = false

    /**
     * Directed search for open-screen advertisements: let the system use the word "jumping /K2KT" and common advertising controls for id in the App process, only transmitting a few of their messages and not reading the whole tree (and fast).
     * When [thorough] is false, only the most common words are searched (the App needs to answer each word, and it is busy when it is first started).
     * [ids] is the remembered button id (see [SplashMemory]). It is checked first in each round. If it is hit in this round, it will no longer be looked up. Unsupported ports are null.
     */
    suspend fun skipScan(thorough: Boolean = true, ids: List<String> = emptyList()): SkipScan? = null

    /** Skip button for each app remembered on this phone; nothing is remembered for unsupported ports. */
    val splashMemory: SplashMemory get() = SplashMemory.None

    /** The top App window contains the number of words or points of controls, counting to [cap], and stops: "Open screen page / normal page" is used. Large pages are taken individually, slowly (seconds) and not on the fast path. */
    suspend fun pageContent(cap: Int): Int? = null

    /** Click [skipScan] The last [key] given: Make a barrier-free click on the control (or the upper layer that can be clicked), and you can no longer make gestures in the center. */
    suspend fun clickSkip(key: Int): Boolean = false

    /** Tap quickly on ([x], [y]) without waiting for the effect to be checked (click the skip button a second time, be quick); default to [tapXY]. */
    suspend fun tapSkip(x: Int, y: Int): Boolean = tapXY(x, y) is ActionResult.Ok

    /** This signal indicates that the on-screen interface has changed (content, page, window). It is just a reminder, without content; there is no signal for unsupported ports. */
    fun uiChanges(): kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow()

    /** The brightness grid (for the effects of the interpretation action, see [FrameGrid.sample]); without the image, and without the support of the port, is null. Cheap: unencoded pictures. */
    suspend fun frameGrid(): FrameGrid? = null
}
