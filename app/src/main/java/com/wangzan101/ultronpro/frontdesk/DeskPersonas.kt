package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.core.frontdesk.DeskPersona
import com.wangzan101.ultronpro.core.prompt.PersonaPrompt
import com.wangzan101.ultronpro.settings.FeatureFlags

/**
 * The persona used by the front end at this moment is the same as the backstage task (see RunPrepStages): the set you choose in the settings is the same for all conversations;
 * When the personality function is disabled or not selected, it is the default form of address, and there is no personality layer. Withdraw once each chat round and call is answered once each time.
 */
fun deskPersona(app: UltronProApp): DeskPersona {
    val persona = if (FeatureFlags.get(app).persona()) app.personas.active() else null
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    return DeskPersona(assistant, persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) })
}
