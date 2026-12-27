package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.Verb

/** Share workspace videos to an app, only open the sharing page, and do not send them. */
internal object ShareVideo : ShareFileTool("phone_share_video", "video", "Video", "/workspace/out/video/clip.mp4") {
    override val verb = Verb.ShareVideo
    override val label = "Share videos to the app"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareVideo
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareVideo(packageName, path, text)
}
