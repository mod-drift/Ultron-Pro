package com.wangzan101.ultronpro.core.device.shell

/**
 * The built-in assistant injects the results of key inputs (back, delete, Ctrl+A/V, keyboard typing) and reports to ULTRON-PRO (#1107) `IUltronProShell.keyInjectState`.
 * The assistant injects keys as a shell to `INJECT_EVENTS`; Some systems also have a safety switch in the developer options (such as "USB Debugging (Security Settings)"),
 * When closed, the shell does not have this permission; injections are always rejected by the system with a SecurityException. Tap and scroll to first follow the accessibility gesture, unaffected,
 * So only buttons fail; they need to be recognized individually and told where to open them.
 */
object KeyInjection {
    /** No buttons have been injected yet, and no permission issues have been found. */
    const val UNKNOWN = 0
    /** The most recent key injection delivery was successful. */
    const val OK = 1
    /** The most recent key injection was denied by the system due to lack of permission. */
    const val DENIED = 2
    /** I haven't injected any buttons yet, but I found the assistant doesn't have a INJECT_EVENTS (usually rejected when injected). */
    const val NOT_GRANTED = 3

    /** The line in "Copy Diagnostic Information"; [state] means the assistant is not connected or cannot be asked. */
    fun diagnostics(state: Int?): String = when (state) {
        null -> "unknown (helper not connected)"
        OK -> "ok"
        DENIED -> "DENIED by Android (helper lacks INJECT_EVENTS; a Developer options security switch is off)"
        NOT_GRANTED -> "not tried yet; helper lacks INJECT_EVENTS (key presses will likely be refused)"
        else -> "not tried yet"
    }
}
