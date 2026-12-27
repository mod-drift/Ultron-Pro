package com.wangzan101.ultronpro.cap.phone.shell

/** Synchronize keyboard injection results and ASCII range; Control characters may trigger other actions in the editor and are not input as text. */
internal object AsciiTextKeys {
    const val NOT_SENT = 0
    const val DISPATCHED = 1
    const val UNCONFIRMED = 2

    fun supports(text: String): Boolean = text.length in 1..256 && text.all { it in ' '..'~' }
}
