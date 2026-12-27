package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.safety.gate.GateTarget
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.core.workspace.WorkspacePathCheck
import com.wangzan101.ultronpro.core.screen.uistate.action
import com.wangzan101.ultronpro.core.screen.uistate.withPortRef

/**
 * Assign files from the workspace to file controls on the page; Key file controls are as irreversible as clicking them.
 * The method is to actually click and catch the file selection box that pops up on the page, so you can click either the file input box itself (role file) or the page's own "Select File" button
 * (The common method is to hide the real input box, which is not on the reading screen); When the selection box doesn't pop up, the port reports upload_not_opened.
 */
internal object Upload : WebTool {
    override val verb = Verb.Upload
    override val label = "Upload files"
    override val risk = Risk.External
    override val gateTarget = GateTarget.FileControl
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("web_upload",
        Prompts.tool("web_upload", "max_files" to UPLOAD_MAX_FILES, "workspace" to WORKSPACE_PREFIX),
        mapOf(
            "ref" to str("ref of the file input (role file) or of the page's own button for choosing files, from the latest web_observe/web_list_elements."),
            "snapshotId" to str("snapshotId of that web_observe/web_list_elements result."),
            "paths" to buildJsonObject {
                put("type", "array"); put("description", "1-$UPLOAD_MAX_FILES workspace paths, e.g. /workspace/inbox/photo.jpg.")
                put("minItems", 1); put("maxItems", UPLOAD_MAX_FILES); put("items", buildJsonObject { put("type", "string") })
            },
        ), listOf("ref", "snapshotId", "paths"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val ref = a.ref()!!
        val paths = a.strList("paths", 1, UPLOAD_MAX_FILES)!!.map(String::trim)
        // If you don't receive a workspace check, it's always considered a cross-boundary: better not to upload than to hand over files outside the workspace to the page
        val pathCheck = ctx.workspacePath ?: { WorkspacePathCheck.Outside }
        for (p in paths) {
            val check = if (!workspaceShaped(p)) WorkspacePathCheck.Outside else pathCheck(p)
            when (check) {
                WorkspacePathCheck.Outside -> return fail("path_outside_workspace",
                    Feedback.format("upload.outside", "path" to p, "workspace" to WORKSPACE_PREFIX))
                WorkspacePathCheck.NotFound -> return fail("file_not_found", Feedback.format("upload.not_found", "path" to p))
                WorkspacePathCheck.Ok -> Unit
            }
        }
        // When stable numbering is on, the number in the model's hand must first be switched back to the port number and port screen; Submit the expiration reason to the unified ref_expired as is
        return ctx.withPortRef(ref) { r -> ctx.action(ctx.web!!.upload(r!!.first, r.second, paths)) }
    }

    /** /workspace/ and none . And: Sections, paths without continuous slashes; The rest is handed over to the app side for standardization before judgment. */
    private fun workspaceShaped(p: String): Boolean {
        if (!p.startsWith(WORKSPACE_PREFIX) || "//" in p) return false
        return p.removePrefix(WORKSPACE_PREFIX).split('/').none { it == "." || it == ".." || it.isEmpty() }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) =
        (o["paths"] as? JsonArray)?.joinToString(", ") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
}
