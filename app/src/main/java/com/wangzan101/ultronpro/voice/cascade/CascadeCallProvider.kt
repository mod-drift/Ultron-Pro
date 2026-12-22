package com.wangzan101.ultronpro.voice.cascade

import com.wangzan101.ultronpro.calls.CallRealtimeProvider
import com.wangzan101.ultronpro.calls.CallRealtimeSession
import com.wangzan101.ultronpro.calls.CallVoiceProfile
import com.wangzan101.ultronpro.calls.VolcRealtimeCredentials
import com.wangzan101.ultronpro.calls.VolcRealtimeProtocol
import com.wangzan101.ultronpro.core.frontdesk.DeskBackground
import com.wangzan101.ultronpro.core.frontdesk.LlmBrain
import com.wangzan101.ultronpro.core.model.usage.ConversationMeter
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import kotlinx.serialization.json.JsonObject

/**
 * A standard call behind the realtime provider seam. The phone call's prompt becomes the thinking model's
 * instructions, and its keypad and ask-the-owner tools are offered as functions; credentials come from the voice models themselves.
 */
class CascadeCallProvider(
    private val engine: CascadeEngine,
    private val use: CallUse,
    private val language: String? = null,
    /** The trailing annotation of the phone front desk (the status of the task to which this call belongs) is taken once before each model adjustment; it is null when there is no task to which it belongs. */
    private val background: DeskBackground? = null,
    private val meter: ConversationMeter? = null,
    private val planner: TurnPlanner? = null,
    private val ignoreMarks: List<String> = emptyList(),
) : CallRealtimeProvider {
    override fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean) {
        engine.blocker(use)?.let { throw VoiceModelError.IncompleteConfig("Standard call is not ready: $it") }
    }

    override suspend fun connect(
        profile: CallVoiceProfile,
        credentials: VolcRealtimeCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean,
        languageTag: String?,
    ): CallRealtimeSession {
        // Operator telephone: Dial key + Telephone reception (only please host)
        val tools = if (enablePhoneDtmf) VolcRealtimeProtocol.phoneCallTools(languageTag).map { LlmBrain.toolSpec(it as JsonObject) } else emptyList()
        return engine.open(use, systemPrompt, tools, language, background = background, meter = meter,
            planner = planner, ignoreMarks = ignoreMarks)
    }
}
