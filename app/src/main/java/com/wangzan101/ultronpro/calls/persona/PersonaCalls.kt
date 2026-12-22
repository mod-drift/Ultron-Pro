package com.wangzan101.ultronpro.calls.persona

import android.content.Context
import android.util.Log
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.calls.CallScenes
import com.wangzan101.ultronpro.calls.CallTaskBrief
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.decision.DecisionPolicy
import com.wangzan101.ultronpro.frontdesk.deskModel
import com.wangzan101.ultronpro.frontdesk.phoneEffortCap
import com.wangzan101.ultronpro.settings.DecisionSettings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Connect the prepared lines of the character phone to the model of this phone. */
internal object PersonaCalls {
    /**
     * Planner for standard calls with outgoing tasks: Use the thinking model of the phone to write lines (the gears are the same as those of the phone), and use the decision-making service to select sentences.
     * If the decision-making service is not configured or the thinking model cannot be built, it will be null, and the call will be processed as usual.
     */
    fun planner(context: Context, cfg: CallPersonaConfig, brief: CallTaskBrief): CallPlanner? {
        val app = context.applicationContext
        val decision = runCatching { DecisionSettings.get(app).createModel() }.getOrNull() ?: return null
        val model = runCatching { deskModel(app, effortCap = phoneEffortCap) }.getOrNull() ?: return null
        return CallPlanner(
            cfg = cfg,
            task = PersonaPrompt.task(brief),
            commonAsks = brief.sceneKind?.let(CallScenes::commonAsksZh),
            chat = { system, user ->
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(user)), Author.User)), emptyList())
                    .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            },
            decide = { state, intro, options ->
                val choice = decision.choose(buildJsonObject { state.forEach { (k, v) -> put(k, v) } }, intro, options, null)
                choice.choice to choice.probability
            },
            threshold = DecisionPolicy.MIN_PROBABILITY,
            log = { if (BuildConfig.DEBUG) Log.d("UltronProPersona", it) },
        )
    }
}
