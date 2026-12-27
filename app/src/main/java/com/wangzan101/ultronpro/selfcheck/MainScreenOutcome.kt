package com.wangzan101.ultronpro.selfcheck

import com.wangzan101.ultronpro.core.selfcheck.Advice
import com.wangzan101.ultronpro.core.selfcheck.CheckOutcome

/**
 * The conclusion of "home screen undisturbed." When the virtual screen does not have its own focus (Android 14 or below, or the system does not provide this mark),
 * Keys and inputs may fall to the home screen, and the tasks at the top of the main screen change accordingly. This is a known system restriction: write down the changing nodes as they are,
 * However, according to partial support, it is recommended to use the same item as the virtual screen; Only when you have an independent focus and are passive do you count as failing.
 */
internal object MainScreenOutcome {
    fun of(changed: List<String>, focusShared: Boolean, who: String): CheckOutcome {
        if (changed.isEmpty()) return CheckOutcome.pass("top task unchanged ($who stayed on top)")
        val detail = "top task changed during: ${changed.joinToString()}"
        return if (focusShared) CheckOutcome.partial("$detail (virtual display has no own focus)", Advice.FocusShared)
        else CheckOutcome.fail(detail, Advice.MainScreenChanged)
    }
}
