package com.wangzan101.ultronpro.mcp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Return within the MCP server page: only go back to the previous level each time, and the homepage will not leave this page; the custom server returns to the level where it came in. */
class McpRouteTest {
    @Test
    fun backGoesUpOneLevelAtATime() {
        assertNull(McpRoute.List.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Connect.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Manage.up(McpRoute.List))
    }

    @Test
    fun customServerReturnsToWhereItWasOpened() {
        assertEquals(McpRoute.List, McpRoute.Custom.up(McpRoute.List))
        // When editing from the service management page, editing is not empty, and the caller passes Manage
        assertEquals(McpRoute.Manage, McpRoute.Custom.up(McpRoute.Manage))
    }

    @Test
    fun depthReflectsHierarchy() {
        assertEquals(0, McpRoute.List.depth(McpRoute.List))
        assertEquals(1, McpRoute.Connect.depth(McpRoute.List))
        assertEquals(1, McpRoute.Manage.depth(McpRoute.List))
        assertEquals(1, McpRoute.Custom.depth(McpRoute.List))
        assertEquals(2, McpRoute.Custom.depth(McpRoute.Manage))
    }
}
