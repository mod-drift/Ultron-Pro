package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.calls.PhoneCallPort
import com.wangzan101.ultronpro.core.device.DeviceAccess
import com.wangzan101.ultronpro.core.miniapp.InstallResult
import com.wangzan101.ultronpro.core.miniapp.MiniAppPort
import com.wangzan101.ultronpro.core.miniapp.PackageContent
import kotlinx.serialization.json.JsonObject

/** A tool for computers: name, description, parameter JSON Schema, read-only. MCP interface with tools/list and HTTP is the same. */
data class RemoteTool(val name: String, val description: String, val schema: JsonObject, val readOnly: Boolean)

/** Incorrect tool parameters: MCP returns tool error, HTTP interface returns 400 invalid_argument. */
class RemoteToolError(message: String) : Exception(message)

/**
 * Mobile phone capabilities that can be directly used by the computer outside of tasks: screen bright/unlock, calls, and small applications. MCP (`ultronpro_*` tools) and HTTP interface (`/api/v1/device`,
 * `/calls`, `/miniapps`, the CLI uses) to call the same one. The parameter names and checksum results are the same, so there is no need to write a different set for both sides.
 * The corresponding tool does not exist when a certain capability is not passed in (for example, the screen is not turned on through the gateway).
 */
class PhoneTools(
    device: DeviceAccess? = null,
    calls: PhoneCallPort? = null,
    miniapps: MiniAppPort? = null,
    /** Install an .ultronproapp (same path as the import page); when it is null, there is no ultronpro_miniapp_import. */
    miniappInstall: (suspend (PackageContent) -> InstallResult)? = null,
) {
    private val deviceTools = device?.let(::DeviceTools)
    private val callTools = calls?.let(::CallTools)
    private val miniAppTools = miniapps?.let { MiniAppTools(it, miniappInstall) }

    val tools: List<RemoteTool> = deviceTools?.tools.orEmpty() + callTools?.tools.orEmpty() + miniAppTools?.tools.orEmpty()

    fun has(name: String) = tools.any { it.name == name }

    /** Throws [RemoteToolError] if the parameters are incorrect. */
    suspend fun call(name: String, args: JsonObject): JsonObject {
        return when {
            deviceTools?.tools?.any { it.name == name } == true -> deviceTools.call(name, args)
            callTools?.tools?.any { it.name == name } == true -> callTools.call(name, args)
            miniAppTools?.tools?.any { it.name == name } == true -> miniAppTools.call(name, args)
            else -> throw RemoteToolError("Unknown tool: $name")
        }
    }

    companion object {
        /** Path on the HTTP interface (under /api/v1) → method with the MCP tool of the same name. */
        val HTTP_ROUTES: Map<String, Pair<String, String>> = mapOf(
            "/device/wake" to ("POST" to DeviceTools.WAKE),
            "/device/unlock" to ("POST" to DeviceTools.UNLOCK),
            "/calls" to ("GET" to CallTools.STATE),
            "/calls/dial" to ("POST" to CallTools.DIAL),
            "/calls/answer" to ("POST" to CallTools.ANSWER),
            "/calls/hangup" to ("POST" to CallTools.HANGUP),
            "/calls/takeover" to ("POST" to CallTools.TAKEOVER),
            "/miniapps" to ("GET" to MiniAppTools.LIST),
            "/miniapps/authoring" to ("GET" to MiniAppTools.AUTHORING),
            "/miniapps/open" to ("POST" to MiniAppTools.OPEN),
            "/miniapps/query" to ("POST" to MiniAppTools.QUERY),
            "/miniapps/run" to ("POST" to MiniAppTools.RUN),
            "/miniapps/save" to ("POST" to MiniAppTools.SAVE),
            "/miniapps/import" to ("POST" to MiniAppTools.IMPORT),
        )
    }
}
