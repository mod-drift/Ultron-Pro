package com.wangzan101.ultronpro.core.action

/** How to save the substep image: Give it to the caller (save each step in its own order), save the interface on the spot when the interface changes, or not. */
enum class Frames { Caller, WhenChanged, None }

/** Who should be written for when being stopped: model (Chinese description, confirmation process), page script (error received by the script), and the caller according to the code. */
enum class RefusalStyle { Model, Script, Code }

/**
 * Where one source intentionally differs from another, I will only write here; The execution order itself is the same for all sources.
 * [source] is the source in the runtime log.
 */
data class OriginPolicy(
    val source: String,
    /** Payment can be approved with user consent; Other sources stop at the point of payment and return the model, never assuming user consent. */
    val usesGrant: Boolean,
    /** If you don't have a confirmed stage, it's also considered irreversible: if the stepping hits, it stops, not relying on the stage. */
    val judgeWithoutGate: Boolean,
    /** Cannot find which element the point is on: true does not execute; false lets it go but leaves a mark. */
    val refuseUnresolved: Boolean,
    /** Before the caller reads the screen, it has just waited for the lock screen level (playback must be checked by the next screen after the wait), so do not wait again before execution. */
    val gatedByCaller: Boolean,
    /** Reads are only counted in the call to which they belong, and at most do not remind or stop tasks (polling reads in page scripts). */
    val isolatedReads: Boolean,
    /** At most, wait this long for a single action; when you reach the point, press action_timeout to return (if the action is not finished, let the caller read the screen first and then continue). */
    val actionCapMs: Long,
    /** Once an action starts, complete it and record it (cannot be undone): page script timeouts and task cancellations cannot be pinched in the middle. */
    val finishOnceStarted: Boolean = false,
    val frames: Frames,
    /** Record the target elements and the pre- and backward anchor points of the route (when playback is enabled). */
    val routeTargets: Boolean,
    /** The call blocked by the confirmed level itself was a result handed over to the model and recorded in the runtime log as usual. */
    val recordsRefusal: Boolean,
    val refusals: RefusalStyle,
)

/** Where does a move come from? [step] is the cycle it is in. */
sealed interface Origin {
    val step: Int
    val policy: OriginPolicy

    /** A single tool call of the model. */
    data class Model(override val step: Int) : Origin {
        override val policy get() = MODEL
    }

    /** do_steps A step inside. */
    data class Batch(override val step: Int) : Origin {
        override val policy get() = BATCH
    }

    /** An action in web_script `ultronpro.*`. */
    data class Script(override val step: Int) : Origin {
        override val policy get() = SCRIPT
    }

    /** Experience replay step (unadjusting the model). */
    data object Replay : Origin {
        override val step = 0
        override val policy get() = REPLAY
    }

    /** Low-level tool calls on the MCP server; No model is available, but the same execution entry point still must be passed. */
    data class McpTool(override val step: Int) : Origin {
        override val policy get() = MCP_TOOL
    }

    companion object {
        /** Maximum limit for one page script action: open the website and wait at most 20 seconds to load, then leave some space to quiet the page. */
        const val SCRIPT_ACTION_CAP_MS = 40_000L
        /**
         * The rest comes from the total time limit of a single action: only the action that gets stuck and doesn't have a time limit. It should be better than the tool with the longest built-in time limit (sandbox command timeoutSec up to 600 seconds,
         * Waiting for other tasks to release the app for up to 180 seconds) is longer, so don't cut them off prematurely; Follow-up, takeover, confirmation, and other user time are not included in the actions and are not restricted by them.
         */
        const val ACTION_CAP_MS = 11 * 60_000L

        // Only models can be approved for payment with user consent in a single step; Other sources stop and return payments upon receipt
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
        // A script is a program on a webpage and cannot be used as a replay step of the route
        private val SCRIPT = OriginPolicy(
            "script", usesGrant = false, judgeWithoutGate = true, refuseUnresolved = true,
            gatedByCaller = false, isolatedReads = true, actionCapMs = SCRIPT_ACTION_CAP_MS, finishOnceStarted = true, frames = Frames.WhenChanged, routeTargets = false,
            recordsRefusal = false, refusals = RefusalStyle.Script,
        )
        // Playback matches the model step in one step: no confirmation level is assigned if not assigned to the stage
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
