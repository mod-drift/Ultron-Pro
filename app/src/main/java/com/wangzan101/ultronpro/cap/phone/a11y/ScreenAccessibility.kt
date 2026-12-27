package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.device.SystemPackages
import com.wangzan101.ultronpro.diag.UltronProLog
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.ultronpro.core.screen.uistate.ScreenEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/** ULTRON-PRO's accessibility service: operations and events are transferred to the currently connected instance, and tasks holding old instances can be restored after reconnection. */
open class ScreenAccessibility : AccessibilityService() {
    /** Subscriber to the original event, see [addEventListener]. */
    fun interface EventListener {
        fun onEvent(service: ScreenAccessibility, event: AccessibilityEvent)
    }


    private class DisplayEvent(val displayId: Int, val event: AccessibilityEvent)


    override fun onServiceConnected() {
        super.onServiceConnected()
        // Many apps mark text controls that display results as "not important for accessibility," meaning you won't see results without reading them; The configuration file already states,
        // Here, it is supplemented again at runtime to prevent the system from continuing to use the old service configuration
        serviceInfo?.let { info ->
            if (info.flags and AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                serviceInfo = info
            }
        }
        uiEvents.incrementAndGet()
        _instance.value = this
        splash = MainSplashSkip(this) { pkg ->
            val app = application as? com.wangzan101.ultronpro.UltronProApp
            app != null && com.wangzan101.ultronpro.settings.FeatureFlags.get(this).splashSkip() &&
                app.appAccess.current().denial(pkg) == null
        }
        // Check the code and check the guide page during pairing; Record one sentence each for connecting and disconnecting, and check for 'pretend it's open but not open'
        Log.i(TAG, "accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "accessibility service unbound")
        clearInstance()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        super.onDestroy()
    }

    private fun clearInstance() {
        _instance.compareAndSet(this, null)
        overlayHost?.closeAll()
        overlayHost = null
        splash?.close()
        splash = null
    }

    /** Splash screen ads appear when users open the app themselves. */
    private var splash: MainSplashSkip? = null

    private var overlayHost: OverlayHost? = null

    /** On the home screen, tap the package where the app will open: system interface (notification bar) and desktop (including recent tasks). */
    private val launchSurfaces: Set<String> by lazy {
        val home = runCatching {
            packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)
                .mapNotNull { it.activityInfo?.packageName }
        }.getOrDefault(emptyList())
        (home + SystemPackages.SYSTEM_UI).filter { it != packageName }.toSet()
    }

