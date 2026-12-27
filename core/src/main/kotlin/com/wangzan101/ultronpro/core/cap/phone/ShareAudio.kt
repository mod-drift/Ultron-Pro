package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.Verb

/** Share audio from a workspace with an app, only open the share page, and do not send it. */
internal object ShareAudio : ShareFileTool("phone_share_audio", "audio", "Audio", "/workspace/out/audio/line.wav") {
    override val verb = Verb.ShareAudio
    override val label = "Share audio to the app"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareAudio
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareAudio(packageName, path, text)
}
