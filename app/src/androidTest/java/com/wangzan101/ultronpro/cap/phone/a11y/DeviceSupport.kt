package com.wangzan101.ultronpro.cap.phone.a11y

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.cap.phone.display.AgentDisplay
import com.wangzan101.ultronpro.cap.phone.display.LazyAgentDisplay
import com.wangzan101.ultronpro.shell.IUltronProShell
import com.wangzan101.ultronpro.cap.phone.shell.ShellBinding
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.ultronpro.a11y.UltronProAccessibilityService

/** Common to real machine testing: shell connection, accessibility service, AndroidScreen on virtual screen. Requires built-in assistant running (paired, wireless debugging on) and ULTRON-PRO Accessibility Services turned on. */
object DeviceSupport {
    const val SETTINGS = "com.android.settings"
    /**
     * The package name of the test APK, calculated according to the actual installed one: `-PdevInstall` The one installed side by side is com.wangzan101.ultronpro.dev.test.
     * The test refers to the fact that all the test packages (components, links, package names) come from here and do not write to die, otherwise both test packages will be wrong when they are packed together.
     */
    val TEST_PACKAGE: String get() = InstrumentationRegistry.getInstrumentation().context.packageName
    private var connection: ShellBinding? = null
    private val phone get() = PhoneServices.of(InstrumentationRegistry.getInstrumentation().targetContext)

    /**
     * Share the shell connection in the process with the App and always occupy it: binding and then unbinding each will cause the party who unbinds first to end the shell service.
     * The other side's binder is now dead.
     */
    @Synchronized
    fun shell(): IUltronProShell {
        val c = connection ?: phone.sharedShell.acquire().also {
            connection = it
            rebindAccessibility()
        }
        return awaitShell(c)
    }

    /** Wait for the connection to get the live assistant; if it cannot wait, it will fail with the current status and prompt to pair first. It takes a while for the watchdog to restart after the assistant is killed, and the dead binder may still be held before the disconnect callback arrives. */
    fun awaitShell(c: ShellBinding, timeoutMs: Long = 30_000): IUltronProShell = runBlocking {
        withTimeoutOrNull(timeoutMs) { c.shell.filterNotNull().first { it.asBinder().pingBinder() } }
    } ?: error(
        "ULTRON-PRO's phone helper is not running (status=${phone.shellControl.status.value}): " +
            "pair it once in ULTRON-PRO (SET PHONE OPERATION) with Wireless debugging on, keep Wireless debugging on, then rerun",
    )

    /** When the service goes offline (the previous test ended the binding of this process, etc.), first prompt the system to rebind, and then wait for it to connect. */
    fun service(): ScreenAccessibility {
        if (ScreenAccessibility.instance.value == null) rebindAccessibility()
        return runBlocking {
            withTimeoutOrNull(10_000) { ScreenAccessibility.instance.filterNotNull().first() }
        } ?: error("ULTRON-PRO accessibility service is not enabled")
    }

    class Agent(val display: AgentDisplay, val screen: AndroidScreen) {
        fun release() = display.release()
    }

    fun newAgent(): Agent {
        val shell = shell()
        val d = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        return Agent(d, AndroidScreen(service(), shell, ready(d)))
    }

    /** Already built screen: To test, build the screen first (you may also put an app on it first), and you don’t have to wait for phone_launch_app to read the screen. */
    fun ready(d: AgentDisplay): LazyAgentDisplay = LazyAgentDisplay(d.width, d.height) { d }.also { runBlocking { it.get() } }

