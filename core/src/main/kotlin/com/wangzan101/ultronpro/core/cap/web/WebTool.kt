package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.screen.uistate.ScreenFamily
import com.wangzan101.ultronpro.core.screen.uistate.tools.ScreenTool
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext

/** Web-specific tools: only provided when connected to webpage ports. */
internal interface WebTool : AgentTool {
    override val capability: String get() = WEB
    override fun available(ctx: ToolContext) = ctx.web != null
}

/** The ID of the webpage capability is also the prefix of the tool's name on the webpage. */
const val WEB = "web"

/** On web pages, press_key only accepts these keys: Enter, Backspace, Delete, Tab, Arrow keys, and Page Turn. */
private val KEYS = setOf(66, 160, 67, 112, 61, 19, 20, 21, 22, 92, 93)
private const val KEYS_HINT = "on a web page only Enter, Backspace, Delete, Tab, arrow and page keys are allowed"

/** Webpage screen tools: screen numbers starting with 'w', 'location' to announce the site; The experience route does not record the practices on the website. */
internal val WEB_FAMILY = ScreenFamily(
    WEB, snapshotPrefix = "w", placeKey = ScreenFamily.SITE_PLACE, keys = KEYS, keysHint = KEYS_HINT,
    ownPrompts = setOf("observe", "back"), emptyHint = "empty_page",
)

/** Webpage Group: That set of screen tools, plus web-specific navigation, page reading, tabs, download and upload, scripts, waiting, and leaving this page after tasks end. In the order they are sent to the model. */
internal object WebGroup {
    val tools: List<AgentTool> = ScreenTool.of(WEB_FAMILY) + listOf(
        Navigate, ReadPage, EvaluateJs, RunSiteCommand, Tabs, Downloads, Upload, SiteMode, WebScriptTool, Interact, Capture, WebWaitFor, KeepOpen,
    )
}
