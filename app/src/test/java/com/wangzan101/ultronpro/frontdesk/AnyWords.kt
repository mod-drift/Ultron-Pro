package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.core.frontdesk.DeskWords

/** For testing purposes: Recognize all the original words and hand them over as they are (for testing purposes, not for verification purposes). */
object AnyWords : DeskWords {
    override fun said(fragment: String): String = fragment
    override fun saidNow(fragment: String): String = fragment
}
