package com.wangzan101.ultronpro.core.cap.transcribe

import com.wangzan101.ultronpro.core.tool.AgentTool

internal object TranscribeGroup {
    val tools: List<AgentTool> = listOf(AudioTranscribe)
}
