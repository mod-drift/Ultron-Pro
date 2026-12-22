package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.run.SKIPPED_FOR_NEW_MESSAGE
import com.wangzan101.ultronpro.core.tool.FAILURE_MESSAGES
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.fail
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The pages viewed in this task on this website and the screens changed by this App have reached the upper limit: no more page or screen changes (see [PageLimitReached]). */
const val PAGE_LIMIT = "page_limit"

/** The pause before page change or screen change does not allow this action to be performed: the caller does not perform it and press [code] to report (see [dwellStopped]). The web page ([com.wangzan101.ultronpro.core.cap.web.PageDwell]) and App (mobile phone capability stay) are shared. */
internal sealed class DwellStop(message: String) : Exception(message) {
    abstract val code: String
    /** Details to append to the description; null if not. */
    open val detail: String? get() = null
}

/** In this task, the pages from this website and the app that limits browsing speed have reached the upper limit of screen changes: no more page or screen changes, answer or ask the user first. [site] is the website host name or App package name. */
internal class PageLimitReached(val site: String, val pages: Int, val cap: Int, val scope: Scope) :
    DwellStop("ULTRON-PRO reached its per-task ${scope.label} budget for $site ($pages/$cap).") {
    enum class Scope(val wireName: String, val label: String) {
        APP_SCREENS("app_screens", "app screen"),
        WEB_PAGES("web_pages", "web page"),
    }

    override val code get() = PAGE_LIMIT
    override val detail get() = message
}

/** The user interrupted during the stay: I won’t do it this time, read that sentence first. */
internal class DwellInterrupted : DwellStop("The pause before this action was cut short by a new message from the user.") {
    override val code get() = SKIPPED_FOR_NEW_MESSAGE
}

/** The result of the tool that does not perform this action: explain why it stopped and what to do next (when the limit is reached, attach the number of pages of this website and app that I have read). */
internal fun dwellStopped(e: DwellStop): ToolExecution {
    val failure = fail(e.code, listOfNotNull(FAILURE_MESSAGES.getValue(e.code), e.detail).joinToString(" "))
    if (e !is PageLimitReached) return failure
    val budget = buildJsonObject {
        put("scope", e.scope.wireName)
        put("target", e.site)
        put("used", e.pages)
        put("limit", e.cap)
    }
    return failure.with(content = JsonObject(failure.content + ("navigationBudget" to budget)))
}
