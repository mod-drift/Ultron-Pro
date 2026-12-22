package com.wangzan101.ultronpro.core.action

/** How to save the sub-step screen: leave it to the caller (the model steps are saved in their own order), save or not save on the spot when the interface changes. */
enum class Frames { Caller, WhenChanged, None }

/** The instructions are written to whom when stopped: model (Chinese description, confirmation process), page script (mistakes of script), caller's own code description. */
enum class RefusalStyle { Model, Script, Code }

/**
 * Intentional differences between one source and others are only written here; the order of execution itself is the same for all sources.
 * [source] is the source in the running record.
 */
data class OriginPolicy(
    val source: String,
    /** Payments can be released with user consent; other sources will stop when encountering payment and return the model, never assuming user consent. */
    val usesGrant: Boolean,
    /** It is also considered irreversible even if the level is not confirmed: the sub-step will stop when it hits, regardless of the level. */
    val judgeWithoutGate: Boolean,
    /** Cannot find which element the point is on: true does not execute; false releases but leaves traces. */
    val refuseUnresolved: Boolean,
    /** The caller has just waited for the lock screen level before reading the screen (playback must be checked on the screen after waiting), and will not wait again before execution. */
    val gatedByCaller: Boolean,
    /** Reads are only counted in the call to which they belong. At most, the task will be reminded and the task will not be stopped (polling read in the page script). */
    val isolatedReads: Boolean,
    /** This is the maximum time an action can wait until action_timeout is clicked to hand it over (the action is not completed yet, let the caller read the screen first and then continue). */
    val actionCapMs: Long,
    /** Once the action is started, complete it and record it (cannot be canceled): page script timeout or task cancellation cannot stop it in the middle. */
    val finishOnceStarted: Boolean = false,
    val frames: Frames,
    /** Remember the target element and front and rear anchor points of the route (when playback is on). */
    val routeTargets: Boolean,
    /** The call blocked by the confirmation level is itself the result of being handed over to the model, and will be recorded in the running record as usual. */
    val recordsRefusal: Boolean,
    val refusals: RefusalStyle,
)

/** Where does an action come from; [step] is the cycle round it is in. */
sealed interface Origin {
    val step: Int
    val policy: OriginPolicy

    /** A tool call for the model. */
    data class Model(override val step: Int) : Origin {
        override val policy get() = MODEL
    }

    /** A step in do_steps. */
    data class Batch(override val step: Int) : Origin {
        override val policy get() = BATCH
    }

    /** An `ultronpro.*` action in web_script. */
    data class Script(override val step: Int) : Origin {
        override val policy get() = SCRIPT
    }

    /** One step of experience playback (without adjusting the model). */
    data object Replay : Origin {
        override val step = 0
        override val policy get() = REPLAY
    }

    /** Low-level tool call of MCP server; no model, but still must go through the same execution entry. */
    data class McpTool(override val step: Int) : Origin {
        override val policy get() = MCP_TOOL
    }

    companion object {
        /** The upper limit for script actions on a page: open the URL and wait up to 20 seconds to load, then leave a margin until the page is quiet. */
        const val SCRIPT_ACTION_CAP_MS = 40_000L
        /**
         * The total time limit of an action from other sources: only actions that are stuck and have no time limit. Compared with the tool with the longest time limit (sandbox command timeoutSec, up to 600 seconds,
         * Wait for the release of the other task App up to 180 seconds) for longer, without cutting them off earlier; the time for asking, taking over, confirming, etc. is not in the action and is not limited to it.
         */
        const val ACTION_CAP_MS = 11 * 60_000L

        // Only the model will release payments with user consent in one step; the rest of the source stops and returns when the payment is made
        private val MODEL = OriginPolicy(
            "model", usesGrant = true, judgeWithoutGate = false, refuseUnresolved = false,
            gatedByCaller = false, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.Caller, routeTargets = true,
            recordsRefusal = true, refusals = RefusalStyle.Model,
        )
        private val BATCH = OriginPolicy(
            "batch", usesGrant = false, judgeWithoutGate = true, refuseUnresolved = true,
            gatedByCaller = false, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.WhenChanged, routeTargets = true,
            recordsRefusal = false, refusals = RefusalStyle.Code,
        )
        // Script is a program on the web page and cannot be replayed as a step in the route
        private val SCRIPT = OriginPolicy(
            "script", usesGrant = false, judgeWithoutGate = true, refuseUnresolved = true,
            gatedByCaller = false, isolatedReads = true, actionCapMs = SCRIPT_ACTION_CAP_MS, finishOnceStarted = true, frames = Frames.WhenChanged, routeTargets = false,
            recordsRefusal = false, refusals = RefusalStyle.Script,
        )
        // Relays are in line with model one step: not judged when no level of confirmation is available
        private val REPLAY = OriginPolicy(
            "replay", usesGrant = false, judgeWithoutGate = false, refuseUnresolved = true,
            gatedByCaller = true, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.None, routeTargets = true,
            recordsRefusal = false, refusals = RefusalStyle.Code,
        )
        private val MCP_TOOL = OriginPolicy(
            "mcp_tool", usesGrant = false, judgeWithoutGate = true, refuseUnresolved = true,
            gatedByCaller = false, isolatedReads = false, actionCapMs = ACTION_CAP_MS, frames = Frames.None, routeTargets = false,
            recordsRefusal = true, refusals = RefusalStyle.Code,
        )
    }
}
