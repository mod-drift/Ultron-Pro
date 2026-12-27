package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.device.SystemPackages
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.wangzan101.ultronpro.core.cap.phone.SplashAdSkipper
import com.wangzan101.ultronpro.core.screen.uistate.SkipScan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * When users open the app themselves, splash screen ads appear: when a new app appears on the main screen (cold start or backend return), it immediately watches [WATCH_MS], and checks every time the interface changes.
 * Use the same directional search ([[SplashScan]) and rules ([[SplashAdSkipper.watch]) as on the ULTRON-PRO screen, and click 'Skip' when it appears.
 * [allowed] Says whether this package can be touched (if the switch is off, the user has blocked the app, or if the captcha is being typed, do not touch it).
 */
internal class MainSplashSkip(private val service: ScreenAccessibility, private val allowed: (String) -> Boolean) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private var last: String? = null
    private var watch: Job? = null

    /** Switching to these packages doesn't count as opening apps: ULTRON-PRO itself, system interface, desktop. */
    private val ignored: Set<String> by lazy {
        val home = service.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }
        setOf(service.packageName, SystemPackages.SYSTEM_UI, "android") + home
    }

    private val scan = SplashScan(
        windows = { service.windowsOn(Display.DEFAULT_DISPLAY) },
        size = ::mainSize,
        clickNode = { n ->
            val target = generateSequence(n) { it.parent }.take(CLICK_PARENTS).firstOrNull { it.isClickable && it.isEnabled }
            target?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true || run {
                val r = Rect().also(n::getBoundsInScreen)
                tap(r.centerX(), r.centerY())
            }
        },
    )

    private val port = object : SplashAdSkipper.Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan? = scan.scan(thorough, ids)
        override val memory = SplashButtons.of(service)
        override suspend fun clickSkip(key: Int) = scan.click(key)
        override suspend fun tap(x: Int, y: Int) { this@MainSplashSkip.tap(x, y) }
        override suspend fun settle(ms: Long) = delay(ms)
        override fun changes() = service.eventsFor(Display.DEFAULT_DISPLAY).filter { it.eventType and AndroidScreen.IGNORED_EVENTS == 0 }.map { }
    }

    init {
        scope.launch {
            for (u in changed) {
                val top = ScreenReader.topPackage(service.windowsOn(Display.DEFAULT_DISPLAY)) ?: continue
                if (top == last) continue
                last = top
                watch?.cancel()
                if (top in ignored || !allowed(top)) continue
                watch = SplashAdSkipper.watch(scope, port, top, WATCH_MS) { Log.i(TAG, "skipped splash ad in $top: ${it.label}") }
            }
        }
    }

    /** The window on the home screen has changed (opened a new page, changed the app); It's just a signal, reading the window in the background. */
    fun onWindowState() { changed.trySend(Unit) }

    fun close() = scope.cancel()

    private suspend fun tap(x: Int, y: Int): Boolean =
        service.gesture(Display.DEFAULT_DISPLAY, Path().apply { moveTo(x.toFloat(), y.toFloat()) }, TAP_MS)

    private fun mainSize(): Pair<Int, Int> {
        val wm = service.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.maximumWindowMetrics.bounds.let { return it.width() to it.height() }
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    companion object {
        private const val TAG = "UltronProSplash"
        /** How long do you stare after switching to an app: Cold start ads usually appear within three to four seconds, some only pop up after the homepage appears, and when the phone is busy on the home screen, it takes six or seven seconds (like GKD, ten seconds to stare at the screen). */
        const val WATCH_MS = 10_000L
        private const val TAP_MS = 50L
        private const val CLICK_PARENTS = 5
    }
}
