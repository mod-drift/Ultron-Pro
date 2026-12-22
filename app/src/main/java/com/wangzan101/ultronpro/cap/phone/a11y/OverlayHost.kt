package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.i18n.AppLanguage
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.graphics.Rect
import android.view.KeyEvent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import android.view.Display
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where to place the floating layer window: [gravity] uses the combination of [android.view.Gravity], [x]/[y] is the pixel from that side.
 * The coordinates are calculated based on the entire screen (including the status bar, bangs and bottom gesture bar), and the place to be avoided is determined by the caller by pressing [OverlayArea].
 */
data class OverlayPlacement(val gravity: Int, val x: Int = 0, val y: Int = 0)

/** The width and height of the screen at this moment (according to the current orientation), and the pixels occupied by the status bar, notch, navigation bar or gesture bar on the four sides. */
data class OverlayArea(
    val width: Int, val height: Int,
    val insetLeft: Int = 0, val insetTop: Int = 0, val insetRight: Int = 0, val insetBottom: Int = 0,
    /** How high is the gesture area that the system must cut off at the bottom of the screen (the area where you slide back to the desktop, which is higher than the navigation bar during gesture navigation); it is 0 when it cannot be read. */
    val gestureBottom: Int = 0,
)

/**
 * Drag window: The touch threshold of the system is to be moved by pressing the finger and moving. The button that is being pressed in the window is cancelled and is no longer used as a point.
 * You can only make one part of the window (handle, see [OverlayWindow.draggable]) draggable, and sliding elsewhere will still be handed over to the content inside (such as scrolling).
 * [move]/[end] gives how many pixels the finger has moved on the screen since it was pressed (calculated according to screen coordinates, the window will not shake as the finger moves).
 */
interface OverlayDrag {
    fun start()
    fun move(dx: Float, dy: Float)
    fun end(dx: Float, dy: Float)
}

/**
 * Long press: The finger does not move after pressing (has not moved past the touch threshold) until the holdMs is full. It is considered a long press. The first move past the threshold is dragging, and then it is no longer considered a long press (see [HoldGesture]).
 * After long pressing, the window will not be dragged, and the position of the finger on the screen (screen coordinates) will be transferred here; the button being pressed in the window will be canceled at this time, and the click will no longer be established.
 */
interface OverlayHold {
    fun start(rawX: Float, rawY: Float)
    fun move(rawX: Float, rawY: Float)
    fun end(rawX: Float, rawY: Float)
    /** The system has taken away this series of touches (for example, the window was removed, a call came in): this long press does not count. */
    fun cancel()
    /** Give a slight vibration when a long press is established; just give false to the receiver that swallows the long press and does nothing, and does not vibrate. */
    val haptic: Boolean get() = true
}

/**
 * Whether a series of touches counts as clicks, drags or long presses (pure logic, the clock is managed by the calling party): [down] followed by [Kind.Tap] (it may also be clicks);
 * When the finger is more than [slopPx] away from the pressing point, it is [Kind.Drag]; when the tap reaches the point ([timeout]), it is [Kind.Hold]. It will not change after dragging or long-pressing it, and it will start again next time [down].
 */
class HoldGesture(private val slopPx: Float) {
    enum class Kind { Tap, Drag, Hold }

    var kind = Kind.Tap
        private set

    fun down(): Kind {
        kind = Kind.Tap
        return kind
    }

    /** The finger is now [dist] pixels away from where it was pressed. */
    fun move(dist: Float): Kind {
        if (kind == Kind.Tap && dist > slopPx) kind = Kind.Drag
        return kind
    }

    fun timeout(): Kind {
        if (kind == Kind.Tap) kind = Kind.Hold
        return kind
    }
}

/**
 * Draws the float on the user's screen (main screen) with accessibility: the type of window is a barrier-free float without the permission to "show the upper floor of other applications " .
 * Regardless of the mechanism: adding windows, changing positions, dragging, switching whether to accept the keyboard, and tearing down windows; what is drawn is determined by the Compose content given by the caller.
 * The window is only as big as the content, and the areas other than the content are left to the following App as usual.
 * When the service is disconnected, [ScreenAccessibility] calls [closeAll], and the window is removed accordingly. Only used on the main thread.
 */
class OverlayHost internal constructor(private val service: ScreenAccessibility) {
    private val windows = mutableListOf<OverlayWindow>()
    private val injectedGestures = InjectedGestures { isolate ->
        forEachGestureWindow(windows.toList()) { it.isolateInjectedGestures(isolate) }
    }

