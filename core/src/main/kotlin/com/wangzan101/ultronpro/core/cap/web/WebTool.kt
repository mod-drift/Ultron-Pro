package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.screen.uistate.ScreenFamily
import com.wangzan101.ultronpro.core.screen.uistate.tools.ScreenTool
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext

/** Web-specific tool:Only when a web port is taken。 */
internal interface WebTool : AgentTool {
    override val capability: String get() = WEB
    override fun available(ctx: ToolContext) = ctx.web != null
}

/** Web capacity id,It's also a prefix to the web site's tool set.。 */
const val WEB = "web"

/** On the web page. press_key Just accept these keys.:Back to the car.、Back、Delete、Tab、Keys、Page Turn key。 */
private val KEYS = setOf(66, 160, 67, 112, 61, 19, 20, 21, 22, 92, 93)
private const val KEYS_HINT = "on a web page only Enter, Backspace, Delete, Tab, arrow and page keys are allowed"

/** The screen tool for the web page.:Read screen number as w Start,「Where?」Report site;Experience routes not to record web practices。 */
internal val WEB_FAMILY = ScreenFamily(
    WEB, snapshotPrefix = "w", placeKey = ScreenFamily.SITE_PLACE, keys = KEYS, keysHint = KEYS_HINT,
    ownPrompts = setOf("observe", "back"), emptyHint = "empty_page",
)

/** Web Group:The screen tools.,Plus the web-specific navigation.、Pages、Tab、Download Upload、Script、Wait、Leave this page after the mission.。By the order in which the model is sent。 */
internal object WebGroup {
    val tools: List<AgentTool> = ScreenTool.of(WEB_FAMILY) + listOf(
        Navigate, ReadPage, EvaluateJs, RunSiteCommand, Tabs, Downloads, Upload, SiteMode, WebScriptTool, Interact, Capture, WebWaitFor, KeepOpen,
    )
}
