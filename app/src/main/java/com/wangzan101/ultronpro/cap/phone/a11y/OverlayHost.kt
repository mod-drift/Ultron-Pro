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
 * Where to place the floating layer window: [gravity] is combined with [[android.view.Gravity], where [x]/[y] are pixels from that edge.
 * Coordinates are counted as the entire screen (including the status bar, notch, and bottom gesture bars), and which ones should be avoided by the caller pressing [OverlayArea].
 */
data class OverlayPlacement(val gravity: Int, val x: Int = 0, val y: Int = 0)

/** The current width and height of the screen (in the current orientation), and the pixels occupied by the status bar, notch, navigation bar, or gesture bar. */
data class OverlayArea(
    val width: Int, val height: Int,
    val insetLeft: Int = 0, val insetTop: Int = 0, val insetRight: Int = 0, val insetBottom: Int = 0,
    /** How high is the gesture area at the bottom of the screen that the system will definitely capture (swipe up back to the desktop area; gesture navigation is higher than the navigation bar); 0 when not read. */
    val gestureBottom: Int = 0,
)

/**
 * Drag window: After pressing and moving your finger past the system's touch threshold, the button is canceled and will no longer be treated as a tap.
 * You can drag only one piece inside the window (handle, see [OverlayWindow.draggable]), while sliding elsewhere is still handed over to the content inside (for example, scrolling).
 * [move]/[[end] shows how many pixels the finger has moved on the screen since pressing (calculated by screen coordinates, so the window doesn't shake as you move your finger).
 */
interface OverlayDrag {
    fun start()
    fun move(dx: Float, dy: Float)
    fun end(dx: Float, dy: Float)
}

/**
 * Long press: After pressing and holding without moving (without moving past the touch threshold), holding the full HoldM counts as long press. Moving past the threshold first is called dragging; after that, it is no longer considered a long press (see [HoldGesture]).
 * After long-pressing to start, the window does not drag along; the position of your finger on the screen (screen coordinates) is assigned here; The button currently pressed in the window will be canceled, and clicking it will no longer be valid.
 */
interface OverlayHold {
    fun start(rawX: Float, rawY: Float)
    fun move(rawX: Float, rawY: Float)
    fun end(rawX: Float, rawY: Float)
    /** The system has taken away this string of touches (such as when a window is opened, or a call is coming in): this long press doesn't count. */
    fun cancel()
    /** Long press to give a light shake when it is established; It just means the receiver who long-presses and does nothing is set to false, so it doesn't vibrate. */
    val haptic: Boolean get() = true
}

/**
 * A string of touches counts whether to click, drag, or long press (pure logic, clock is handled by the caller): [down] followed by [Kind.Tap] (possibly a tap);
 * If the finger is more than [slopPx] from the pressed point, it is [Kind.Drag]; Or is the point at Tap ([timeout]) [Kind.Hold]. Drag or hold to set the button and then press again; repeat the next [down].
 */
class HoldGesture(private val slopPx: Float) {
    enum class Kind { Tap, Drag, Hold }

    var kind = Kind.Tap
        private set

    fun down(): Kind {
        kind = Kind.Tap
        return kind
    }

    /** The finger is now [dist] pixels away from the pressed point. */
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
 * Drawing a floating layer on the user's screen (home screen) through accessibility services: the window type is an accessible floating layer and does not require the "Show above other applications" permission.
 * Focus on the mechanism: add windows, change positions, drag, toggle whether the keyboard can be received, remove windows; What is drawn is determined by the Compose content provided by the caller.
 * The window is only as large as the content; everything else is handled as usual by the app below.
 * When the service disconnects, [ScreenAccessibility] is set to [closeAll], and the window is removed accordingly. Only used on the main thread.
 */
class OverlayHost internal constructor(private val service: ScreenAccessibility) {
    private val windows = mutableListOf<OverlayWindow>()
    private val injectedGestures = InjectedGestures { isolate ->
        forEachGestureWindow(windows.toList()) { it.isolateInjectedGestures(isolate) }
    }

    /** Injecting gesture: At this point, all windows temporarily do not touch (see [OverlayWindow.isolateInjectedGestures]). */
    internal val gesturesIsolated: Boolean get() = injectedGestures.isolated

    /**
     * Add a floating window that encloses the content size. Places that don't grab focus or can't be accessed can be handled by the app below;
     * [onOutside] When given, pressing outside the window will notify you (for storing cards). When [touchable] is false, the window draws only and does not touch (pressing on top is equivalent to pressing on the app below).
     * [allowOffscreen] When set to true, the window can be placed outside the screen, and the system will no longer clamp it back into the screen; Only use the window that needs to be partially exposed outside the screen (capsule edge application); other layers retain this layer of protection.
     * If it cannot be added (service is disconnected, system does not allow it), it returns null, without throwing an error.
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
                // When applying the capsule edge, move the entire window out to leave only a semicircle; the system should not snap it back into the screen
                (if (allowOffscreen) WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS else 0) or
                (if (touchable && !injectedGestures.isolated) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
                (if (secure) WindowManager.LayoutParams.FLAG_SECURE else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Arrange the window as a whole screen to prevent the system from pushing the window into the status bar or navigation bar; avoid where to avoid it and let the caller press area().
            // fitInsetsTypes is only available starting from Android 11; Earlier systems didn't have this; windows were arranged as a whole screen.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            // To extend the notch, use ALWAYS (from Android 11 onwards); Earlier systems used SHORT_EDGES, and you could also draw the notch area in portrait mode.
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
            // When the service is disconnected, the window token is invalid, or the system does not allow such windows: assuming there is no floating layer
            UltronProLog.w(TAG, "overlay unavailable", e)
            owners.destroy()
            null
        }
    }

    /** At this moment, the screen size and the parts of the screen taken up by the system bar and notch (which change after the screen is rotated). If unreadable, the displayed dimensions are reverted, with a typical height for the status bar at the top and bottom. */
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
     * The top of the input method on the user screen (screen coordinates); Null when not popped up. No matter which app the input method is directed at (including ULTRON-PRO's own floating layer),
     * Capsules and cards are stepped aside accordingly. The window changes and reloads; if the window is unreadable, it is assumed it did not pop up.
     */
    fun imeTop(): Flow<Int?> = service.windowChanges().onStart { emit(Unit) }
        .map { readImeTop() }
        .distinctUntilChanged()

    /** Enabled only for the optional fullscreen preference. No screenshots, text or app content. */
    fun fullscreenChanges(): Flow<Boolean> = flow {
        while (currentCoroutineContext().isActive) {
            // Reading window size and status bar visibility are on Android 11; Earlier systems do not recognize full screen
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
     * During the execution of the self-injection gesture, all floats are kept untouched, and the position of the gesture landing on the capsule or card is also assigned to the app below.
     * After finishing, restore whether each window could connect to touch as originally before; Panels that were originally touchless will not be mistakenly converted to touchable. Nested gestures only resume when the outer layer ends.
     * When the caller cancels the coroutine, it also waits for the system gesture to finish before resuming: canceling the wait does not remove the touch already injected into the system.
     */
    suspend fun <T> passInjectedGesturesThrough(block: suspend () -> T): T = injectedGestures.passThrough(block)

    /**
     * Temporarily hide all floating layers at this moment and return to the recovery action. Region screenshots are called before screenshots to avoid cropping your own bars besides balls, cards, or keyboards.
     * Temporary hiding and the window owner's visible and hidden are stacked separately (see [OverlayWindow.setVisible]): while hiding, the owner still changes the visible or hidden windows; when restored, only temporary hiding is removed.
     * Newly added windows (frozen frames) are not included in this list and will not be hidden together.
     */
    internal fun conceal(): OverlayConceal = OverlayConceal(windows.map { it.show })

    /** Wait for the hidden frame to hand over to the synthesizer. If there is no window, wait idly for two frames to give the input method time to make way. */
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
 * The visibility of a floating window: whether the window owner should display ([want]) and the host's temporary hide ([[setConcealed]) are recorded separately,
 * Actually visible = the owner wants to show && is not temporarily hidden. During temporary hiding, the owner's changes to reveal or hide will still be recorded. After removing the temporary hiding, display according to the owner's latest instructions.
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

/** Once [OverlayHost.conceal]: Immediately and temporarily hide the window from the list; [restore] Only removes this temporary hiding; repeated calls only take effect the first time. */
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

/** A window added by [OverlayHost.open]. After removing it, call it back and do nothing. */
class OverlayWindow internal constructor(
    private val host: OverlayHost,
    private val frame: OverlayFrame,
    private val params: WindowManager.LayoutParams,
    private val owners: OverlayOwners,
    private var touchable: Boolean,
) {
    var isOpen = true
        private set

    /** The host's visibility ([setVisible]) and the host's temporary concealment ([[OverlayHost.conceal]) are stacked together to determine actual visibility. */
    internal val show = OverlayShow { visible ->
        if (isOpen) {
            if (!visible && frame.visibility == View.VISIBLE) hiddenAt = SystemClock.uptimeMillis()
            frame.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        }
    }

    /** The current width and height of the window (in pixels); Before formatting, it is 0. */
    val width: Int get() = frame.width
    val height: Int get() = frame.height

    /** Change positions. */
    fun place(placement: OverlayPlacement) {
        if (!isOpen || params.gravity == placement.gravity && params.x == placement.x && params.y == placement.y) return
        params.place(placement)
        update()
    }

    /**
     * If you can drag, give [drag], but not null. [handle] is only dragged when pressed in this area (pixel coordinates inside the window, such as the card's title bar),
     * When null, you can drag wherever you press it; When it's empty, you can't drag anywhere.
     */
    fun draggable(drag: OverlayDrag?, handle: Rect? = null) {
        if (!isOpen) return
        frame.drag = drag
        frame.handle = handle?.let(::Rect)
    }

    /**
     * If you can hold it, give [hold]; if not, null: holding down [holdMs] milliseconds is a long press (which is mutually exclusive to [draggable]'s drag; if you move first, you drag).
     * Long press to start, then tap lightly to cancel the button in the window.
     */
    fun holdable(hold: OverlayHold?, holdMs: Long = 400) {
        if (!isOpen) return
        frame.setHold(hold, holdMs)
    }

    /**
     * Cover the entire screen (for example, press and hold the layer behind the back while speaking), or return to the size that wraps the content. Normally open windows enclose the content, so it has no size,
     * It doesn't occupy a single canvas of the entire screen; Only fill the space when it needs to be filled (the system will first measure the width of the dialog box when the content is enclosed, so even if the content is filled, it won't reach the full screen).
     */
    fun setFullScreen(full: Boolean) {
        if (!isOpen) return
        val size = if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        if (params.width == size && params.height == size) return
        params.width = size
        params.height = size
        update()
    }

    /** When the keyboard can be received (see [setFocusable]), the user presses the back key; When the input method is open, the back key will temporarily close the input method, but that's not it. */
    fun onBack(onBack: (() -> Unit)?) {
        if (isOpen) frame.onBack = onBack
    }

    /** When pressed inside the window (regardless of where it is pressed), adjust [onTouch]: the caller restores transparency and reads the landing point and source of the real touch. */
    fun onTouch(onTouch: ((MotionEvent) -> Unit)?) {
        if (isOpen) frame.onTouch = onTouch
    }

    /**
     * Touch connection: When not connected, only draw; pressing on top is equivalent to pressing on the app below (touchable at creation [OverlayHost.open].
     * When injecting, record it first; after injection, press Resume.
     */
    fun setTouchable(touchable: Boolean) {
        if (!isOpen || this.touchable == touchable) return
        this.touchable = touchable
        isolateInjectedGestures(host.gesturesIsolated)
    }

    /** Temporarily do not accept touch during gesture insertion; At the end, press [touchable] at this moment in this window to resume. */
    internal fun isolateInjectedGestures(isolate: Boolean) {
        if (!isOpen) return
        val flags = if (touchable && !isolate) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (flags == params.flags) return
        params.flags = flags
        update()
    }

    /** When the content size changes (capsules are replaced with cards, rearranged after screen rotation), the [onResize] is adjusted, and the caller repositions accordingly. */
    fun onResize(onResize: (() -> Unit)?) {
        if (isOpen) frame.onResize = onResize
    }

    /**
     * The entire window is shown or hidden. Clearing only Compose content will wait for the next layout and frame change; old frames may still remain on the system window canvas;
     * When closing or alternating, visibility must be explicitly switched; empty content cannot be treated as no longer visible.
     */
    fun setVisible(visible: Boolean) {
        if (!isOpen) return
        show.want(visible)
    }

    /** The window now displayed: not removed yet, nor hidden by [setVisible]. */
    val visible: Boolean get() = isOpen && frame.visibility == View.VISIBLE

    /** The last time it was hidden by [setVisible] ([[SystemClock.uptimeMillis]). */
    private var hiddenAt = 0L

    /**
     * It was just hidden by [setVisible], and the system probably hasn't removed it from the screen yet: only after hiding did the formatting set the window to hide, and the synthesizer was refreshed on the next refresh.
     * Items that are hidden beyond [GONE_SETTLE_MS], are visible, or have been removed do not count. You want it to be seen when it's really not on the screen (screenshot).
     */
    val settling: Boolean get() = isOpen && frame.visibility != View.VISIBLE && SystemClock.uptimeMillis() - hiddenAt < GONE_SETTLE_MS

    /** The content was changed to fill the windows. Use it for full-screen frame freeze; the content wrapped cannot reach the edge of the screen. */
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
     * Can you receive the keyboard: You need to open it while typing in the floating layer (the input method will pop up to point at it), and close immediately when you close it, returning focus to the app below.
     * When [showIme] is false, the window can retract the back key, but the input method is not called up (freeze frames must maintain a 1:1 ratio, so they cannot be distorted by keyboard compression).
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

    /** Hide or give the newly added frame to the synthesizer, then wait for two more refreshes. */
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
        /** The hidden frame is handed over to the system and then waits for a few refreshes: the synthesizer will only be replaced on the next refresh. */
        const val GONE_FRAMES = 2
        const val GONE_WAIT_MS = 300L
        /** After hiding it with [setVisible] for so long, the system must have removed it (a few refreshes are enough, it's a bit wider here). */
        const val GONE_SETTLE_MS = 200L
    }
}

private suspend fun nextFrame() {
    suspendCancellableCoroutine { cont -> Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) } }
}

/**
 * Several windows that were just hidden by [[OverlayWindow.setVisible]] ([[OverlayWindow.settling]), wait until they actually come down from the screen: after hiding, the refresh layout sets the window to hidden,
 * Wait for [OverlayWindow.GONE_FRAMES] refreshers to refresh the synthesizer and replace it. Wait together, not wait one by one; All have long been hidden (or displayed) and are not yet in use.
 */
suspend fun awaitOverlaysGone(windows: List<OverlayWindow?>) {
    if (windows.none { it?.settling == true }) return
    repeat(OverlayWindow.GONE_FRAMES + 1) { nextFrame() }
}

/**
 * The root of the floating layer window contains the Compose content. Press outside the window ([onOutside]); When you can drag ([[drag]) your finger presses into the handle ([handle]; if not, the entire window)
 * Move past the touch threshold to cut off the chain of touches, and the buttons inside will be canceled. Drag to calculate screen coordinates.
 * When you can hold ([hold]), pressing starts the timing; if the inactive time limit is full, the chain of touches is cut off and handed over to [hold] (tapping and dragging no longer apply).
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
    /** The cancel sent to the content by long-pressing at the start is not considered a system cancel when it passes [track]. */
    private var ownCancel = false
    private val holdTimer = Runnable(::holdReached)
    /** Long press the Handler that runs the timer on the main thread, not View.postDelayed: the latter waits for the window to be hung before running. */
    private val timer = Handler(Looper.getMainLooper())

    init {
        addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) onResize?.invoke()
        }
    }

    /**
     * Change the receiver to long-press ([hold] is null, so you cannot hold long). If the same receiver installs again (each time you redraw, it will be installed), nothing changes;
     * When replacing or removing the device, the ongoing long press first notifies the old one to cancel; after this string of touches, the lift is no longer given to anyone—otherwise, the old one will never be finished.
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

    /** You can also drag where there is nothing in the content to connect to. */
    @SuppressLint("ClickableViewAccessibility") // Dragging is just moving position; When reading the screen, use the capsule "Move to the Other Side"
    override fun onTouchEvent(e: MotionEvent): Boolean = track(e)

    /** Follow this string of touches; Returning true means you need to continue collecting (when you can drag or hold it). */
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

    /** If the time limit is not reached, it becomes a long press. The button you are pressing inside will immediately be canceled (without waiting for the next touch event), and tapping or double-clicking will no longer work. */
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

/** Compose requires its own lifecycle, state hold, and ViewModel hosts outside of Activity; Window enters RESUMED when added and destroyed when removed. */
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
        // Never started (failed before adding a window) must first enter CREATED before destroying
        if (registry.currentState == Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.CREATED
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