    /** Injecting gestures: At this time, all windows are temporarily closed to touch (see [OverlayWindow.isolateInjectedGestures]). */
    internal val gesturesIsolated: Boolean get() = injectedGestures.isolated

    /**
     * Add a floating window that wraps the content size. Places that don’t usually grab the focus and can’t be clicked are left to the following apps as usual;
     * When [onOutside] is given, pressing it outside the window will notify it (used to close the card). When [touchable] is false, the window will only draw and not touch (pressing on the top is equivalent to pressing on the app below).
     * When [allowOffscreen] is true, the window can be moved outside the screen, and the system will no longer clamp it back into the screen; it is only used for windows that really want to be semi-exposed outside the screen (capsule welt), and the remaining floating layers retain this layer of protection.
     * When it cannot be added (the service has been disconnected and the system does not allow it), null is returned and no error is thrown.
     */
    fun open(
        placement: OverlayPlacement,
        onOutside: (() -> Unit)? = null,
        touchable: Boolean = true,
        secure: Boolean = false,
        allowOffscreen: Boolean = false,
        content: @Composable () -> Unit,
    ): OverlayWindow? {
        val owners = OverlayOwners()
        val frame = OverlayFrame(service).apply {
            setViewTreeLifecycleOwner(owners)
            setViewTreeSavedStateRegistryOwner(owners)
            setViewTreeViewModelStoreOwner(owners)
            addView(
                ComposeView(AppLanguage.wrap(service)).apply { setContent(content) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            this.onOutside = onOutside
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // When the capsule is put on edge, move the whole window out of the window and leave it half a circle, so that the system doesn't put it back on the screen
                (if (allowOffscreen) WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS else 0) or
                (if (touchable && !injectedGestures.isolated) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
                (if (secure) WindowManager.LayoutParams.FLAG_SECURE else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Press the whole screen to prevent the system from pressing the window back into the status bar, the navigation bar: To avoid the call, to set the location by area().
            // fitInsetsTypes is only available since Android 11; earlier systems did not have this feature, and the window was originally placed according to the entire screen.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            // To reach into the bangs, you need to use ALWAYS (from Android 11); on earlier systems, use SHORT_EDGES, and you can also draw the bangs area in portrait mode.
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            place(placement)
        }
        val window = OverlayWindow(this, frame, params, owners, touchable)
        owners.start()
        return try {
            wm().addView(frame, params)
            windows += window
            window
        } catch (e: RuntimeException) {
            // The window token is disabled when service is just disconnected, or the system does not allow such windows: as no float
            UltronProLog.w(TAG, "overlay unavailable", e)
            owners.destroy()
            null
        }
    }

    /** The size of the screen at this moment and the portion of the four sides occupied by the system bar and bangs (will change after the screen is turned). Return to the display size when it cannot be read, leaving a common height for the status bar at the top and bottom. */
    fun area(): OverlayArea = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) fallbackArea() else runCatching {
        val m = wm().currentWindowMetrics
        val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val g = runCatching { m.windowInsets.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom }.getOrDefault(0)
        OverlayArea(m.bounds.width(), m.bounds.height(), i.left, i.top, i.right, i.bottom, gestureBottom = g)
    }.getOrElse { fallbackArea() }

    private fun fallbackArea(): OverlayArea {
        val d = service.resources.displayMetrics
        val bar = (FALLBACK_INSET_DP * d.density).toInt()
        return OverlayArea(d.widthPixels, d.heightPixels, insetTop = bar, insetBottom = bar)
    }

    /**
     * The top of the input method on the user screen (screen coordinates); null when it does not pop up. Whatever input method is for which App bullet (including the KK2KT's own float),
     * Capsules and cards are moved out of the way accordingly. It will be re-read as soon as the window changes. If the window cannot be read, it will be regarded as not popping up.
     */
    fun imeTop(): Flow<Int?> = service.windowChanges().onStart { emit(Unit) }
        .map { readImeTop() }
        .distinctUntilChanged()

    /** Enabled only for the optional fullscreen preference. No screenshots, text or app content. */
    fun fullscreenChanges(): Flow<Boolean> = flow {
        while (currentCoroutineContext().isActive) {
            // Read window size and status bar visibility to Android 11; earlier systems do not recognize full screen
            emit(if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) false else runCatching {
                val metrics = wm().currentWindowMetrics
                val windows = service.windowsOn(Display.DEFAULT_DISPLAY)
                val app = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }
                val bounds = app?.let { Rect().also(it::getBoundsInScreen) }
                val safe = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
                FullscreenApp.matches(metrics.bounds.width(), metrics.bounds.height(),
                    metrics.windowInsets.isVisible(WindowInsets.Type.statusBars()),
                    bounds?.let { AppBounds(it.left, it.top, it.right, it.bottom) },
                    safe.bottom, safe.left, safe.top, safe.right)
            }.getOrDefault(false))
            delay(500)
        }
    }.distinctUntilChanged()

    private fun readImeTop(): Int? = runCatching {
        service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { w -> Rect().also(w::getBoundsInScreen) }
            ?.takeIf { !it.isEmpty }?.top
    }.getOrNull()

    /**
     * During the execution of the self-injected gesture, all floating layers are not touched, and the position where the gesture falls on the capsule or card is also handed over to the underlying App.
     * After completion, the original touch capability of each window will be restored; panels that were not originally touchable will not be mistakenly changed to touchable. Nested gestures are only restored when the outer layer ends.
     * When the caller cancels the coroutine, it also waits for the system gesture to finish before resuming: canceling the wait will not remove the touch that has been injected into the system.
     */
    suspend fun <T> passInjectedGesturesThrough(block: suspend () -> T): T = injectedGestures.passThrough(block)

    /**
     * Temporarily hide all floating layers at this moment and return to resume action. The area screenshot is called before taking a screenshot to avoid cutting your own bars other than balls, cards, and keyboards.
     * Temporary hides and the window owner's own appearances are separated (see [OverlayWindow.setVisible]): the owner's presence during the period is changed to the hidden, and only temporary hides are removed when restored.
     * Newly added windows (freeze frames) are not in this list and will not be hidden together.
     */
    internal fun conceal(): OverlayConceal = OverlayConceal(windows.map { it.show })

    /** Wait for the hidden frame to be handed to the compositor. Even if there is no window, it will wait for two frames to give the input method time to get out of the way. */
    internal suspend fun awaitFrames() {
        val anchor = windows.firstOrNull { it.isOpen }
        if (anchor != null) anchor.awaitPresented()
        else repeat(2) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) }
            }
        }
    }

    /** Remove all floating layers (when service is disconnected). */
    fun closeAll() {
        windows.toList().forEach(OverlayWindow::close)
    }

    internal fun wm(): WindowManager = service.getSystemService(WindowManager::class.java)

    internal fun forget(window: OverlayWindow) {
        windows.remove(window)
    }

    private companion object {
        const val TAG = "UltronProOverlay"
        const val FALLBACK_INSET_DP = 24
    }
}

