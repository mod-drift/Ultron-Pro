package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.cap.web.KeptPageClose
import com.wangzan101.ultronpro.i18n.tr

/** The page left running in the background shows the interface explanation: how much time is left, why it was closed. */
object KeptPageCopy {
    /** "1 hour 52 minutes", "2 hours", "8 minutes"; Less than a minute is a minute to say. */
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

    /** Still left with [ms] when automatically closing (spelled in "... Automatically closed later). */
    fun closesIn(ms: Long): String = duration(ms)

    /** Reasons for shutting down; If you can't recognize it (old record, forgot to record), press 'ULTRON-PRO has exited' to say. */
    fun reason(wire: String?): String = when (KeptPageClose.of(wire)) {
        KeptPageClose.Expired -> tr(R.string.kept_reason_expired)
        KeptPageClose.Memory -> tr(R.string.kept_reason_memory)
        KeptPageClose.Crashed -> tr(R.string.kept_reason_crashed)
        KeptPageClose.User -> tr(R.string.kept_reason_user)
        KeptPageClose.Replaced -> tr(R.string.kept_reason_replaced)
        KeptPageClose.AppExit, null -> tr(R.string.kept_reason_app_exit)
    }

    /** The next sentence in that round: "Backend webpage is closed (reason)"; If I haven't noted the reason yet (just shut down or left ULTRON-PRO midway), I won't mention it. */
    fun closedNote(wire: String?): String = if (KeptPageClose.of(wire) == null) tr(R.string.kept_closed_plain) else tr(R.string.kept_closed_note, reason(wire))
}
