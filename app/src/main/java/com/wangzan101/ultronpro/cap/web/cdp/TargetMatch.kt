package com.wangzan101.ultronpro.cap.web.cdp

import com.wangzan101.ultronpro.core.cap.web.cdp.CdpTargetInfo

/** Correspondence between tags and DevTools targets: first write the tag in the tag, and then evaluate the candidate targets one by one to find it. */
object TargetMatch {
    /** The name of the global variable marked in the page; delete it after finding it. */
    const val KEY = "__ultronproDevtoolsMark"

    fun markScript(marker: String): String = "window['$KEY']='$marker';1"
    const val READ_SCRIPT = "window['$KEY']||''"
    const val CLEAR_SCRIPT = "delete window['$KEY'];1"

    /**
     * Targets to be tested one by one: as long as the page is not connected to other clients (with webSocketDebuggerUrl), and is not claimed by other tags;
     * The one with the same URL and the current URL of the label will be ranked first (most likely it will be).
     */
    fun candidates(targets: List<CdpTargetInfo>, claimed: Set<String>, tabUrl: String?): List<CdpTargetInfo> =
        targets.filter { it.type == "page" && it.webSocketDebuggerUrl != null && it.id !in claimed }
            .sortedBy { if (!tabUrl.isNullOrEmpty() && it.url == tabUrl) 0 else 1 }

    fun isMarker(value: String?, marker: String): Boolean = marker.isNotEmpty() && value == marker
}
