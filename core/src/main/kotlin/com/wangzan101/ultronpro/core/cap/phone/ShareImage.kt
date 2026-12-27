package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.Verb

/** Share an image from the workspace with an app, only open the sharing page, and do not publish. */
internal object ShareImage : ShareFileTool("phone_share_image", "image", "Image",
    "/workspace/out/images/cat.png or /workspace/inbox/photo.jpg") {
    override val verb = Verb.ShareImage
    override val label = "Share images to the app"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareImage
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareImage(packageName, path, text)
}
