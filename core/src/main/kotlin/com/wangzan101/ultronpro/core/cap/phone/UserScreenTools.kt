package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.Entry
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.screen.uistate.action
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Take over the app currently open on the user's screen: move the entire task to the Agent's screen, pause on the user's page and continue working; If you can't move, return to the Agent screen and open the same app as usual.
 */
internal object TakeUserApp : PhoneTool {
    override val verb = Verb.TakeUserApp
    override val label = "Take over the app on your screen"
    override val risk = Risk.Write
    override val entry = Entry.Opens
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("phone_take_user_app", Prompts.tool("phone_take_user_app"), emptyMap(), emptyList())

    /** I didn't know the apps I was connecting beforehand, so I didn't switch the screen first. */
    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        ctx.refusedPay = null
        val r = ctx.action(ctx.phone.screen.takeUserApp())
        if (r.content["ok"] == JsonPrimitive(true)) ctx.appOpened = true
        return r
    }
}

/** Move the app currently in use on the Agent screen to the top of the user screen and return it to the user. */
internal object PresentToUser : PhoneTool {
    override val verb = Verb.PresentToUser
    override val label = "Place the app back on your screen"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef("phone_present_to_user", Prompts.tool("phone_present_to_user"), emptyMap(), emptyList())

    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.action(ctx.phone.screen.presentToUser())
}
