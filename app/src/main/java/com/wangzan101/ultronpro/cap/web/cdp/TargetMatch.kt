package com.wangzan101.ultronpro.cap.web.cdp

import com.wangzan101.ultronpro.core.cap.web.cdp.CdpTargetInfo

/** Tag mapping to DevTools targets: first write the tag in the tag, then evaluate and find each candidate target one by one. */
object TargetMatch {
    /** Place the global variable name of the tag on the page; Delete it once found. */
    const val KEY = "__ultronproDevtoolsMark"

    fun markScript(marker: String): String = "window['$KEY']='$marker';1"
    const val READ_SCRIPT = "window['$KEY']||''"
    const val CLEAR_SCRIPT = "delete window['$KEY'];1"

    /**
     * Target to try one by one: as long as the page is not connected by another client (including webSocketDebuggerUrl), and not claimed by another tag;
     * The URL and tag are the same as the current URL, which is usually the first (most likely).
     */
    fun candidates(targets: List<CdpTargetInfo>, claimed: Set<String>, tabUrl: String?): List<CdpTargetInfo> =
        targets.filter { it.type == "page" && it.webSocketDebuggerUrl != null && it.id !in claimed }
            .sortedBy { if (!tabUrl.isNullOrEmpty() && it.url == tabUrl) 0 else 1 }

    fun isMarker(value: String?, marker: String): Boolean = marker.isNotEmpty() && value == marker
}
