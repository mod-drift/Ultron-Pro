package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.action
import com.wangzan101.ultronpro.core.tool.ArgError
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.EvidenceLog
import com.wangzan101.ultronpro.core.tool.LinkPolicy
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.str
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Share a file in the workspace to an App (ACTION_SEND + EXTRA_STREAM) and open its sharing page on the ULTRON-PRO screen:
 * Only open, not send; recipients and "send" are done by the model on that page using a screen tool and sent still following the existing confirmation level.
 * The three tools of audio, picture, and video only differ in file type, copywriting, and the call on the screen.
 *
 * @param kind English category word (audio / image / video), spell in parameter description and error report
 * @param kindZh Chinese category words, spelled into observation text
 * @param pathExample The example path in the parameter path description
 */
internal abstract class ShareFileTool(
    toolName: String,
    private val kind: String,
    private val kindZh: String,
    pathExample: String,
) : PhoneTool {
    override val risk = Risk.Write
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef(toolName, Prompts.tool(toolName),
        mapOf(
            "package" to str("Exact package name of the app to share the $kind to, e.g. com.example.app."),
            "path" to str("Workspace $kind path, e.g. $pathExample."),
            "text" to str("Optional caption to share with the $kind, at most 2000 characters."),
        ),
        listOf("package", "path"))

    /** The step to actually open the sharing page on the screen. */
    protected abstract suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?): ActionResult

    override fun offered(ctx: ToolContext) = available(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val p = a.str("package")!!
        if (!LinkPolicy.PACKAGE.matches(p)) throw ArgError("package", "must be an Android package name")
        val path = a.str("path", max = 500)!!.trim()
        val prefix = SandboxPaths.WORKSPACE + "/"
        if (!path.startsWith(prefix) || path.removePrefix(prefix).split('/').any { it.isEmpty() || it == "." || it == ".." }) {
            throw ArgError("path", "must be a workspace $kind path under $prefix")
        }
        val text = a.str("text", max = 2000)
        // App, not this time
        ctx.refusedPay = null
        val r = ctx.action(share(ctx, p, path, text))
        if (r.content["ok"] != JsonPrimitive(true)) return r
        ctx.appOpened = true
        return r
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["package"] as? JsonPrimitive)?.content

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (r.content["ok"] != JsonPrimitive(true)) return emptyList()
        return listOfNotNull((o["package"] as? JsonPrimitive)?.content?.let { p ->
            Observation(ObsKind.Fact, "$name opened the ${kindZh} sharing page for $p (not sent out yet)", source = PHONE)
        })
    }
}
