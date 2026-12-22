package com.wangzan101.ultronpro.core.cap.web

/**
 * Before and after a web page action, if there is any change in the label of this task (the page opens a new window, the page closes itself, the old label is closed to make room for it), write a prompt to the model.
 * The web tool only works on the current label: if the current label has been changed and the model does not know it, it will think that there is no response after clicking it, or it will continue on the wrong page.
 */
object TabChanges {
    /** [actedOn] is the tag where this action is located; [reason] gives the reason for the closed tag (see tag pool). No changes is null. */
    fun describe(before: List<TabInfo>, after: List<TabInfo>, actedOn: String, reason: (String) -> String?): String? {
        val was = before.mapTo(HashSet()) { it.tabId }
        val now = after.associateBy { it.tabId }
        val opened = after.filter { it.tabId !in was }
        val closed = before.filter { it.tabId !in now }
        if (opened.isEmpty() && closed.isEmpty()) return null
        val current = after.firstOrNull { it.current }
        val parts = ArrayList<String>()
        for (t in opened) {
            val where = t.url.takeIf { it.isNotEmpty() && it != "about:blank" }?.let { " (${it.take(URL_CHARS)})" }.orEmpty()
            parts += "This opened a new tab ${t.tabId}$where" +
                if (t.current) " and it is now the current tab: the web_ tools act on it." else "."
        }
        for (t in closed) {
            val which = if (t.tabId == actedOn) " (the page you acted on)" else ""
            val why = when (reason(t.tabId)) {
                "limit" -> " to stay within the tab limit"
                "page_closed" -> " by the page itself"
                "crashed" -> " because it crashed"
                else -> ""
            }
            parts += "Tab ${t.tabId}$which was closed$why."
        }
        when {
            actedOn in now && current != null && current.tabId != actedOn ->
                parts += "The page you acted on stays open as tab $actedOn; switch back with web_tabs when you need it."
            actedOn !in now && current != null && opened.none { it.current } ->
                parts += "The current tab is now ${current.tabId}."
        }
        return parts.joinToString(" ")
    }

    private const val URL_CHARS = 120
}
