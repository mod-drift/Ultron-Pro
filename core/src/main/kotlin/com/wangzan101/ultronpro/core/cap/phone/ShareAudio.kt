package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.Verb

/** Share a workspace audio to an App, only open the sharing page and do not send it out. */
internal object ShareAudio : ShareFileTool("phone_share_audio", "audio", "Audio", "/workspace/out/audio/line.wav") {
    override val verb = Verb.ShareAudio
    override val label = "Share audio to App"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareAudio
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareAudio(packageName, path, text)
}
