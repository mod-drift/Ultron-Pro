package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.device.SystemPackages
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import com.wangzan101.ultronpro.core.device.CredentialKind
import com.wangzan101.ultronpro.core.device.DeviceCredential
import com.wangzan101.ultronpro.device.MainScreen

/**
 * Called only by certified ULTRON-PRO Binder. For main screen only; Credentials are never sent to the command line, clipboard, screenshots, or logs.
 * Each key of the credential is projected only to the focus window owned by SystemUI via [injectTo]: above the lock screen, there is another window (displaying apps, calls,
 * Full-screen notifications) or when unlocked back to the app, the system refuses to inject the button, so the keys do not fall somewhere else. [inject] is only used for the screen key that does not contain secrets.
 */
internal class DeviceUnlockInput(private val context: Context, private val inject: (InputEvent) -> Boolean,
    private val injectTo: (InputEvent, Int) -> Boolean, private val command: (List<String>) -> Boolean,
    /** Only light up the display group where the main screen is located, see [DisplayWake]; Returns false when the system does not have this path. */
    private val wakeMain: () -> Boolean) {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    /** Lock screen on the home screen: "On" to watch the home screen itself, not any display group (see [MainScreen]). */
    private val mainScreen = MainScreen(context)
    /** The lock screen interface belongs to SystemUI; Do not enter credentials when its UID cannot be found. */
    private val systemUiUid: Int? by lazy { runCatching { context.packageManager.getPackageUid(SystemPackages.SYSTEM_UI, 0) }.getOrNull() }

    /**
     * First, press the screen number to wake only the home screen (wakeUpWithDisplayId on Android 16 and later); If there is no such path, or the call does not report an error but the home screen does not light up,
     * Then go [wakeLegacy]. See [DisplayWake.wakeMain].
     */
    fun wake(): Boolean = DisplayWake.wakeMain(wakeMain, { mainScreen.on }, ::wakeLegacy, SystemClock::sleep)

    @Suppress("DEPRECATION")
    private fun wakeLegacy(): Boolean {
        // WakeLock + ACQUIRE_CAUSES_WAKEUP is an older but compatible bright screen path; Injection KEYCODE_WAKEUP / input keyevent 224 is invalid on some ROMs (#618).
        // This only handles "waking as much as possible," and whether the screen is truly on is determined by DeviceAccess reading the system status.
        val woken = runCatching {
            power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "ultronpro:wake").acquire(1_000)
        }.isSuccess
        return woken || key(KeyEvent.KEYCODE_WAKEUP, send = inject) || command(listOf("input", "keyevent", "224"))
    }

    fun dismiss(): Boolean = command(listOf("wm", "dismiss-keyguard"))

    private fun screenBounds(): Rect {
        val wm = context.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return wm.currentWindowMetrics.bounds
        val size = Point()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(size)
        return Rect(0, 0, size.x, size.y)
    }

    /** Make a universal swipe up when the security lock screen is still stuck on the notifications/fingerprint page. Events are directed to SystemUI, so unlocking is completed midway without being sent to the foreground app. */
    fun reveal(): Boolean {
        val target = systemUiUid ?: return false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
        val bounds = runCatching { screenBounds() }.getOrNull() ?: return false
        val x = bounds.exactCenterX()
        // Start as close to the bottom as possible, finish as high as possible: some ROMs (such as OPPO numeric passwords) require swiping upward from the bottom of the lock screen before pulling out the password page,
        // Swiping up too short or only in the middle is not recognized as "bringing up the password page"
        val startY = bounds.bottom - bounds.height() * 0.08f
        val endY = bounds.top + bounds.height() * 0.18f
        val downAt = SystemClock.uptimeMillis()
        fun send(action: Int, at: Long, y: Float): Boolean {
            val event = MotionEvent.obtain(downAt, at, action, x, y, 0)
            return try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                injectTo(event, target)
            } finally {
                event.recycle()
            }
        }
        if (!send(MotionEvent.ACTION_DOWN, downAt, startY)) return false
        var completed = false
        try {
            repeat(6) { step ->
                if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
                SystemClock.sleep(24)
                val progress = (step + 1) / 6f
                if (!send(MotionEvent.ACTION_MOVE, SystemClock.uptimeMillis(), startY + (endY - startY) * progress)) return false
            }
            if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
            completed = send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis(), endY)
            return completed
        } finally {
            if (!completed) send(MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis(), endY)
        }
    }

    /** A directional click on SystemUI is used to click a rollback button like "Unlock with Password"; Credentials are not included. */
    fun tap(x: Int, y: Int): Boolean {
        val target = systemUiUid ?: return false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
        val downAt = SystemClock.uptimeMillis()
        fun send(action: Int, eventTime: Long): Boolean {
            val event = MotionEvent.obtain(downAt, eventTime, action, x.toFloat(), y.toFloat(), 0)
            return try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                injectTo(event, target)
            } finally {
                event.recycle()
            }
        }
        if (!send(MotionEvent.ACTION_DOWN, downAt)) return false
        return send(MotionEvent.ACTION_UP, downAt + TAP_MS)
    }

    fun enter(kind: Int, bytes: ByteArray, clear: Int = 0): Boolean {
        var chars = CharArray(0)
        var sent = false
        val target = systemUiUid
        val deadline = SystemClock.uptimeMillis() + 8_000
        fun toKeyguard(event: InputEvent): Boolean { sent = true; return injectTo(event, target!!) }
        try {
            if (target == null || !mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
            val type = CredentialKind.entries.getOrNull(kind) ?: return false
            if (bytes.any { it.toInt() !in 32..126 }) return false
            chars = CharArray(bytes.size) { bytes[it].toInt().toChar() }
            if (!DeviceCredential.valid(type, chars)) return false
            val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            val events = if (type == CredentialKind.Password) map.getEvents(chars) ?: return false else null
            // The credential input box for SystemUI has been confirmed by the caller. Only delete the remaining half of the length as it is already entered; leave blank boxes undeleted:
            // Some systems close the password page when receiving a DEL in an empty input box; blindly sending a DEL 16 times causes all subsequent digits to be missed.
            if (type == CredentialKind.Pin) {
                repeat(clear.coerceIn(0, MAX_CLEAR)) { if (!key(KeyEvent.KEYCODE_DEL, send = ::toKeyguard)) return false }
            } else if (!key(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON, ::toKeyguard) ||
                !key(KeyEvent.KEYCODE_DEL, send = ::toKeyguard)) return false
            if (type == CredentialKind.Pin) {
                for (c in chars) {
                    if (SystemClock.uptimeMillis() > deadline || !keyguard.isKeyguardLocked || !mainScreen.on) return false
                    if (!key(KeyEvent.KEYCODE_0 + (c - '0'), send = ::toKeyguard)) return false
                }
            } else {
                for (event in events!!) {
                    event.source = InputDevice.SOURCE_KEYBOARD
                    if (SystemClock.uptimeMillis() > deadline || !keyguard.isKeyguardLocked || !mainScreen.on || !toKeyguard(event)) return false
                }
            }
            // Some systems automatically submit at the last bit. Enter is also only sent to SystemUI: during this period, if the app is unlocked and returned to the app, the system will reject it and will not be sent to the app.
            SystemClock.sleep(200)
            return !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked || key(KeyEvent.KEYCODE_ENTER, send = ::toKeyguard)
        } finally {
            bytes.fill(0); chars.fill('\u0000')
            // Symbols in passwords may use modifier keys; Only release after sending a key, and similarly, only send to SystemUI, without sending any events to the foreground app.
            if (sent && target != null) for (code in MODIFIERS) {
                val now = SystemClock.uptimeMillis()
                injectTo(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                    InputDevice.SOURCE_KEYBOARD), target)
            }
        }
    }

    private fun key(code: Int, meta: Int = 0, send: (InputEvent) -> Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
            InputDevice.SOURCE_KEYBOARD)
        return send(down) && send(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
    }

    private companion object {
        const val MAX_CLEAR = 16
        const val TAP_MS = 30L
        val MODIFIERS = intArrayOf(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT)
    }
}
