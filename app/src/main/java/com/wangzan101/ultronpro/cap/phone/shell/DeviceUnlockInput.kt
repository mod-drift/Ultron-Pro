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
 * Called only by certified ULTRON-PRO Binders. Home screen only; credentials never enter the command line, clipboard, screenshots, or logs.
 * Each keystroke of the certificate is [injectTo] and is only cast to the focus window owned by SystemUI: there are other windows above the lock screen (Apps displayed when the screen is locked, incoming calls,
 *Full screen notification) or when returning to the app after it has been unlocked, the system refuses to inject and the keys will not fall elsewhere. [inject] is only used for bright keys without secrets.
 */
internal class DeviceUnlockInput(private val context: Context, private val inject: (InputEvent) -> Boolean,
    private val injectTo: (InputEvent, Int) -> Boolean, private val command: (List<String>) -> Boolean,
    /** Only light up the display group where the main screen is located, see [DisplayWake]; return false if the system does not have this path. */
    private val wakeMain: () -> Boolean) {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    /** The screen is on the main screen, "light" looking at the screen itself, without looking at any display group (see [MainScreen]). */
    private val mainScreen = MainScreen(context)
    /** The lock screen interface belongs to SystemUI; no credentials are entered when its uid cannot be found. */
    private val systemUiUid: Int? by lazy { runCatching { context.packageManager.getPackageUid(SystemPackages.SYSTEM_UI, 0) }.getOrNull() }

    /**
     * First press the screen number to wake up only the main screen (wakeUpWithDisplayId since Android 16); there is no such path, or the call does not report an error but the main screen does not light up.
     * And then go to [wakeLegacy]. See [DisplayWake.wakeMain].
     */
    fun wake(): Boolean = DisplayWake.wakeMain(wakeMain, { mainScreen.on }, ::wakeLegacy, SystemClock::sleep)

    @Suppress("DEPRECATION")
    private fun wakeLegacy(): Boolean {
        // WakeLock + ACQUIRE_CAUSES_WAKEUP is the old but compatible way to brighten the screen; injecting KEYCODE_WAKEUP / input keyevent 224 breaks on some ROMs (#618).
        // This is only about "suspense to wake up" and whether it's really a good-looking DeviceAccess reading system.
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

    /** Perform a general swipe up when the security lock screen is still on the notification/fingerprint page. The event is directed to SystemUI, and the unlock will not fall into the foreground App even if it is completed halfway. */
    fun reveal(): Boolean {
        val target = systemUiUid ?: return false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
        val bounds = runCatching { screenBounds() }.getOrNull() ?: return false
        val x = bounds.exactCenterX()
        // The starting point is as bottom-up as much as possible, and the end point is as close as possible: part of ROM (such as the OPPO digital password) is to slide the password page from the bottom of the lock screen, and then to pull it out of the top
        // Short or just slide up to the center of the city, not to be considered "out of the password page."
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

    /** A direct click on SystemUI for a back button such as "Clock with a password"; it is not supported. */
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
            // The certificate input box for SystemUI has been confirmed by the caller. Only half-wires of SystemUI are deleted by the length of the input already entered, and the blank box is not deleted:
            // Some systems receive DEL in empty input frames, closes the password page, blindly leaves all the numbers behind.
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
            // Some systems are submitted automatically at the last. Returning vehicles are also rejected by the system when they have been unlocked to App during this period.
            SystemClock.sleep(200)
            return !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked || key(KeyEvent.KEYCODE_ENTER, send = ::toKeyguard)
        } finally {
            bytes.fill(0); chars.fill('\u0000')
            // The symbol in the password may be used with a modifier key; the key is sent before release, and it is also given only to SystemUI, without any event going to the front desk App.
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
