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

/** Accessibility service of ULTRON-PRO: operations and events are transferred to the currently connected instance, and tasks holding old instances can also be restored after reconnection. */
open class ScreenAccessibility : AccessibilityService() {
    /** The subscriber of the original event, see [addEventListener]. */
    fun interface EventListener {
        fun onEvent(service: ScreenAccessibility, event: AccessibilityEvent)
    }


    private class DisplayEvent(val displayId: Int, val event: AccessibilityEvent)


    override fun onServiceConnected() {
        super.onServiceConnected()
        // A number of Apps have marked the text control showing the results as "not important for accessibility" and cannot see the results without reading it; the profile document has already stated that the results are not important for the public
        // Here, press runback to prevent the system from following the old service configuration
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
        // Read it with the code and tick the guide page; read it with the lines and split it, "but it's open, but it's not open."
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

    /** Display the opening screen advertisement when the user opens the app. */
    private var splash: MainSplashSkip? = null

    private var overlayHost: OverlayHost? = null

    /** Clicking on the home screen will open the package where the App is located: system interface (notification bar) and desktop (including recent tasks). */
    private val launchSurfaces: Set<String> by lazy {
        val home = runCatching {
            packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)
                .mapNotNull { it.activityInfo?.packageName }
        }.getOrDefault(emptyList())
        (home + SystemPackages.SYSTEM_UI).filter { it != packageName }.toSet()
    }

    /** The host used to draw floating layers on the user screen (only used in the main thread); when the service is disconnected, the window it added will be removed together. */
    fun overlays(): OverlayHost = overlayHost ?: OverlayHost(this).also { overlayHost = it }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (instance.value !== this) return
        // All screens are counted together. Other screens do not require searching for screen numbers or copying events for which they are subject to a maximum of one consecutive click.
        if (event.eventType and AndroidScreen.IGNORED_EVENTS == 0) uiEvents.incrementAndGet()
        // Only users on the main screen interact, without leaving text, etc.; the lockback obligation determines whether the user has continued to use the phone
        if (event.eventType in MAIN_INTERACTIONS && displayOf(event) == Display.DEFAULT_DISPLAY) {
            mainInteractions.incrementAndGet()
            // Users have a point on the main screen where App can be opened (notification bar, desktop, recent task): only the only space open App will be on the focus ULTRON-PRO screen.
            // The user does not count in his App, otherwise the App that is opened at this time will be used as a user (move to the main screen, silence)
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
        // No sign of copying, no screen number, no sign of a subscription. It's very secret
        if (events.subscriptionCount.value == 0) return
        val displayId = displayOf(event)
        if (displayId == Display.INVALID_DISPLAY) return
        // API 33 The following system will recycle the event object after the callback returns, and the subscriber will make a copy before asynchronously reading it.
        val copy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AccessibilityEvent(event) else @Suppress("DEPRECATION") AccessibilityEvent.obtain(event)
        events.tryEmit(DisplayEvent(displayId, copy))
    }

    override fun onInterrupt() = Unit

    /** Specifies the window on the screen; it is an empty list when there is no window on the screen (or does not exist). */
    fun windowsOn(displayId: Int): List<AccessibilityWindowInfo> {
        val service = instance.value ?: return emptyList()
        // getWindowsOnAllDisplays is only available since Android 11; earlier systems only have getWindows for the home screen.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return service.windowsOnAllDisplays[displayId].orEmpty()
        if (displayId != Display.DEFAULT_DISPLAY) return emptyList()
        @Suppress("DEPRECATION")
        val main = service.windows
        return main.orEmpty()
    }

    /** Make a single-finger gesture along [path] on the specified screen; returns true when completed, false when canceled or unable to be sent (also press true when the system does not respond, see [dispatch]). */
    suspend fun gesture(displayId: Int, path: Path, durationMs: Long): Boolean {
        return gesture(displayId, listOf(path), durationMs)
    }

    suspend fun gesture(displayId: Int, paths: List<Path>, durationMs: Long): Boolean =
        dispatch(displayId, paths.map { GestureDescription.StrokeDescription(it, 0, durationMs.coerceAtLeast(1)) })

    /** Connect [count] dots on the same point (several strokes in one gesture): press [holdMs] each time, and space [gapMs] between two dots. */
    suspend fun taps(displayId: Int, x: Float, y: Float, count: Int, holdMs: Long, gapMs: Long): Boolean {
        val at = Path().apply { moveTo(x, y) }
        return dispatch(displayId, (0 until count).map { i -> GestureDescription.StrokeDescription(at, i * (holdMs + gapMs), holdMs.coerceAtLeast(1)) })
    }

