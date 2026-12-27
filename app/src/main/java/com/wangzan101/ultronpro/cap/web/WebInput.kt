package com.wangzan101.ultronpro.cap.web

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.max

/**
 * Actual input of webpage tags: touch via dispatchTouchEvent, text via input connection commitText, key input via dispatchKeyEvent,
 * The page receives all trusted events (isTrusted), just like manual operations. No script clicks or script assignments are needed instead.
 * Input connects directly to WebView, without going through the system input method: the keyboard won't pop up on the main screen. Coordinates are WebView view pixels.
 */
class WebInput(private val tab: WebTab) {
    private val view get() = tab.view

    suspend fun tap(xPx: Int, yPx: Int) {
        val down = SystemClock.uptimeMillis()
        touch(down, down, MotionEvent.ACTION_DOWN, xPx.toFloat(), yPx.toFloat())
        delay(TAP_HOLD_MS)
        touch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, xPx.toFloat(), yPx.toFloat())
    }

    /** Press and hold [holdMs] at this point for milliseconds, then raise your hand (long press): hold your finger down and hold it, lift it at the point. */
    suspend fun hold(xPx: Int, yPx: Int, holdMs: Long) {
        val x = xPx.toFloat()
        val y = yPx.toFloat()
        val down = SystemClock.uptimeMillis()
        touch(down, down, MotionEvent.ACTION_DOWN, x, y)
        var lifted = false
        try {
            delay(holdMs.coerceAtLeast(1))
            touch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y)
            lifted = true
        } finally {
            // If canceled during waiting (stops a task or changes actions), lifting will not trigger: add a cancel note and don't let the page freeze in the pressed state
            if (!lifted) withContext(NonCancellable + Dispatchers.Main) {
                dispatchTouch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, x, y)
            }
        }
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 300) {
        val steps = max(2, (durationMs / MOVE_INTERVAL_MS).toInt())
        val down = SystemClock.uptimeMillis()
        touch(down, down, MotionEvent.ACTION_DOWN, x1.toFloat(), y1.toFloat())
        for (i in 1..steps) {
            delay(durationMs / steps)
            val f = i.toFloat() / steps
            touch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * f, y1 + (y2 - y1) * f)
        }
        touch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x2.toFloat(), y2.toFloat())
    }

    /** Send the entire text to the webpage input box currently in focus; Returns false if input connection is not obtained (no editable focus). */
    suspend fun commitText(text: String): Boolean = withConnection { it.commitText(text, 1) }

    suspend fun key(keyCode: Int) = key(keyCode, 0)

    /** Select all (Ctrl+A) to delete; Some editors don't recognize key combinations, so you can select all and clear them using input connections. */
    suspend fun selectAllAndDelete() {
        key(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        key(KeyEvent.KEYCODE_DEL, 0)
    }

    /** Select all in the input connection and write empty string: the escape route when the key combination is not fully cleared. */
    suspend fun selectAllAndCommitEmpty(): Boolean = withConnection {
        it.performContextMenuAction(android.R.id.selectAll)
        it.commitText("", 1)
    }

    /** [meta] is the modified state of KeyEvent (type META_CTRL_ON), used for key combinations. */
    suspend fun key(keyCode: Int, meta: Int) {
        val down = SystemClock.uptimeMillis()
        withContext(Dispatchers.Main) {
            view.dispatchKeyEvent(keyEvent(down, down, KeyEvent.ACTION_DOWN, keyCode, meta))
            view.dispatchKeyEvent(keyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, meta))
        }
    }

    private fun keyEvent(down: Long, at: Long, action: Int, code: Int, meta: Int) =
        KeyEvent(down, at, action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)

    private suspend fun touch(down: Long, at: Long, action: Int, x: Float, y: Float) = withContext(Dispatchers.Main) {
        dispatchTouch(down, at, action, x, y)
    }

    // Must be called on the main thread. Indicate finger: When no tool type is set, the pointerType shown on the page is an empty string, and the actual finger is touch
    private fun dispatchTouch(down: Long, at: Long, action: Int, x: Float, y: Float) {
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val coords = MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f }
        val e = MotionEvent.obtain(down, at, action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            view.dispatchTouchEvent(e)
        } finally {
            e.recycle()
        }
    }

    // The browser kernel's input connection has its own thread: if there is a handler, it goes to that thread to upgrade; otherwise, it moves to the main thread
    private suspend fun withConnection(block: (InputConnection) -> Boolean): Boolean {
        val ic = withContext(Dispatchers.Main) {
            if (!view.hasFocus()) view.requestFocus()
            view.onCreateInputConnection(EditorInfo())
        } ?: return false
        val handler = ic.handler
        if (handler == null || handler.looper == Looper.getMainLooper()) return withContext(Dispatchers.Main) { block(ic) }
        return suspendCancellableCoroutine { c -> handler.post { c.resume(runCatching { block(ic) }.getOrDefault(false)) } }
    }

    private companion object {
        const val TAP_HOLD_MS = 50L
        const val MOVE_INTERVAL_MS = 16L
    }
}
