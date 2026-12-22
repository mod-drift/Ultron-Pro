package com.wangzan101.ultronpro.cap.phone.shell

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.UiAutomation
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.os.Build
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.Keep
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Read-only shell entry: the computer is running with authorized ADB
 * `CLASSPATH=<ULTRON-PRO base.apk> app_process /system/bin com.wangzan101.ultronpro.shell.ScreenInspectMain`
 * (Stable entrance, only go here; CLI only recognizes the full name),
 * The standard output prints a line of JSON (the window and control tree of each display screen, each window with `display_id`).
 *
 * Only runs under shell identity (uid 2000). `UiAutomation` always uses [UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES] to connect:
 * The default connection (flags = 0, which is the `uiautomator dump` that comes with the system) will disconnect ULTRON-PRO and other accessibility services.
 * If the connection method with flags cannot be obtained, it will report `unsupported` and will never fall back to the default connection. No clicking, no input, no changing settings;
 * The password box does not output text and description, and there is an upper limit on the number and depth of controls (see [ScreenInspectTree]). The entire process takes no more than [WATCHDOG_MS].
 * Do not write logs: the screen content only appears in this line of output.
 */
@Keep
object ScreenInspect {
    private const val WATCHDOG_MS = 15_000L
    private const val IDLE_MS = 300L
    private const val IDLE_TIMEOUT_MS = 2_000L

    @JvmStatic
    fun main(args: Array<String>) {
        if (Process.myUid() != ShellContext.SHELL_UID) {
            finish(failure("shell_required"), 2)
        }
        val done = AtomicBoolean(false)
        // When the binder call is stuck (the system is busy and the application does not respond), it will exit on time without leaving the process.
        Thread {
            try {
                Thread.sleep(WATCHDOG_MS)
            } catch (e: InterruptedException) {
                return@Thread
            }
            if (done.compareAndSet(false, true)) finish(failure("timeout"), 3)
        }.apply { isDaemon = true; name = "ultronpro-screen-inspect-watchdog" }.start()
        val thread = HandlerThread("ultronpro-screen-inspect").apply { start() }
        val result = try {
            inspect(thread.looper)
        } catch (e: Throwable) {
            // Anomalous text may be on screen content, only class; a system that is not available is LinkageError and cannot be read
            failure("screen_unavailable")
        } finally {
            thread.quitSafely()
        }
        val ok = (result["status"] as? JsonPrimitive)?.content == "ok"
        if (done.compareAndSet(false, true)) finish(result, if (ok) 0 else 1)
        // The guard dog is out first
        Thread.sleep(Long.MAX_VALUE)
    }

    private fun inspect(looper: Looper): JsonObject {
        val access = UiAutomationAccess.detect() ?: return failure("unsupported")
        val automation = try {
            access.create(looper)
        } catch (e: Throwable) {
            return failure("unsupported")
        }
        try {
            try {
                access.connect(automation)
            } catch (e: Exception) {
                // Another UiAutomation is being linked or systematically rejected; without replacing it with default connections that would suppress accessibility services
                return failure("connect_failed")
            }
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            try {
                automation.waitForIdle(IDLE_MS, IDLE_TIMEOUT_MS)
            } catch (e: TimeoutException) {
                // The interface that has been moving will also read the current appearance.
            }
            val budget = InspectBudget()
            val displays = windowsByDisplay(automation)
            val windows = buildJsonArray {
                // Focused, active windows read first, and the rest are blocked when the total budget is insufficient
                val all = displays.flatMap { (displayId, list) -> list.map { displayId to it } }
                for ((displayId, window) in ScreenInspectTree.windowOrder(all, { it.second.isFocused }, { it.second.isActive })) {
                    add(window(displayId, window, budget))
                }
            }
            return buildJsonObject {
                put("status", "ok")
                put("display_ids", buildJsonArray { for ((id, _) in displays) add(id) })
                put("accessibility_services_suppressed", false)
                put("captured_at_uptime_ms", SystemClock.uptimeMillis())
                put("node_count", budget.nodes)
                put("truncated", budget.truncated)
                put("truncated_by", buildJsonArray { for (reason in budget.truncatedBy) add(reason) })
                put("windows", windows)
            }
        } finally {
            access.disconnect(automation)
        }
    }