    private suspend fun dispatch(displayId: Int, strokes: List<GestureDescription.StrokeDescription>): Boolean {
        val service = instance.value ?: return false
        // Handprinting screens to Android 11; earlier only on the main screen
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) builder.setDisplayId(displayId)
        else if (displayId != Display.DEFAULT_DISPLAY) return false
        val gesture = builder
            .apply { strokes.forEach(::addStroke) }
            .build()
        suspend fun send(): Boolean {
            // The system does not guarantee a certain echo (post-portal service is re-linked, target virtual screen is missing): after the whole gesture is added to the rest of the text, the whole gesture is processed as already distributed
            // Whether or not to check the image after action; failure to press failure will cause the caller to switch channel to re-injection
            val waitMs = gestureResultWaitMs(strokes.map { it.startTime to it.duration })
            val result = awaitSystemCallback(waitMs) { done ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) { done(true) }

                    override fun onCancelled(gestureDescription: GestureDescription) { done(false) }
                }
                if (!service.dispatchGesture(gesture, callback, null)) done(false)
            }
            if (result != null) return result
            // The last time I saw the news, I was told that the service had been re-tagged to / during the period – if it was, the gesture was lost by the system
            // The failure of the report allowed the caller to try again, not as a "go-go" and "go-go" image
            if (instance.value !== service) {
                UltronProLog.w(TAG, "gesture dropped: accessibility service disconnected while dispatching")
                return false
            }
            UltronProLog.w(TAG, "gesture result not reported within $waitMs ms; continuing as delivered")
            return true
        }
        // The injection is done on the user screen. App,Not Operation UltronPro Your own float.;All single points, double-click and drag in unified isolation
        return service.overlayHost?.passInjectedGesturesThrough { send() } ?: send()
    }

    /** Intercept the result of a user screen (main screen): a screen, or screen-proof window, or not (microcode). */
    sealed interface MainShot {
        class Ok(val bitmap: Bitmap) : MainShot
        data object Secure : MainShot
        data class Failed(val code: Int) : MainShot
    }

    /**
     * The system limits the two screens to at least a few minutes apart, and the screen that the user looks at includes the ULTRON-PRO's own float: Should we hide from the caller?
     * If it is too fast, wait for one second and then intercept again. The picture is a software bitmap (can read pixels and codes).
     */
    suspend fun takeMainScreenshot(): MainShot {
        val first = screenshotOnce()
        if (first !is MainShot.Failed || first.code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) return first
        kotlinx.coroutines.delay(SCREENSHOT_INTERVAL_MS)
        return screenshotOnce()
    }

    private suspend fun screenshotOnce(): MainShot {
        val service = instance.value ?: return MainShot.Failed(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        // takeScreenshot is only available from the Anjo 11; earlier systems are not allowed to cut off the screen path of the capsule.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
        // The system doesn't guarantee a sound response: after the rest of the time, it's not gonna be able to intercept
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
                    // The images arrived after the deadline are not used. Return them now
                    if (!done(shot)) (shot as? MainShot.Ok)?.bitmap?.recycle()
                }

                override fun onFailure(errorCode: Int) {
                    // Screen screen screens: Anzor 14 has a special error code; earlier systems are blacked out and the caller will judge the image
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
     * Accessibility events that occur on the specified screen. Channels are retained across instances, and only the currently connected service publishes events.
     */
    fun eventsFor(displayId: Int): Flow<AccessibilityEvent> =
        events.filter { it.displayId == displayId }.map { it.event }

    fun notificationEvents(): Flow<ScreenEvent> = notifications

    /** Signal that the window has changed (see [windowChanges]); the channel is retained across service instances. */
    fun windowChanges(): Flow<Unit> = windowChanges

    /**
     * The screen where the event is located. Starting from API 33, the event comes with its own screen number; in earlier systems, it is searched in each screen window according to the window number of the event.
     * If it cannot be found (such as a notification event without a window number), it will be discarded.
     */
    fun displayOf(event: AccessibilityEvent): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return event.displayId
        val windowId = event.windowId
        if (windowId == -1) return Display.INVALID_DISPLAY
        // Anzor 11 has "windows of screens" from the beginning; the earlier system is only one single screen, only one in the main screen.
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
        /** The system required interval between two screenshots (the original Android version is one second). */
        private const val SCREENSHOT_INTERVAL_MS = 1_000L
        /** The code used when the screenshot result cannot be waited for: the system does not have a timeout error code, which is separate from its own error code. It can be seen in the log that there is no response. */
        private const val SHOT_TIMED_OUT = -1

        // Maintain hot flow: The caller uses UNDISPATCHED to subscribe first and then operate. Do not introduce an asynchronous subscription window due to service switching.
        // Events are only used for observation. If the subscriber cannot handle it, the oldest one will be discarded without blocking the system callback.
        private val events = MutableSharedFlow<DisplayEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        /** The window has changed (added, removed, moved, including input method pop-up and collapse): it is just a signal, the subscriber can read the window by himself. */
        private val windowChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val uiEvents = java.util.concurrent.atomic.AtomicLong()
        internal fun uiRevision(): Long? = if (instance.value == null) null else uiEvents.get()

        private val windowGeneration = java.util.concurrent.atomic.AtomicLong()

        /** The value itself does not mean that every time a window is added, removed, page changed once (any screen is counted); it is used only to determine that the window has remained unchanged since the last time. */
        fun windowGeneration(): Long = windowGeneration.get()

        /** The number of times the user has moved their hands on the home screen (click, long press, scroll, change word, touch to start); no event content is retained, only the number of times is counted. */
        private val mainInteractions = java.util.concurrent.atomic.AtomicLong()
        private val MAIN_INTERACTIONS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED, AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )

        /** Current count of main screen interaction; value does not mean anything but to judge that "the screen has not been moved since last time". */
        fun mainInteractionCount(): Long = mainInteractions.get()

        private val MAIN_TAPS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED, AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )


        /** The last time the user clicked on the notification bar, desktop or recent tasks on the home screen (uptime milliseconds); if not clicked, it is 0. */
        @Volatile var lastMainTapAt = 0L
            private set
        private val notifications = MutableSharedFlow<ScreenEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        private val listeners = java.util.concurrent.CopyOnWriteArrayList<EventListener>()

        /**
         * Subscribe to original events (call tags, teaching ULTRON-PRO and other functions are registered separately): filtered out by the App access list and not allowed to be viewed, and called synchronously on the system callback thread.
         * The event object may be recycled after the callback returns, and must be read in the callback.
         */
        fun addEventListener(listener: EventListener) { listeners += listener }

        private const val TAG = "UltronProA11y"
        private val _instance = MutableStateFlow<ScreenAccessibility?>(null)
        /** Connected service instance; null when the service is not started or disconnected. */
        val instance: StateFlow<ScreenAccessibility?> = _instance.asStateFlow()
    }
}
