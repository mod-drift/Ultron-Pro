package com.wangzan101.ultronpro.core.general

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.ArgError
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.CONFIRM_ACTIONS
import com.wangzan101.ultronpro.core.tool.CONFIRM_FIELD_MAX
import com.wangzan101.ultronpro.core.tool.HINT_PAYMENT_TAKEOVER
import com.wangzan101.ultronpro.core.tool.Outcome
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.capField
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.okObj
import com.wangzan101.ultronpro.core.tool.str
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.core.screen.uistate.confirmTarget
import com.wangzan101.ultronpro.core.screen.uistate.focus
import com.wangzan101.ultronpro.core.screen.uistate.lastSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.session

/**
 * Please ask the user for consent before the actual payment step (ordering, checkout, submission when there is an amount due on the screen, etc.); this is the only action on the screen that requires consent. The payment itself is not here, it is left to the user to pay by hand.
 * The front-end check of the report uses the screen that is re-read at this time (do not register the number, do not move the ref in the model hand).
 */
internal object RequestConfirmation : SurfaceAware {
    override val verb = Verb.RequestConfirmation
    override val label = "Please agree"
    override val risk = Risk.Read
    override val def = ToolDef("request_confirmation",
        Prompts.tool("request_confirmation"),
        mapOf(
            "action" to str("Kind of action that needs user approval: order for an order or checkout, send for sending/posting, submit for forms or confirmations, delete for destructive removal, other for another outward or uncertain action.", CONFIRM_ACTIONS),
            "target" to str("Who or where it happens (recipient, shop, item, page), as shown on screen. At most $CONFIRM_FIELD_MAX characters."),
            "content" to str("What will be sent, submitted, deleted or bought: message text, item, spec, quantity. At most $CONFIRM_FIELD_MAX characters."),
            "amount" to str("Amount and currency the user will pay, as shown on screen. Required for order; omit for steps that pay no money."),
            "app" to str(APP_NOTE),
        ), listOf("action", "target", "content", "app"))

    /** What to write in the app parameters depends on the screen of this task: if there is one screen, write the writing method of that piece, and if there are several screens, write one sentence each. */
    override fun def(ctx: ToolContext): ToolDef {
        val base = super.def(ctx)
        val surfaces = ctx.focus.surfaces
        val how = if (surfaces.size == 1) surfaces.single().targetNote
        else surfaces.joinToString("; ") { "on the ${it.id} screen, ${it.targetNote}" }
        return ToolDef(base.name, base.description, base.props + ("app" to str("$APP_NOTE: $how.")), base.required)
    }

    private const val APP_NOTE = "Where the action happens, as on screen now"

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        checkSurface(a, ctx)
        val action = a.str("action")!!.trim()
        val kind = IrrevAction.entries.firstOrNull { it.name == action }
            ?: throw ArgError("action", "must be one of ${CONFIRM_ACTIONS.joinToString("|")}")
        if (kind == IrrevAction.pay) {
            ctx.refusedPay = ConfirmationRequest(kind, capField(a.str("target", max = 10000)!!), capField(a.str("content", max = 10000)!!),
                a.str("amount", max = 10000)?.let(::capField), a.str("app")!!.trim())
            return fail("payment_requires_takeover", HINT_PAYMENT_TAKEOVER)
        }
        // The amount must be clearly stated for the order type; no amount is required for actions such as sending, submitting, deleting, etc. that do not cost money.
        if (kind == IrrevAction.order && a.str("amount")?.any(Char::isDigit) != true) throw ArgError("amount",
            "required for order: the total the user will pay, as shown on screen")
        val app = ctx.confirmTarget(a.str("app")!!.trim())
        val req = ConfirmationRequest(
            kind, capField(a.str("target", max = 10000)!!), capField(a.str("content", max = 10000)!!),
            a.str("amount", max = 10000)?.let(::capField), app,
        )
        val fg = ctx.session.peek()?.packageName ?: ctx.lastSnapshot?.packageName
        return ToolExecution(okObj { put("asked", true) }, outcome = Outcome.Confirm(req, fg))
    }
}