    /** Starting from Android 11 (API 30), there is a public getWindowsOnAllDisplays, which can read the virtual screen of ULTRON-PRO; earlier, there was only the default screen. */
    private fun windowsByDisplay(automation: UiAutomation): List<Pair<Int, List<AccessibilityWindowInfo>>> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val all = automation.windowsOnAllDisplays
            (0 until all.size()).map { all.keyAt(it) to all.valueAt(it).orEmpty() }
        } else {
            listOf(Display.DEFAULT_DISPLAY to automation.windows.orEmpty())
        }

    private fun window(displayId: Int, window: AccessibilityWindowInfo, budget: InspectBudget): JsonObject {
        val rect = Rect().also(window::getBoundsInScreen)
        return buildJsonObject {
            put("display_id", displayId)
            put("id", window.id)
            put("type", window.type)
            val title = ScreenInspectTree.plain(window.title, budget)
            put("title", title)
            put("bounds", ScreenInspectTree.bounds(intArrayOf(rect.left, rect.top, rect.right, rect.bottom)))
            put("active", window.isActive)
            put("focused", window.isFocused)
            // Window itself counts in the total output; leave only window information after over, without reading control tree
            val room = budget.charge(ScreenInspectTree.NODE_OVERHEAD + ((title as? JsonPrimitive)?.contentOrNull?.length ?: 0))
            val tree = if (room) window.root?.let { ScreenInspectTree.node(A11yInspectNode(it), budget) } else null
            put("root", tree ?: JsonNull)
        }
    }

    private fun failure(code: String) = buildJsonObject {
        put("status", "error")
        put("code", code)
    }

    private fun finish(result: JsonObject, code: Int): Nothing {
        println(result.toString())
        System.out.flush()
        // The binder thread and HandlerThread of app_process will not end by themselves
        exitProcess(code)
    }
}

/**
 * Create a [UiAutomation] in the shell process and connect it with flags. The system does not provide a public construction method for the shell process.
 * These are all hidden APIs, which are detected one by one according to capabilities. If they are missing, the entire API will be unavailable (reported as `unsupported` by the caller), and other connection methods will not be changed:
 * - `android.app.UiAutomationConnection` parameterless constructor, `android.app.IUiAutomationConnection`: starting from Android 4.3 (API 18);
 * - `UiAutomation(Looper, IUiAutomationConnection)`: Starting from API 18, the shell packaging of `uiautomator` in AOSP is built like this (it is in the source code of Android 10–15,
 *Real devices of each version still need to be accepted); if you can’t find it, try `UiAutomation(Context, IUiAutomationConnection)` added by Android 14 (API 34),
 * The main thread of Context is replaced by our [Looper] (the connection callback is queued on this thread, and the main thread that is not running cannot be used);
 * - `connect(int flags)`: Starting from Android 7.0 (API 24); ULTRON-PRO has a minimum API of 29, which is normally available; `connect()` without parameters will never be adjusted when it is not available (it will suppress the accessibility service);
 * - `disconnect()`: since API 18.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
private class UiAutomationAccess(
    private val connection: Class<*>,
    private val connectionInterface: Class<*>,
    private val connect: java.lang.reflect.Method,
    private val disconnect: java.lang.reflect.Method?,
) {
    fun create(looper: Looper): UiAutomation {
        // app_process has no default main Looper. The accessibility client of Android 16 also needs to use it in the connection callback.
        // The Looper constructor is used to be ready. The echo itself is still running on the HandlerThread.
        @Suppress("DEPRECATION")
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
        val instance = connection.getConstructor().newInstance()
        runCatching { UiAutomation::class.java.getConstructor(Looper::class.java, connectionInterface) }.getOrNull()
            ?.let { return it.newInstance(looper, instance) as UiAutomation }
        val byContext = UiAutomation::class.java.getConstructor(Context::class.java, connectionInterface)
        val context = object : ContextWrapper(ShellContext.create()) {
            override fun getMainLooper(): Looper = looper
        }
        return byContext.newInstance(context, instance) as UiAutomation
    }

    fun connect(automation: UiAutomation) {
        try {
            connect.invoke(automation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw (e.cause as? Exception) ?: e
        }
    }

    fun disconnect(automation: UiAutomation) {
        runCatching { disconnect?.invoke(automation) }
    }

    companion object {
        fun detect(): UiAutomationAccess? = runCatching {
            val connection = Class.forName("android.app.UiAutomationConnection")
            val connectionInterface = Class.forName("android.app.IUiAutomationConnection")
            val connect = UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType)
            val disconnect = runCatching { UiAutomation::class.java.getMethod("disconnect") }.getOrNull()
            UiAutomationAccess(connection, connectionInterface, connect, disconnect)
        }.getOrNull()
    }
}

/** Pass [AccessibilityNodeInfo] to [ScreenInspectTree]. */
internal class A11yInspectNode(private val info: AccessibilityNodeInfo) : InspectNode {
    override val packageName: CharSequence? get() = info.packageName
    override val className: CharSequence? get() = info.className
    override val resourceId: String? get() = info.viewIdResourceName
    override val text: CharSequence? get() = info.text
    override val description: CharSequence? get() = info.contentDescription
    override val isPassword: Boolean get() = info.isPassword
    override val bounds: IntArray get() = Rect().also(info::getBoundsInScreen).let { intArrayOf(it.left, it.top, it.right, it.bottom) }
    override val isClickable: Boolean get() = info.isClickable
    override val isEditable: Boolean get() = info.isEditable
    override val isEnabled: Boolean get() = info.isEnabled
    override val isVisible: Boolean get() = info.isVisibleToUser
    override val childCount: Int get() = info.childCount
    override fun child(index: Int): InspectNode? = info.getChild(index)?.let(::A11yInspectNode)

    @Suppress("DEPRECATION") // API 33 recovery is empty; earlier systems are to be recovered
    override fun release() = info.recycle()
}
