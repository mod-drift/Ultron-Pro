package com.wangzan101.ultronpro.device

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.core.device.CredentialKind
import com.wangzan101.ultronpro.core.device.CredentialProbe
import com.wangzan101.ultronpro.core.device.DeviceAccess
import com.wangzan101.ultronpro.core.device.DeviceAccessPort
import com.wangzan101.ultronpro.core.device.DeviceCredential
import com.wangzan101.ultronpro.core.device.DeviceState
import com.wangzan101.ultronpro.core.device.shell.KeyInjection
import com.wangzan101.ultronpro.settings.DeviceAccessSettings
import com.wangzan101.ultronpro.settings.KeystoreKeyCipher
import com.wangzan101.ultronpro.shell.IUltronProShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** App-level only instance: Settings pages are shared with certified MCPs without going through models, screen tools, or run logging. */
class AndroidDeviceAccess(context: Context, helper: () -> IUltronProShell?) {
    val settings = DeviceAccessSettings(File(context.filesDir, "settings"), KeystoreKeyCipher("ultronpro-device-access"))
    val access = DeviceAccess(AndroidDeviceAccessPort(context, helper), settings)
}

/**
 * To enter credentials on the lock screen (read the credentials page, direct injection into SystemUI), you need a trusted virtual screen and a screen-by-screen barrier-free window that are only available since Android 13.
 * In earlier systems, when a PIN or password is set to lock the screen, the screen lock cannot run automatically; when sliding to unlock or no lock screen is set, it will still be dismissed. The settings page is displayed as it is here.
 */
object CredentialUnlock {
    fun supported(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU
}

internal class AndroidDeviceAccessPort(context: Context, private val helper: () -> IUltronProShell?) : DeviceAccessPort {
    /** The lock screen and credentials page are both on the home screen: "On" to see the home screen, not any display group. */
    private val mainScreen = MainScreen(context)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val user = context.getSystemService(UserManager::class.java)

    override suspend fun state() = withContext(Dispatchers.IO) {
        DeviceState(mainScreen.on, keyguard.isKeyguardLocked, keyguard.isDeviceLocked,
            keyguard.isDeviceSecure, helper() != null, user.isUserUnlocked)
    }

