package com.wangzan101.ultronpro.device

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display

/**
 * Whether the main screen (DEFAULT_DISPLAY, the screen the user is looking at) is on.
 *
 * [PowerManager.isInteractive] is "anytime a display group awake": the virtual screen that ULTRON-PRO has to protect itself (in a group, see
 * [com.wangzan101.ultronpro.cap.phone.shell.DisplayAwake]), it is also true when the secondary screen of models with secondary screens and external displays are awake,
 * The screen is actually black; there will be no SCREEN_OFF broadcast at this time. So, according to the main screen, the main screen is not bright, and the main screen is not bright
 * Return to [PowerManager.isInteractive] when it cannot be read (cannot get the main screen, the status is unknown).
 * When switching between the inner and outer screens of the folding screen, DEFAULT_DISPLAY is switched to the one currently being used, and the judgment is still true.
 */
class MainScreen(context: Context) {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private fun state(): Int? = runCatching { displays?.getDisplay(Display.DEFAULT_DISPLAY)?.state }.getOrNull()

    val on: Boolean get() = isOn(state()) { power?.isInteractive == true }

    /**
     * Call [onChange] (main thread) as soon as the main screen status changes; return to the logout method. To make up for the lack of broadcasting: when other display groups are awake, the main screen is off and there is no SCREEN_OFF.
     * Only when the state really changes, changes such as refresh rate do not count.
     */
    fun watch(onChange: () -> Unit): () -> Unit {
        val dm = displays ?: return {}
        var last = state()
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                val now = state()
                if (now != last) { last = now; onChange() }
            }
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
        }
        runCatching { dm.registerDisplayListener(listener, Handler(Looper.getMainLooper())) }.onFailure { return {} }
        return { runCatching { dm.unregisterDisplayListener(listener) } }
    }

    companion object {
        /** Press AOSP Display.isOnState:ON / VR / ON_SUSPEND to turn on; OFF / DOZE (screen display) / DOZE_SUSPEND to turn off; the rest (UNKNOWN, cannot be read) return to [interactive]. */
        internal fun isOn(state: Int?, interactive: () -> Boolean): Boolean = when (state) {
            Display.STATE_ON, Display.STATE_VR, Display.STATE_ON_SUSPEND -> true
            Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> false
            else -> interactive()
        }
    }
}
