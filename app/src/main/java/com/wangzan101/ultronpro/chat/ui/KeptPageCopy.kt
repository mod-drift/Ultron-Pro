package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.cap.web.KeptPageClose
import com.wangzan101.ultronpro.i18n.tr

/** What the interface says about the page left running in the background: how long it is left and why it was closed. */
object KeptPageCopy {
    /** "1 Hours 52 Minutes" "2 Hours" "8 Minutes"; less than a minute to say. */
    fun duration(ms: Long): String {
        val minutes = ((ms.coerceAtLeast(0) + 59_999) / 60_000).coerceAtLeast(1)
        val h = (minutes / 60).toInt()
        val m = (minutes % 60).toInt()
        return when {
            h == 0 -> tr(R.string.kept_m, m)
            m == 0 -> tr(R.string.kept_h, h)
            else -> tr(R.string.kept_hm, h, m)
        }
    }

    /** The text of the [ms] automatically closes (spelled in "...after.") remains. */
    fun closesIn(ms: Long): String = duration(ms)

    /** The reason for the switch off is that when you do not recognize (old record, not recorded), you say "ULTRON-PRO quit" */
    fun reason(wire: String?): String = when (KeptPageClose.of(wire)) {
        KeptPageClose.Expired -> tr(R.string.kept_reason_expired)
        KeptPageClose.Memory -> tr(R.string.kept_reason_memory)
        KeptPageClose.Crashed -> tr(R.string.kept_reason_crashed)
        KeptPageClose.User -> tr(R.string.kept_reason_user)
        KeptPageClose.Replaced -> tr(R.string.kept_reason_replaced)
        KeptPageClose.AppExit, null -> tr(R.string.kept_reason_app_exit)
    }

    /** The following sentence of the round: "The back office page is closed (cause); the reason is not taken (just now, or when ULTRON-PRO has been out) but the reason is not mentioned. */
    fun closedNote(wire: String?): String = if (KeptPageClose.of(wire) == null) tr(R.string.kept_closed_plain) else tr(R.string.kept_closed_note, reason(wire))
}