/**
 * The invisibleness of a floating window: whether the owner of the window should show ([want]) separate from the host's temporary hiding ([setConcealed]) is a matter of concern to the public
 * Actual Visible = The owner wants to show & not temporarily hidden. The visible image of the host during temporary hiding is recorded, and the temporary hidden is removed and displayed as the host's latest meaning.
 */
internal class OverlayShow(private val apply: (visible: Boolean) -> Unit) {
    var wanted = true
        private set
    var concealed = false
        private set
    val visible: Boolean get() = wanted && !concealed

    fun want(visible: Boolean) {
        wanted = visible
        apply(this.visible)
    }

    fun setConcealed(concealed: Boolean) {
        this.concealed = concealed
        apply(visible)
    }
}

/** Once [OverlayHost.conceal]: Immediately temporarily hide the windows in the list; [restore] only removes this layer of temporary hiding, and repeated calls will only take effect the first time. */
internal class OverlayConceal(private val targets: List<OverlayShow>) {
    private var restored = false

    init {
        targets.forEach { it.setConcealed(true) }
    }

    fun restore() {
        if (restored) return
        restored = true
        targets.forEach { it.setConcealed(false) }
    }
}

/** [OverlayHost.open] adds a window. After tearing it down and calling it again, it will do nothing. */
class OverlayWindow internal constructor(
    private val host: OverlayHost,
    private val frame: OverlayFrame,
    private val params: WindowManager.LayoutParams,
    private val owners: OverlayOwners,
    private var touchable: Boolean,
) {
    var isOpen = true
        private set

    /** The host's hidden ([setVisible]) and the host's temporary hiding ([OverlayHost.conceal]) fold together to determine the actual visibility. */
    internal val show = OverlayShow { visible ->
        if (isOpen) {
            if (!visible && frame.visibility == View.VISIBLE) hiddenAt = SystemClock.uptimeMillis()
            frame.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        }
    }

    /** The width and height (pixels) of the window at the moment; it is 0 before typesetting. */
    val width: Int get() = frame.width
    val height: Int get() = frame.height

    /** Change position. */
    fun place(placement: OverlayPlacement) {
        if (!isOpen || params.gravity == placement.gravity && params.x == placement.x && params.y == placement.y) return
        params.place(placement)
        update()
    }

    /**
     * Give [drag] when dragging is possible, and null when dragging is not possible. [handle] can only be dragged when pressed in this area (pixel coordinates in the window, such as the title bar of the card),
     * When it is null, it can be dragged wherever it is pressed; when it is empty, it cannot be dragged anywhere.
     */
    fun draggable(drag: OverlayDrag?, handle: Rect? = null) {
        if (!isOpen) return
        frame.drag = drag
        frame.handle = handle?.let(::Rect)
    }

    /**
     * [hold] can be given when long-pressed, but null can not be given: [holdMs] milliseconds are long-pressed if pressed and not moved (mutually exclusive with [draggable] dragging, the first move is dragging).
     * Long press to start with a slight vibration, and the button in the window will be cancelled.
     */
    fun holdable(hold: OverlayHold?, holdMs: Long = 400) {
        if (!isOpen) return
        frame.setHold(hold, holdMs)
    }

    /**
     * Fill the entire screen (for example, press and hold to darken the layer behind when speaking), or return to the size that wraps the content. Usually the empty window will have no size if it wraps the content.
     * It does not occupy a whole screen canvas; it will be filled when it is full (the window system that wraps the content will first be based on the width of the dialog box, and the content will not fill the entire screen).
     */
    fun setFullScreen(full: Boolean) {
        if (!isOpen) return
        val size = if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        if (params.width == size && params.height == size) return
        params.width = size
        params.height = size
        update()
    }

    /** When the keyboard can be received (see [setFocusable]), the user presses the return key; when the input method is open, the return key first closes the input method, not here. */
    fun onBack(onBack: (() -> Unit)?) {
        if (isOpen) frame.onBack = onBack
    }

    /** Call [onTouch] when you press inside the window (no matter where you press it): the caller restores transparency accordingly and reads the landing point and source of the real touch. */
    fun onTouch(onTouch: ((MotionEvent) -> Unit)?) {
        if (isOpen) frame.onTouch = onTouch
    }

    /**
     * Touch or not: only draw when not connected. Pressing on the top is equivalent to pressing on the app below (touchable in [OverlayHost.open] when created).
     * Note down the gesture while injecting, and press this to restore after injecting.
     */
    fun setTouchable(touchable: Boolean) {
        if (!isOpen || this.touchable == touchable) return
        this.touchable = touchable
        isolateInjectedGestures(host.gesturesIsolated)
    }

    /** Temporarily do not accept touch during the injection gesture; when it is finished, press the [touchable] of this window at this moment to restore it. */
    internal fun isolateInjectedGestures(isolate: Boolean) {
        if (!isOpen) return
        val flags = if (touchable && !isolate) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (flags == params.flags) return
        params.flags = flags
        update()
    }

    /** When the content size changes (capsules are replaced by cards, rearranged after screen rotation), [onResize] is called, and the caller repositions accordingly. */
    fun onResize(onResize: (() -> Unit)?) {
        if (isOpen) frame.onResize = onResize
    }

    /**
     * The entire window is displayed or hidden. Only the next layout and frame change is left for the Compose content clearance session, which may still be on the system's window canvas;
     * When closing or alternating two windows, the visibility must be explicitly switched, and empty content cannot be treated as invisible.
     */
    fun setVisible(visible: Boolean) {
        if (!isOpen) return
        show.want(visible)
    }

    /** The window currently displays: It has not been removed and has not been hidden by [setVisible]. */
    val visible: Boolean get() = isOpen && frame.visibility == View.VISIBLE

    /** The last time hidden by [setVisible] ([SystemClock.uptimeMillis]). */
    private var hiddenAt = 0L

    /**
     * It has just been hidden by [setVisible], and the system may not have removed it from the screen: the window will be set to hidden only after the typesetting after hiding it, and will be replaced after the next refresh of the synthesizer.
     * Things that are hidden for more than [GONE_SETTLE_MS], displayed, or torn down are not counted. See [awaitOverlaysGone] when you want it to be really off the screen (take a screenshot).
     */
    val settling: Boolean get() = isOpen && frame.visibility != View.VISIBLE && SystemClock.uptimeMillis() - hiddenAt < GONE_SETTLE_MS

    /** The content is changed to fill the window. Use it for full-screen freeze frames, as the measurement that wraps the content cannot reach the edge of the screen. */
    fun fillContent() {
        if (!isOpen) return
        val child = frame.getChildAt(0) ?: return
        child.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        child.requestLayout()
    }

    /**
     * Whether it can receive the keyboard: it must be opened when typing in the floating layer (the input method will pop up to face it), closed immediately when closed, and the focus returned to the app below.
     * When [showIme] is false, the window can retract the return key, but the input method is not called out yet (the freeze frame must maintain 1:1 and cannot be squeezed out of shape by the keyboard).
     */
    fun setFocusable(focusable: Boolean, showIme: Boolean = focusable) {
        if (!isOpen) return
        val flags = if (focusable) params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val mode = when {
            focusable && showIme ->
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            focusable ->
                WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            else -> WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        }
        if (flags == params.flags && params.softInputMode == mode) return
        params.flags = flags
        params.softInputMode = mode
        update()
        if (focusable) {
            frame.isFocusable = true
            frame.isFocusableInTouchMode = true
            frame.requestFocus()
        }
    }

    /** Give the hidden or newly added frame to the compositor and wait for two refreshes. */
    internal suspend fun awaitPresented() {
        if (!isOpen) return
        withTimeoutOrNull(GONE_WAIT_MS) {
            suspendCancellableCoroutine { cont ->
                frame.viewTreeObserver.registerFrameCommitCallback { if (cont.isActive) cont.resume(Unit) }
                frame.invalidate()
            }
        }
        repeat(GONE_FRAMES) {
            suspendCancellableCoroutine { cont ->
                Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) }
            }
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        frame.release()
        host.forget(this)
        runCatching { host.wm().removeViewImmediate(frame) }
        owners.destroy()
    }

    private fun update() {
        runCatching { host.wm().updateViewLayout(frame, params) }.onFailure { close() }
    }

    internal companion object {
        /** The hidden frame is handed over to the system and then waits for a few refreshes: the synthesizer replaces it at the next refresh. */
        const val GONE_FRAMES = 2
        const val GONE_WAIT_MS = 300L
        /** After using [setVisible] to hide it for so long, the system must have removed it (a few refreshes are enough, it is wider here). */
        const val GONE_SETTLE_MS = 200L
    }
}

