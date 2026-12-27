package com.wangzan101.ultronpro.core.cap.audio

import com.wangzan101.ultronpro.core.tool.AgentTool

/** Audio group: Combine a paragraph into a file, save workspace audio to the music library, and let ULTRON-PRO proactively say something. Save/speak is only available with user permission. */
internal object AudioGroup {
    val tools: List<AgentTool> = listOf(AudioGenerate, AudioSave(ask = true), Speak)

    fun forTask(saveEnabled: Boolean, askBeforeSave: Boolean, speakTool: Boolean): List<AgentTool> = buildList {
        add(AudioGenerate)
        if (speakTool) add(Speak)
        if (saveEnabled) add(AudioSave(askBeforeSave))
    }
}
