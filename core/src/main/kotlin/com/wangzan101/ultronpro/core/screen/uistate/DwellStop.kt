package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.run.SKIPPED_FOR_NEW_MESSAGE
import com.wangzan101.ultronpro.core.tool.FAILURE_MESSAGES
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.fail
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The pages viewed on this website and this app in this task have reached the limit for screen changes: no more page changes or screen changes (see [PageLimitReached]). */
const val PAGE_LIMIT = "page_limit"

/** If the pause before page or screen change does not allow this action to be done: the caller does not do it, but presses [code] to report (see [dwellStopped]). Shared between web pages ([com.wangzan101.ultronpro.core.cap.web.PageDwell]) and apps (phone ability stays). */
internal sealed class DwellStop(message: String) : Exception(message) {
    abstract val code: String
    /** Details attached after the instructions; Not null. */
    open val detail: String? get() = null
}

/** In this task, the website's page and the app that restricts browsing speed have reached the screen limit: no more page changes or screen changes, first answer or ask the user. [site] is the website hostname or app package name. */
internal class PageLimitReached(val site: String, val pages: Int, val cap: Int, val scope: Scope) :
    DwellStop("ULTRON-PRO reached its per-task ${scope.label} budget for $site ($pages/$cap).") {
    enum class Scope(val wireName: String, val label: String) {
        APP_SCREENS("app_screens", "app screen"),
        WEB_PAGES("web_pages", "web page"),
    }

    override val code get() = PAGE_LIMIT
    override val detail get() = message
}

/** A user interrupted while staying: Not doing it this time, just read that sentence first. */
internal class DwellInterrupted : DwellStop("The pause before this action was cut short by a new message from the user.") {
    override val code get() = SKIPPED_FOR_NEW_MESSAGE
}

/** Tools that don't perform this action are the results: explain why they stopped and what to do next (when the limit is reached, attach the website and app and read a few pages). */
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