private suspend fun nextFrame() {
    suspendCancellableCoroutine { cont -> Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) } }
}

/**
 * Several windows ([OverlayWindow.settling]) that have just been hidden by [OverlayWindow.setVisible], wait until they really come off the screen: after hiding, refresh the layout and set the window to hidden,
 * Wait for [OverlayWindow.GONE_FRAMES] more refreshes for the compositor to be replaced. Wait together once, not one by one; they have all been hidden (or shown) for a long time.
 */
suspend fun awaitOverlaysGone(windows: List<OverlayWindow?>) {
    if (windows.none { it?.settling == true }) return
    repeat(OverlayWindow.GONE_FRAMES + 1) { nextFrame() }
}

/**
 * The root of the floating window, which contains the Compose content. Press to close outside the window ([onOutside]); when dragging ([drag]), press the finger in the handle ([handle], if not, the entire window),
 * If you move past the touch threshold, the series of touches will be intercepted, and the buttons inside will be cancelled. Dragging is calculated according to screen coordinates.
 * When long-pressing ([hold]), the timer starts when pressed. If the time limit is reached without moving, the series of touches will be intercepted and handed over to [hold] (clicking and dragging are no longer valid).
 */
internal class OverlayFrame(context: Context) : FrameLayout(context) {
    var onOutside: (() -> Unit)? = null
    var onResize: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onTouch: ((MotionEvent) -> Unit)? = null
    var drag: OverlayDrag? = null
    var handle: Rect? = null
    private var hold: OverlayHold? = null
    private var holdMs = 400L
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val gesture = HoldGesture(slop.toFloat())
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var tracking = false
    private var dragging = false
    private var holding = false
    /** The cancellation that was sent to the content at the beginning of the long press: it was not systematically cancelled when it passed through [track]. */
    private var ownCancel = false
    private val holdTimer = Runnable(::holdReached)
    /** Long press and time to run the Handler of the main thread, but not View.postDelayed: The latter has to wait until the window is hung up before running. */
    private val timer = Handler(Looper.getMainLooper())

