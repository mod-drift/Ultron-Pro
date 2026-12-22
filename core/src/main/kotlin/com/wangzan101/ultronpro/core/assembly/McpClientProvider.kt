package com.wangzan101.ultronpro.core.assembly

import com.wangzan101.ultronpro.core.cap.mcp.McpCapability
import com.wangzan101.ultronpro.core.cap.mcp.McpConnection
import com.wangzan101.ultronpro.core.cap.mcp.mcpAssemblyReason
import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.tool.AgentTool

internal class McpClientProvider(private val connection: McpConnection) : CapabilityProvider {
    override val id: String = "mcp:${connection.endpoint.serverId}"
    override fun open(spec: RunSpec): Capability = try {
        McpCapability(connection, id)
    } catch (e: Exception) {
        McpFailedCapability(id, connection.endpoint.serverId, mcpAssemblyReason(e))
    }
}

/** If the directory or capability construction fails, only this server will be removed; the error will be left in the prompt to prevent it from bringing down other capabilities. */
private class McpFailedCapability(
    override val id: String,
    private val serverId: String,
    private val reason: String,
) : Capability {
    override fun status() = CapabilityStatus.Unavailable("MCP server '$serverId' could not be assembled: $reason")
    override fun tools(): List<AgentTool> = emptyList()
    override fun sections(env: PromptEnv): List<String> = listOf(
        "MCP server '$serverId' could not be assembled: $reason. Its tools are unavailable; other capabilities remain available.",
    )
}
