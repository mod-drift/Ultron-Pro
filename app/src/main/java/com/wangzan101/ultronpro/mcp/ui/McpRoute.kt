package com.wangzan101.ultronpro.mcp.ui

/** The levels on the MCP server page: [List] is the homepage of this page (the service directory is also on this page), while the rest are for boot connections, service management, and custom servers. */
internal enum class McpRoute { List, Connect, Manage, Custom }

/**
 * Return to the previous level. The top bar back button and system back button are both guided by this table; [List] Returns null, indicating that returning again means leaving this page.
 * [customFrom] is the level from which the "custom server" enters (homepage or service management): return there without skipping a floor.
 */
internal fun McpRoute.up(customFrom: McpRoute): McpRoute? = when (this) {
    McpRoute.List -> null
    McpRoute.Connect -> McpRoute.List
    McpRoute.Manage -> McpRoute.List
    McpRoute.Custom -> customFrom
}

/** Allows [com.wangzan101.ultronpro.ui.NavSlide] to determine the hierarchy depth of whether to push or unstack. */
internal fun McpRoute.depth(customFrom: McpRoute): Int = when (this) {
    McpRoute.List -> 0
    McpRoute.Connect, McpRoute.Manage -> 1
    McpRoute.Custom -> if (customFrom == McpRoute.List) 1 else 2
}
