package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.Verb

/** Share a picture in the workspace to an App. It only opens the sharing page and does not send it out. */
internal object ShareImage : ShareFileTool("phone_share_image", "image", "Picture",
    "/workspace/out/images/cat.png or /workspace/inbox/photo.jpg") {
    override val verb = Verb.ShareImage
    override val label = "Share pictures to App"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareImage
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareImage(packageName, path, text)
}
