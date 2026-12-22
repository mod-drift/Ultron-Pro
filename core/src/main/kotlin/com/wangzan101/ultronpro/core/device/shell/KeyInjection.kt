package com.wangzan101.ultronpro.core.device.shell

/**
 * The result of the internal assistant injection of the key (return, delete, Ctrl+A/V, keyboard typing) is reported to ULTRON-PRO (#1107) by `IUltronProShell.keyInjectState`.
 * The assistant injects the key with shell; some systems have a security switch in the developers' options (e.g. "USB debugging"), and the user uses the key to create a security switch
 * When it is closed, the shell does not have this permission, and the injection will be rejected by the system with SecurityException. Accessible gestures of tapping and scrolling are not affected.
 * Therefore, only the button type will fail. It must be recognized separately and tell the user where to open it.
 */
object KeyInjection {
    /** No keys have been injected yet, and no problem with permissions has been found. */
    const val UNKNOWN = 0
    /** The latest key injection delivery was successful. */
    const val OK = 1
    /** The latest key injection was rejected by the system due to lack of permissions. */
    const val DENIED = 2
    /** No buttons have been injected yet, but it is found that the assistant does not have INJECT_EVENTS (the injection will most likely be rejected). */
    const val NOT_GRANTED = 3

    /** The line in "Replicate Diagnostic Information"; [state] means that the assistant is not connected or unable to ask. */
    fun diagnostics(state: Int?): String = when (state) {
        null -> "unknown (helper not connected)"
        OK -> "ok"
        DENIED -> "DENIED by Android (helper lacks INJECT_EVENTS; a Developer options security switch is off)"
        NOT_GRANTED -> "not tried yet; helper lacks INJECT_EVENTS (key presses will likely be refused)"
        else -> "not tried yet"
    }
}
