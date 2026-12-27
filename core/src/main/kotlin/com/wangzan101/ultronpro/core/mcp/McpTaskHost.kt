package com.wangzan101.ultronpro.core.mcp

import com.wangzan101.ultronpro.core.run.RunEventBus
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunSpec

/** The transport layer stub implements this interface, and external connections can only obtain IDs and event streams. */
fun interface McpTaskHost {
    fun submit(spec: RunSpec): McpTaskLink
}

class McpTaskLink(val id: RunId, val events: RunEventBus, val cancel: () -> Unit = {})
