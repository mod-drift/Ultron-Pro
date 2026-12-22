package com.wangzan101.ultronpro.core.cap.audio

import com.wangzan101.ultronpro.core.tool.AgentTool

/** Audio set: synthesize a sentence into a file, save the workspace audio into the music library, and let ULTRON-PRO take the initiative to say a sentence. Saving/speaking is only available with user permission. */
internal object AudioGroup {
    val tools: List<AgentTool> = listOf(AudioGenerate, AudioSave(ask = true), Speak)

    fun forTask(saveEnabled: Boolean, askBeforeSave: Boolean, speakTool: Boolean): List<AgentTool> = buildList {
        add(AudioGenerate)
        if (speakTool) add(Speak)
        if (saveEnabled) add(AudioSave(askBeforeSave))
    }
}