    /**
     * When starting the test, the system will forcefully stop the app, and the accessibility service will be recorded as crashed and will no longer be automatically reconnected.
     * When it is enabled, take it off the open list and put it back to prompt the system to rebind; it will not move if it is not enabled.
     */
    private fun rebindAccessibility() {
        if (ScreenAccessibility.instance.value != null) return
        val key = "enabled_accessibility_services"
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val full = "$pkg/${UltronProAccessibilityService::class.java.name}"
        // The component name is both a combination of a "package name /" and a full class name; the App is written in short form, both of which are recognized, or the re-tie is jumped
        val short = "$pkg/" + UltronProAccessibilityService::class.java.name.removePrefix("$pkg.")
        val enabled = sh("settings get secure $key").trim().split(':')
        if (enabled.none { it == full || it == short }) return
        try {
            sh("settings put secure $key ${enabled.filter { it != full && it != short }.joinToString(":").ifEmpty { "\"\"" }}")"
            Thread.sleep(500)
        } finally {
            sh("settings put secure $key ${enabled.joinToString(":")}")
        }
    }

    fun sh(cmd: String): String {
        // No other barrier-free services are suppressed, otherwise the ULTRON-PRO service will be suspended during the test
        val ua = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val pfd = ua.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    /** Open the page in the test package on the virtual screen (given by category, the category name is consistent with the one registered in the list). */
    fun startTestActivity(displayId: Int, activity: Class<out android.app.Activity>) {
        sh("am start --display $displayId -n $TEST_PACKAGE/${activity.name}")
    }

    /**
     * Home screen status: the top focus screen of the system, the focus window and focus activity of screen 0, and the top task of the home screen.
     * Whatever the Agent does on the virtual screen, these should not change.
     */
    fun mainScreenState(shell: IUltronProShell): String {
        val topDisplay = sh("dumpsys window").lines().map { it.trim() }
            .firstOrNull { it.startsWith("mTopFocusedDisplayId=") }
        checkNotNull(topDisplay) { "mTopFocusedDisplayId not found in dumpsys window" }
        val section = sh("dumpsys window displays").substringAfter("Display: mDisplayId=0", "")
            .substringBefore("Display: mDisplayId=").lines().map { it.trim() }
        val focus = section.firstOrNull { it.startsWith("mCurrentFocus=") }
        checkNotNull(focus) { "mCurrentFocus not found for display 0" }
        val focusedApp = section.firstOrNull { it.startsWith("mFocusedApp=") }
            ?.let { Regex("u0 (\\S+)").find(it)?.groupValues?.get(1) }
        return "$topDisplay $focus focusedApp=$focusedApp topTask=${shell.topTaskId(android.view.Display.DEFAULT_DISPLAY)}"
    }

    /**
     * Each machine test that is to be used on the main screen or "set" is to be re-directed before it starts: go back to the desktop and turn off the App that will be used.
     * The status left by the previous test (App stopped on a subpage and remained on the user screen) will leave the test in the back open and be rejected as "user is using" .
     */
    fun resetScreens(vararg packages: String = arrayOf(SETTINGS)) {
        sh("input keyevent KEYCODE_HOME")
        for (p in packages) sh("am force-stop $p")
        Thread.sleep(500)
    }

    /**
     * [displayId]. The drop point is covered by ULTRON-PRO 's own window (suspensive capsule, tipboard) and returns to false:
     * Pressing the coordinates down will point to the ULTRON-PRO button (the "stop" on the capsule will cancel the mission), and the real person can see the capsule, which is not.
     */
    fun tapAsUser(displayId: Int, x: Int, y: Int): Boolean {
        if (coveredByUltronPro(displayId, x, y)) return false
        sh("input -d $displayId tap $x $y")
        return true
    }

    /** [x], [y] whether or not it falls in the ULTRON-PRO own window. */
    fun coveredByUltronPro(displayId: Int, x: Int, y: Int): Boolean {
        val ultronpro = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        return service().windowsOn(displayId).any { w ->
            w.root?.packageName?.toString() == ultronpro && android.graphics.Rect().also(w::getBoundsInScreen).contains(x, y)
        }
    }

    /**
     * In the window of [packageName] on [displayId], the first line that the user will click on: clickable, not a switch or input box, visible words (words are often on child nodes,
     * The clickable ones are the outer row) and are not covered by the ULTRON-PRO window. Returns its on-screen extent; null is not returned.
     * Only recognizing nodes with their own words will miss most of the list lines, leaving only input boxes such as search boxes; the line surrounding the input boxes (setting up the search bar on the homepage) does not count.
     * Click to enter the search and play the keyboard. When you return, you will only close the keyboard and the page will stop in the search.
     */
    fun userTappable(displayId: Int, packageName: String): android.graphics.Rect? {
        val root = service().windowsOn(displayId).mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == packageName } ?: return null
        fun label(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int = 0): String? =
            n.text?.toString()?.takeIf { it.isNotBlank() }
                ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                ?: if (depth < 4) (0 until n.childCount).firstNotNullOfOrNull { i -> n.getChild(i)?.let { label(it, depth + 1) } } else null
        fun hasField(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int = 0): Boolean =
            n.isEditable || depth < 4 && (0 until n.childCount).any { i -> n.getChild(i)?.let { hasField(it, depth + 1) } == true }
        fun find(n: android.view.accessibility.AccessibilityNodeInfo): android.graphics.Rect? {
            if (n.isClickable && !n.isCheckable && n.isVisibleToUser && !hasField(n) && label(n) != null) {
                val r = android.graphics.Rect().also(n::getBoundsInScreen)
                if (!r.isEmpty && !coveredByUltronPro(displayId, r.centerX(), r.centerY())) return r
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        return find(root)
    }

    /** [userTappable] Description when not found: [packageName] The word, logo and whether each clickable node in the window is covered by ULTRON-PRO. */
    fun describeClickables(displayId: Int, packageName: String): String {
        val root = service().windowsOn(displayId).mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == packageName }
            ?: return "no $packageName window"
        val out = mutableListOf<String>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo) {
            if (n.isClickable) {
                val r = android.graphics.Rect().also(n::getBoundsInScreen)
                out += "${n.className?.toString()?.substringAfterLast('.')}'${n.text ?: n.contentDescription ?: ""}'${r.toShortString()}" +
                    (if (n.isCheckable) " checkable" else "") + (if (n.isEditable) " editable" else "") +
                    (if (!n.isVisibleToUser) " hidden" else "") + (if (coveredByUltronPro(displayId, r.centerX(), r.centerY())) " underUltronPro" else "")
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        walk(root)
        return out.joinToString("; ").ifEmpty { "none" }
    }

    /**
     * Turn the screen off (test the behavior when the screen is locked). When a lock screen password is set on the phone, it will be locked when the screen is turned off. Only people can unlock it: skip this test when no one is watching.
     * Otherwise all tests are stuck in the back. Someone is running with `-e allowLock true` when they are ready to unlock.
     */
    fun sleepScreen() {
        val secure = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
        org.junit.Assume.assumeTrue(
            "locking a phone with a screen lock needs a person to unlock it; rerun with -e allowLock true",
            !secure || InstrumentationRegistry.getArguments().getString("allowLock") == "true",
        )
        sh("input keyevent KEYCODE_SLEEP")
    }

    fun <T : Any> pollUntil(timeoutMs: Long, block: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            block()?.let { return it }
            Thread.sleep(100)
        }
        return block()
    }
}