    override suspend fun wake(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.wakeDevice() == true }.getOrDefault(false) }
    override suspend fun dismiss(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.dismissDeviceKeyguard() == true }.getOrDefault(false) }

    /**
     * The lock screen panel can directly display the credentials page through accessible actions: the scroll up/forward action of the AOSP lock screen panel (`notification_panel`) is
     * showPrimaryBouncer, directly pulls out the password page, without going through the "Only waiting for fingerprint" page of the under-screen fingerprint, and without touching the injection (dynamic wallpapers also accept touch
     * The system rejects directed touches). Search in all readable SystemUI lock screen windows, not just the focused window: just wait for the fingerprint cover to take away the focus
     * The panel is still below. Credential keystrokes are still thrown by the assistant only to SystemUI.
     */
    override suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (!CredentialUnlock.supported()) return@withContext false
            val service = ScreenAccessibility.instance.value ?: return@withContext false
            val deadline = SystemClock.elapsedRealtime() + if (afterWake) PANEL_WAIT_MS else 0
            fun active() = mainScreen.on && keyguard.isKeyguardLocked && keyguard.isDeviceLocked && keyguard.isDeviceSecure
            var last = false
            while (!last) {
                if (!authorized() || !active()) return@withContext false
                // When the screen is just turned on, wait for the panel in the focus window (the lock screen is ready); wait until the screen is already on or the panel is not in the focus window.
                last = SystemClock.elapsedRealtime() >= deadline
                val panel = runCatching { lockscreenPanel(service, focusedOnly = !last) }.getOrNull()
                if (panel != null) {
                    val (node, action) = panel
                    return@withContext authorized() && active() &&
                        runCatching { node.performAction(action) }.getOrDefault(false)
                }
                if (!last) delay(minOf(PANEL_POLL_MS, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
            }
            false
        }

    /** SystemUI is the only lock screen panel that is visible, available, and has scroll or forward scroll actions in the lock screen window, as well as the actions to be taken. */
    private fun lockscreenPanel(service: ScreenAccessibility, focusedOnly: Boolean): Pair<AccessibilityNodeInfo, Int>? {
        val panels = keyguardRoots(service).roots.filter { !focusedOnly || it.focused }.flatMap { keyguardRoot ->
            keyguardRoot.root.findAccessibilityNodeInfosByViewId(NOTIFICATION_PANEL).orEmpty().filter { node ->
                node.packageName?.toString() == SystemPackages.SYSTEM_UI && node.viewIdResourceName == NOTIFICATION_PANEL &&
                    (keyguardRoot.window == null || node.windowId == keyguardRoot.window.id) &&
                    node.isVisibleToUser && node.isEnabled
            }
        }
        val node = panels.singleOrNull() ?: return null
        val action = PANEL_ACTIONS.firstOrNull { id -> node.actionList.any { it.id == id } } ?: return null
        return node to action
    }

    /** A recognized credential input field (password box or full numeric keypad) is already displayed, regardless of type. Read only, not focused. */
    override suspend fun credentialShowing(): Boolean = withContext(Dispatchers.IO) {
        scanCredentialFields()?.targets?.isNotEmpty() == true
    }

    override suspend fun revealCredential(): Boolean = withContext(Dispatchers.IO) {
        runCatching { helper()?.revealDeviceCredential() == true }.getOrDefault(false)
    }

    /**
     * When the biometric priority page is still on after swiping up and there is no credential box, click the largest non-numeric object in SystemUI once (a large button such as "Unlock with Password").
     * Only large-area targets are recognized, and small text links such as "Cancel" and "Emergency Call" are excluded; those that do not meet the conditions will not be clicked.
     * First use directional clicks; when rejected by the system (no events are dropped), use barrier-free clicks on the same node instead of clicking twice.
     */
    override suspend fun revealCredentialFallback(): Boolean = withContext(Dispatchers.IO) {
        if (!CredentialUnlock.supported()) return@withContext false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return@withContext false
        val service = ScreenAccessibility.instance.value ?: return@withContext false
        for (keyguardRoot in keyguardRoots(service).roots) {
            val root = keyguardRoot.root
            val windowBounds = keyguardRoot.bounds
            val candidates = mutableListOf<KeyguardReveal.Candidate>()
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            fun visit(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 40) return
                val sim = "sim" in n.viewIdResourceName.orEmpty().lowercase()
                if (n.isVisibleToUser && !sim && n.isEnabled && n.isClickable) {
                    val digit = KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString()) != null
                    val b = Rect().also(n::getBoundsInScreen)
                    candidates += KeyguardReveal.Candidate(
                        KeyguardReveal.Bounds(b.left, b.top, b.right, b.bottom), clickable = true, digit = digit)
                    nodes += n
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
            }
            visit(root, 0)
            val index = KeyguardReveal.fallbackIndex(candidates,
                KeyguardReveal.Bounds(windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom),
                MIN_FALLBACK_AREA_FRACTION)
            if (index != null) {
                val (cx, cy) = KeyguardReveal.center(candidates[index].bounds)
                if (runCatching { helper()?.revealDeviceCredentialTap(cx, cy) == true }.getOrDefault(false)) return@withContext true
                // Directed clicks are rejected (the lock screen synchronizes touch to dynamic wallpapers, etc., and no event is sent out): Use barrier-free clicks on the same target instead.
                return@withContext mainScreen.on && keyguard.isKeyguardLocked && keyguard.isDeviceLocked &&
                    runCatching { nodes[index].performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            }
        }
        false
    }

    /**
     * Only recognize the unique password box with matching type in the main screen SystemUI. SIM PIN/Unrecognized page is not attempted.
     * When there is no password node, a complete and consistent layout of the numeric keypad can be used as a PIN input target; ordinary password and pattern pages are not degraded.
     * Credential buttons must only be cast to the SystemUI window, relying on directional injection starting from Android 13; earlier systems reported that they are not supported before occupying the space, leaving no pause.
     * When the input box does not get focus, first ask it to focus, and if it fails, click it again; the pure numeric keyboard does not click on the container, and only accepts the focused SystemUI window.
     * The same scan retains the diagnosis, without the on-screen text.
     */
    override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? = withContext(Dispatchers.IO) {
        val scan = scanCredentialFields() ?: return@withContext null
        val matching = scan.targets.filter { it.kind == kind }
        val ready = matching.singleOrNull()?.let { (field, window) ->
            if (field == null) window.focused else field.isFocused ||
                field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                field.performAction(AccessibilityNodeInfo.ACTION_CLICK) || window.focused
        } ?: false
        val detected = scan.targets.singleOrNull()?.kind
        CredentialProbe(ready, detected, scan.diagnostics + KeyguardDiagnostics.probe(matching.size, detected, ready))
    }

    private data class CredentialTarget(val node: AccessibilityNodeInfo?, val window: KeyguardRoot, val kind: CredentialKind)

    /** A readable copy of the SystemUI lock screen. When you return to the root node of the active window, you may not be able to get the window object, and the scope and focus are calculated based on the root node. */
    private class KeyguardRoot(val window: AccessibilityWindowInfo?, val root: AccessibilityNodeInfo) {
        val bounds: Rect = Rect().also { if (window != null) window.getBoundsInScreen(it) else root.getBoundsInScreen(it) }
        val focused: Boolean get() = window?.isFocused ?: false
    }

    private class KeyguardRootScan(val roots: List<KeyguardRoot>, val displayWindows: List<AccessibilityWindowInfo>,
        val diagnostic: String)

    /** See [KeyguardRoots]: When there is no SystemUI in the main screen window list, try the old window list and the root node of the active window in sequence. */
    private fun keyguardRoots(service: ScreenAccessibility): KeyguardRootScan {
        val displayWindows = service.windowsOn(Display.DEFAULT_DISPLAY)
        val displayIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { service.windowsOnAllDisplays.let { all -> (0 until all.size()).map(all::keyAt) } }.getOrDefault(emptyList())
        } else listOf(Display.DEFAULT_DISPLAY)
        var legacyCount = 0
        var activePackage: CharSequence? = null
        fun rootsOf(windows: List<AccessibilityWindowInfo>) = windows.mapNotNull { w -> w.root?.let { KeyguardRoot(w, it) } }
        val pick = KeyguardRoots.pick(
            display = rootsOf(displayWindows),
            legacy = {
                @Suppress("DEPRECATION")
                val legacy = runCatching { service.windows.orEmpty() }.getOrDefault(emptyList())
                legacyCount = legacy.size
                rootsOf(legacy)
            },
            activeRoot = {
                runCatching { service.rootInActiveWindow }.getOrNull()?.let { root ->
                    activePackage = root.packageName
                    KeyguardRoot(runCatching { root.window }.getOrNull(), root)
                }
            },
            systemUi = { it.root.packageName?.toString() == SystemPackages.SYSTEM_UI },
        )
        val diagnostic = KeyguardDiagnostics.source(pick.source.tag, displayIds, legacyCount, activePackage)
        if (pick.source != KeyguardRoots.Source.Display) Log.i(TAG, "keyguard: $diagnostic")
        return KeyguardRootScan(pick.roots, displayWindows, diagnostic)
    }
    private data class CredentialScan(val targets: List<CredentialTarget>, val diagnostics: List<String>)

    private fun scanCredentialFields(): CredentialScan? {
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return null
        if (!CredentialUnlock.supported()) {
            return CredentialScan(emptyList(), listOf("api_below_33"))
        }
        val service = ScreenAccessibility.instance.value
            ?: return CredentialScan(emptyList(), listOf("accessibility_unavailable")).also {
                Log.i(TAG, "keyguard: accessibility off")
            }
        val fields = mutableListOf<CredentialTarget>()
        val pinPads = mutableListOf<CredentialTarget>()
        val diagnostics = mutableListOf<String>()
        var passwordNodes = 0
        val scan = keyguardRoots(service)
        val windows = scan.displayWindows
        diagnostics += "display_windows=${windows.size}"
        windows.take(MAX_WINDOW_DIAGNOSTICS).forEachIndexed { index, window ->
            diagnostics += KeyguardDiagnostics.windowInfo(index, window.type, window.root?.packageName,
                window.isFocused, window.isActive)
        }
        val systemUi = scan.roots
        diagnostics += "systemui_windows=${systemUi.size}"
        diagnostics += scan.diagnostic
        for ((windowIndex, window) in systemUi.withIndex()) {
            val root = window.root
            val digits = mutableSetOf<Char>()
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            val padKeys = mutableListOf<KeyguardPinPad.DigitKey>()
            fun visit(n: AccessibilityNodeInfo, depth: Int, sim: Boolean = false) {
                if (depth > 40) return
                val id = n.viewIdResourceName.orEmpty()
                val simChallenge = sim || "sim" in id.lowercase()
                if (n.isVisibleToUser && !simChallenge) {
                    if (n.isPassword) candidates += n
                    else KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString())?.let { digit ->
                        digits += digit
                        if (n.isEnabled && (n.isClickable || n.isFocusable)) {
                            val bounds = Rect().also(n::getBoundsInScreen)
                            padKeys += KeyguardPinPad.DigitKey(digit,
                                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
                        }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1, simChallenge) }
            }
            visit(root, 0)
            passwordNodes += candidates.size
            val pad = KeyguardFields.isDigitPad(digits)
            val bounds = window.bounds
            val pinLayout = KeyguardPinPad.matches(padKeys,
                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
            diagnostics += KeyguardDiagnostics.window(windowIndex, window.focused, candidates.size,
                digits.size, padKeys.size, pinLayout)
            for (n in candidates) {
                val cls = n.inputType and InputType.TYPE_MASK_CLASS
                val numeric = cls == InputType.TYPE_CLASS_NUMBER
                val untyped = n.inputType == InputType.TYPE_NULL
                val kind = CredentialKind.entries.singleOrNull { kind ->
                    KeyguardFields.matches(kind, n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), n.isPassword,
                        n.isEditable, numeric = numeric, untyped = untyped, digitPad = pad)
                }
                if (diagnostics.count { it.startsWith("field[") } < MAX_FIELD_DIAGNOSTICS) {
                    diagnostics += KeyguardDiagnostics.field(n.viewIdResourceName, n.className, n.isEditable,
                        numeric, untyped, pad, n.isFocused, kind)
                }
                if (kind != null) fields += CredentialTarget(n, window, kind)
            }
            if (pinLayout) pinPads += CredentialTarget(null, window, CredentialKind.Pin)
        }
        // When there is a password node, the original path is used, even if it cannot be recognized, no guessing is performed; only when there is no password node, a purely numeric PIN page is considered.
        val targets = if (passwordNodes == 0) pinPads else fields
        return CredentialScan(targets, diagnostics.take(MAX_DIAGNOSTICS))
    }

    override suspend fun enter(credential: DeviceCredential): Boolean {
        if (probeCredential(credential.kind)?.ready != true) return false
        return withContext(Dispatchers.IO) {
            val clear = residualClear(credential.kind)
            val bytes = ByteArray(credential.value.size) { credential.value[it].code.toByte() }
            try { runCatching { helper()?.enterDeviceCredential(credential.kind.ordinal, bytes, clear) == true }.getOrDefault(false) }
            finally { bytes.fill(0) }
        }
    }

    /** The keystroke you just entered was rejected by the system (the assistant is missing INJECT_EVENTS, see [KeyInjection]); when you cannot ask the assistant, it is treated as not being rejected. */
    override suspend fun keysRefused(): Boolean = withContext(Dispatchers.IO) {
        runCatching { helper()?.keyInjectState() }.getOrNull() == KeyInjection.DENIED
    }

    /** When the credentials box has been entered, it will be deleted according to the existing length; the empty box (the most common, and also the biometric priority page) will not be deleted to avoid empty boxes DEL to close the password page. */
    private fun residualClear(kind: CredentialKind): Int {
        val target = scanCredentialFields()?.targets?.singleOrNull { it.kind == kind } ?: return 0
        val node = target.node ?: return 0
        val length = runCatching { node.text?.length ?: 0 }.getOrDefault(0)
        return length.coerceIn(0, MAX_CLEAR)
    }

    private companion object {
        const val TAG = "UltronProDeviceAccess"
        const val NOTIFICATION_PANEL = "${SystemPackages.SYSTEM_UI}:id/notification_panel"
        /** The AOSP lock screen panel adjusts showPrimaryBouncer; to give priority to scrolling for both actions. */
        val PANEL_ACTIONS = listOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id)
        const val PANEL_WAIT_MS = 750L
        const val PANEL_POLL_MS = 100L
        const val MAX_WINDOW_DIAGNOSTICS = 6
        const val MAX_FIELD_DIAGNOSTICS = 8
        const val MAX_DIAGNOSTICS = 20
        const val MAX_CLEAR = 16
        const val MIN_FALLBACK_AREA_FRACTION = 0.08f
    }
}
