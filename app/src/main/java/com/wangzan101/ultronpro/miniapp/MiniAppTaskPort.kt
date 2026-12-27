package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.core.miniapp.MiniAppPort
import com.wangzan101.ultronpro.core.miniapp.PageCaller
import com.wangzan101.ultronpro.core.miniapp.SaveOutcome
import com.wangzan101.ultronpro.core.miniapp.SaveRequest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * The small application port used for a task: exactly the same as [base]. In addition, I saved a small application ([SaveOutcome.Saved]) and wrote a batch of small applications into it.
 * ([ActionResult.Wrote]) and then call back [onMark]. On the dialogue page, draw a small application card and the line "Already recorded in <name>·Cancelled" under the answer in that round.
 * In the tool results, run does not contain the mini-application number, and the name is [nameOf]. Search by number (read registration, the caller is already in the background thread); the number cannot be found.
 * Callback errors are only logged and do not affect the results of the tool.
 * The small application bound to the dialogue is recognized by [bound] (the foreground dialogue and its sub-dialogue are considered the same dialogue, see [MiniApps.boundInDesk]). Check whether to expand this group at the beginning.
 */
class MiniAppTaskPort(
    private val base: MiniAppPort,
    private val nameOf: (String) -> String?,
    private val onMark: (MiniAppMark) -> Unit,
    private val bound: (String) -> String? = base::boundTo,
) : MiniAppPort by base {
    override fun boundTo(conversationId: String): String? = bound(conversationId)

    override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult =
        base.run(id, action, params, source, allowAsk, page).also { r ->
            if (r is ActionResult.Wrote) mark { MiniAppMark(id, nameOf(id)?.takeIf { it.isNotBlank() } ?: id, r.batch) }
        }

    override suspend fun save(req: SaveRequest): SaveOutcome =
        base.save(req).also { r ->
            if (r is SaveOutcome.Saved) mark { MiniAppMark(r.entry.id, r.entry.name) }
        }

    private inline fun mark(make: () -> MiniAppMark) {
        try {
            onMark(make())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UltronProLog.w(TAG, "could not note a mini app result for the chat", e)
        }
    }

    private companion object {
        const val TAG = "MiniAppTaskPort"
    }
}
