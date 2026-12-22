package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.core.frontdesk.DeskPersona
import com.wangzan101.ultronpro.core.prompt.PersonaPrompt
import com.wangzan101.ultronpro.settings.FeatureFlags

/**
 * The personality used by the front desk at the moment is the same as the background task (see RunPrepStages): the one selected in the settings is the same for all conversations;
 * When the personality function is turned off or not selected, it is the default title and there is no personality layer. Take it once for each round of chat and each time the call is connected.
 */
fun deskPersona(app: UltronProApp): DeskPersona {
    val persona = if (FeatureFlags.get(app).persona()) app.personas.active() else null
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    return DeskPersona(assistant, persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) })
}
