package com.wangzan101.ultronpro.mcp.ui

/** Several layers in the MCP server page: [List] is the homepage of this page (the service directory is also on this page), and the rest are guided connections, service management and custom servers. */
internal enum class McpRoute { List, Connect, Manage, Custom }

/**
 * Return to the previous level. The return button on the top bar and the system return key all follow this list; [List] returns null, which means that you will leave this page if you return again.
 * [customFrom] is the "Custodian server" (head page or service management): return there on return without skipping one level.
 */
internal fun McpRoute.up(customFrom: McpRoute): McpRoute? = when (this) {
    McpRoute.List -> null
    McpRoute.Connect -> McpRoute.List
    McpRoute.Manage -> McpRoute.List
    McpRoute.Custom -> customFrom
}

/** For [com.wangzan101.ultronpro.ui.NavSlide] to determine the level depth of pushing or popping into the stack. */
internal fun McpRoute.depth(customFrom: McpRoute): Int = when (this) {
    McpRoute.List -> 0
    McpRoute.Connect, McpRoute.Manage -> 1
    McpRoute.Custom -> if (customFrom == McpRoute.List) 1 else 2
}