    /** Host for drawing the floating layer on the user screen (only for main threads); When the service disconnects, the windows it adds are removed along with it. */
    fun overlays(): OverlayHost = overlayHost ?: OverlayHost(this).also { overlayHost = it }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (instance.value !== this) return
        // All screens share count. Events on other screens can only wait once more by clicking consecutively, without needing to query screen numbers or duplicate events.
        if (event.eventType and AndroidScreen.IGNORED_EVENTS == 0) uiEvents.incrementAndGet()
        // Only count user interactions on the main screen, leaving no text or other content; The lockback obligation is used to determine whether the user continues to use the phone
        if (event.eventType in MAIN_INTERACTIONS && displayOf(event) == Display.DEFAULT_DISPLAY) {
            mainInteractions.incrementAndGet()
            // When users tap a place on the home screen to open an app (notification bar, desktop, recent tasks): only apps opened in these places will land on the focus of the ULTRON-PRO screen.
            // Clicking back and forth in your own app doesn't count; otherwise, the app opened for tasks will be treated as if the user opened it (move to home screen, do not mute).
            if (event.eventType in MAIN_TAPS && event.packageName?.toString() in launchSurfaces) lastMainTapAt = android.os.SystemClock.uptimeMillis()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) windowChanges.tryEmit(Unit)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            windowGeneration.incrementAndGet()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && splash != null && displayOf(event) == Display.DEFAULT_DISPLAY) splash?.onWindowState()
        val app = application as? com.wangzan101.ultronpro.UltronProApp
        // Do not copy local consent fields into teaching/observers.
        if (app != null && app.appAccess.sensitiveUi && event.packageName?.toString() == app.packageName) return
        val access = app?.appAccess?.current()
        if (access != null && access.denial(event.packageName?.toString()) != null) return
        for (l in listeners) l.onEvent(this, event)
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED && notifications.subscriptionCount.value > 0) {
            val notification = event.parcelableData as? Notification
            val title = notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val body = notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            val text = listOfNotNull(title, body).joinToString(" ").ifBlank { event.text.joinToString(" ") }
            notifications.tryEmit(ScreenEvent("notification", event.packageName?.toString(), text.take(2_000)))
        }
        // If no one subscribes, they don't copy or check screen numbers—the incidents are very frequent
        if (events.subscriptionCount.value == 0) return
        val displayId = displayOf(event)
        if (displayId == Display.INVALID_DISPLAY) return
        // API 33 The system will reclaim event objects after the callback returns, and the subscriber copies one copy before asynchronously reading it
        val copy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AccessibilityEvent(event) else @Suppress("DEPRECATION") AccessibilityEvent.obtain(event)
        events.tryEmit(DisplayEvent(displayId, copy))
    }

    override fun onInterrupt() = Unit

    /** Specify the window on the screen; The screen is empty when there is no window (or none). */
    fun windowsOn(displayId: Int): List<AccessibilityWindowInfo> {
        val service = instance.value ?: return emptyList()
        // getWindowsOnAllDisplays is only available starting from Android 11; Earlier systems only had the home screen getWindows version.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return service.windowsOnAllDisplays[displayId].orEmpty()
        if (displayId != Display.DEFAULT_DISPLAY) return emptyList()
        @Suppress("DEPRECATION")
        val main = service.windows
        return main.orEmpty()
    }

    /** Make a single-finger gesture along [path] on the designated screen; Returns true upon completion; returns false when canceled or unable to be sent (also press true when the system does not respond for a long time, see [[dispatch]). */
    suspend fun gesture(displayId: Int, path: Path, durationMs: Long): Boolean {
        return gesture(displayId, listOf(path), durationMs)
    }

    suspend fun gesture(displayId: Int, paths: List<Path>, durationMs: Long): Boolean =
        dispatch(displayId, paths.map { GestureDescription.StrokeDescription(it, 0, durationMs.coerceAtLeast(1)) })

    /** Continue [count] down on the same point (several strokes in a single gesture): hold [holdMs] each time, with [gapMs] between the two strokes. */
    suspend fun taps(displayId: Int, x: Float, y: Float, count: Int, holdMs: Long, gapMs: Long): Boolean {
        val at = Path().apply { moveTo(x, y) }
        return dispatch(displayId, (0 until count).map { i -> GestureDescription.StrokeDescription(at, i * (holdMs + gapMs), holdMs.coerceAtLeast(1)) })
    }

    private suspend fun dispatch(displayId: Int, strokes: List<GestureDescription.StrokeDescription>): Boolean {
        val service = instance.value ?: return false
        // Gesture Specifier Screen requires Android 11; Earlier only on the home screen
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) builder.setDisplayId(displayId)
        else if (displayId != Display.DEFAULT_DISPLAY) return false
        val gesture = builder
            .apply { strokes.forEach(::addStroke) }
            .build()
        suspend fun send(): Boolean {
            // The system does not guarantee a guaranteed response (after sending a gesture, the service is rebound, the target virtual screen disappears): after adding a buffer to the entire gesture, it will be treated as sent,
            // After the action was completed, the screen was verified; If not pressed, failure will cause the caller to rechannel and inject again
            val waitMs = gestureResultWaitMs(strokes.map { it.startTime to it.duration })
            val result = awaitSystemCallback(waitMs) { done ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) { done(true) }

                    override fun onCancelled(gestureDescription: GestureDescription) { done(false) }
                }
                if (!service.dispatchGesture(gesture, callback, null)) done(false)
            }
            if (result != null) return result
            // After waiting for the remaining balance and still no response: first check if the service was rebound or cleared during this period—if this gesture was actually lost by the system,
            // Failure report and have the caller switch channels to try again, rather than treating it as already sent or not just looking at the screen (if the screen doesn't change, 'click but can't roll' will be silenced as OK)
            if (instance.value !== service) {
                UltronProLog.w(TAG, "gesture dropped: accessibility service disconnected while dispatching")
                return false
            }
            UltronProLog.w(TAG, "gesture result not reported within $waitMs ms; continuing as delivered")
            return true
        }
        // Injection involves operating other apps on the user screen, not operating ULTRON-PRO's own floating layer; All single point, double-click, and drag are uniformly isolated
        return service.overlayHost?.passInjectedGesturesThrough { send() } ?: send()
    }

    /** The result of capturing a user's screen (main screen): the screen, or the screen has an anti-screenshot window, or the screenshot cannot be captured (error code). */
    sealed interface MainShot {
        class Ok(val bitmap: Bitmap) : MainShot
        data object Secure : MainShot
        data class Failed(val code: Int) : MainShot
    }

    /**
     * Take a screenshot of the main screen (the screen the user is looking at, including ULTRON-PRO's own floating layer: whether to hide it is up to the caller). The system restricts the two screenshots to be at least a short interval,
     * If it's too fast, wait one second before taking another cut. The screen is a software bitmap (can read pixels and encode).
     */
    suspend fun takeMainScreenshot(): MainShot {
        val first = screenshotOnce()
        if (first !is MainShot.Failed || first.code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) return first
        kotlinx.coroutines.delay(SCREENSHOT_INTERVAL_MS)
        return screenshotOnce()
    }

    private suspend fun screenshotOnce(): MainShot {
        val service = instance.value ?: return MainShot.Failed(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        // takeScreenshot was only available starting from Android 11; Earlier systems treated it as impossible, preventing the capsule's screenshot path from crashing.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
        // The system does not guarantee a guaranteed response: once the margin is exceeded, it will be processed as 'no interception'
        val shot = awaitSystemCallback(SYSTEM_CALLBACK_GRACE_MS) { done ->
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bitmap = runCatching {
                        result.hardwareBuffer.use { buffer ->
                            val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return@runCatching null
                            hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
                        }
                    }.getOrNull()
                    val shot: MainShot = bitmap?.let(MainShot::Ok) ?: MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                    // Scenes that arrived without waiting (after the time limit had passed) were unused, so I returned them immediately
                    if (!done(shot)) (shot as? MainShot.Ok)?.bitmap?.recycle()
                }

                override fun onFailure(errorCode: Int) {
                    // There is an anti-screenshot window on the screen: from Android 14 onward, there is a dedicated error code; Earlier systems are captured as black, which can be judged by the caller by looking at the screen
                    val secure = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                    done(if (secure) MainShot.Secure else MainShot.Failed(errorCode))
                }
            })
        }
        if (shot != null) return shot
        UltronProLog.w(TAG, "screenshot result not reported within $SYSTEM_CALLBACK_GRACE_MS ms")
        return MainShot.Failed(SHOT_TIMED_OUT)
    }

    /**
     * Accessibility events occurring on the specified screen. Channels are retained across instances, and only the currently connected service publishes events.
     */
    fun eventsFor(displayId: Int): Flow<AccessibilityEvent> =
        events.filter { it.displayId == displayId }.map { it.event }

    fun notificationEvents(): Flow<ScreenEvent> = notifications

    /** Signal of window change (see [windowChanges]); Channel is reserved for cross-service instances. */
    fun windowChanges(): Flow<Unit> = windowChanges

    /**
     * The screen where the event is located. API 33 events come with their own screen numbers; Earlier systems searched each screen window by event window number,
     * If it cannot be found (such as notification events without window numbers), discard it.
     */
    fun displayOf(event: AccessibilityEvent): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return event.displayId
        val windowId = event.windowId
        if (windowId == -1) return Display.INVALID_DISPLAY
        // Starting from Android 11, there is a "window for each screen"; Earlier systems only had one home screen, and you could only find it there.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            val main = windows
            return if (main.any { it.id == windowId }) Display.DEFAULT_DISPLAY else Display.INVALID_DISPLAY
        }
        val all = windowsOnAllDisplays
        for (i in 0 until all.size()) {
            if (all.valueAt(i).any { it.id == windowId }) return all.keyAt(i)
        }
        return Display.INVALID_DISPLAY
    }

    companion object {
        private const val EVENT_BUFFER = 64
        /** The system requires a one-second interval between two screenshots (one second in the original Android version). */
        private const val SCREENSHOT_INTERVAL_MS = 1_000L
        /** Code used when not waiting for screenshot results: the system does not have a timeout error code, separate from its own error code, and the log shows no response. */
        private const val SHOT_TIMED_OUT = -1

        // Maintain hot stream: The caller uses UNDISPATCHED to subscribe before operating, avoiding introducing an asynchronous subscription window for service switches.
        // Events are for observation only; subscribers cannot handle the oldest, and the oldest one is discarded on the way to the event, so system callbacks are not blocked
        private val events = MutableSharedFlow<DisplayEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        /** The window changes (add, remove, move, including popping up and closing the input method): it's just a signal; the subscriber reads the window themselves. */
        private val windowChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val uiEvents = java.util.concurrent.atomic.AtomicLong()
        internal fun uiRevision(): Long? = if (instance.value == null) null else uiEvents.get()

        private val windowGeneration = java.util.concurrent.atomic.AtomicLong()

        /** Each time a window is added, removed, or page changed, it adds one (any screen counts); It is only used to determine whether the window has changed since the last time; the value itself has no meaning. */
        fun windowGeneration(): Long = windowGeneration.get()

        /** Number of times users have interacted on the main screen (click, long press, scroll, text change, touch start); No details of the incident are kept, only counted the times. */
        private val mainInteractions = java.util.concurrent.atomic.AtomicLong()
        private val MAIN_INTERACTIONS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED, AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )

        /** Current count of home screen interactions; It is only used to determine whether the user has touched the home screen since the last time; the value itself has no meaning. */
        fun mainInteractionCount(): Long = mainInteractions.get()

        private val MAIN_TAPS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED, AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )


        /** The last time a user tapped the notification bar, desktop, or recent tasks on the home screen (uptime milliseconds); Never tapped to 0. */
        @Volatile var lastMainTapAt = 0L
            private set
        private val notifications = MutableSharedFlow<ScreenEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        private val listeners = java.util.concurrent.CopyOnWriteArrayList<EventListener>()

        /**
         * Subscribe to original events (call tags, learn ULTRON-PRO, and other functions registered separately): Filtered out by app access list and invalidated by the app access list, synchronously invoked on the system callback thread,
         * After the event object returns from a callback, it may be reclaimed and must be read in the callback.
         */
        fun addEventListener(listener: EventListener) { listeners += listener }

        private const val TAG = "UltronProA11y"
        private val _instance = MutableStateFlow<ScreenAccessibility?>(null)
        /** Connected service instances; Null when the service is not open or disconnected. */
        val instance: StateFlow<ScreenAccessibility?> = _instance.asStateFlow()
    }
}