    init {
        addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) onResize?.invoke()
        }
    }

    /**
     * Change the recipient of long press ([hold] is null, long press is not possible). If the same receiver is installed again (it will be installed every time it is redrawn), nothing will change;
     * When it is replaced or removed, the ongoing long press will first notify the old one of cancellation, and the lifting after this series of touches will no longer be handed over to anyone - otherwise the old one will never wait for the end.
     */
    fun setHold(hold: OverlayHold?, holdMs: Long) {
        this.holdMs = holdMs
        if (hold === this.hold) return
        val old = this.hold
        this.hold = hold
        timer.removeCallbacks(holdTimer)
        if (holding) {
            holding = false
            tracking = false
            old?.cancel()
        }
    }

    fun release() {
        timer.removeCallbacks(holdTimer)
        hold = null
        holding = false
        drag = null
        handle = null
        onResize = null
        onOutside = null
        onBack = null
        onTouch = null
        tracking = false
        dragging = false
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            val outside = onOutside ?: return false
            outside()
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) onTouch?.invoke(e)
        return super.dispatchTouchEvent(e)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val back = onBack
        if (back != null && e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) back()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = track(e) && (dragging || holding)

    /** You can drag even if there is nothing in the content to connect to. */
    @SuppressLint("ClickableViewAccessibility") // Drags are only moving; the screen is read with the "Steve to the other side" on the capsule
    override fun onTouchEvent(e: MotionEvent): Boolean = track(e)

    /** Follow this string of touches; return true to indicate that they will continue to be collected (when dragging or long pressing is possible). */
    private fun track(e: MotionEvent): Boolean {
        if (ownCancel) return true
        val d = drag
        val h = hold
        if (d == null && h == null) {
            timer.removeCallbacks(holdTimer)
            tracking = false
            dragging = false
            holding = false
            return false
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                lastX = e.rawX
                lastY = e.rawY
                tracking = handle?.contains(e.x.toInt(), e.y.toInt()) ?: true
                dragging = false
                holding = false
                gesture.down()
                timer.removeCallbacks(holdTimer)
                if (tracking && h != null) timer.postDelayed(holdTimer, holdMs)
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                lastX = e.rawX
                lastY = e.rawY
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (holding) {
                    hold?.move(e.rawX, e.rawY)
                } else if (gesture.move(hypot(dx, dy)) == HoldGesture.Kind.Drag) {
                    timer.removeCallbacks(holdTimer)
                    if (d != null) {
                        if (!dragging) {
                            dragging = true
                            d.start()
                        }
                        d.move(dx, dy)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                timer.removeCallbacks(holdTimer)
                val up = e.actionMasked == MotionEvent.ACTION_UP
                if (holding) {
                    if (up) hold?.end(e.rawX, e.rawY) else hold?.cancel()
                } else if (dragging) d?.end(e.rawX - downX, e.rawY - downY)
                tracking = false
                dragging = false
                holding = false
            }
        }
        return tracking
    }

    /** Pressing and not moving reaches the time limit: it becomes a long press. The button being pressed inside is immediately canceled (without waiting for the next touch event), and neither tap nor double-click is valid anymore. */
    private fun holdReached() {
        val h = hold ?: return
        if (!tracking || dragging || gesture.timeout() != HoldGesture.Kind.Hold) return
        holding = true
        if (h.haptic) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        ownCancel = true
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            ownCancel = false
            cancel.recycle()
        }
        h.start(lastX, lastY)
    }
}

private fun WindowManager.LayoutParams.place(p: OverlayPlacement) {
    gravity = p.gravity
    x = p.x
    y = p.y
}

/** Compose needs to configure its own life cycle, state preservation and ViewModel host outside of Activity; it enters RESUMED when the window is added, and is destroyed when it is removed. */
internal class OverlayOwners : SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    fun start() {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        // Those that have never been started (failed before adding the window) must first enter CREATED before they can be destroyed.
        if (registry.currentState == Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.CREATED
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
