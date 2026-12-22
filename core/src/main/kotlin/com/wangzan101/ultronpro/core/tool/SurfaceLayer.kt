package com.wangzan101.ultronpro.core.tool

import kotlinx.serialization.json.JsonObject

/**
 * The layer shared by interface capabilities (mobile phones, web pages) does what it does before and after each call: which screen is operated, a glance at the actual effect before and after the action, and the interface after the action is attached.
 * Wait for the interface to be stable and look like it is at this moment. The distributor only uses this interface and does not know the interface states such as screen reading, elements, and numbers; the specific implementation is provided by the assembly layer at the beginning.
 * The id of the screen capability.
 */
internal interface SurfaceLayer {
    /** The screen being operated at the moment; when no call is being made, it is the screen that was last successfully operated, and it is the first screen when the task starts. */
    val current: String

    /** When a call is started, it will be used on the [id] screen; if it is not a screen or is not specified, the current screen will be used. */
    fun enter(id: String?)

    /** When that call ends; [succeeded], its screen becomes the most recently operated screen. */
    fun leave(succeeded: Boolean)

    /** Which screen this tool acts on; if it is not a screen tool, it is null. */
    fun surfaceOf(tool: AgentTool?): String?

    /** The result given to the model when the tool on this screen is operated with the number of another screen (not executed); if it is not recognized or used, it is null. */
    fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution?

    /** This call is not on the interface (or does not go to [around]): the action target left last time is not retained. */
    fun skip()

    /**
     * Wrap up a tool for implementation: Before preparing for interface, [body] gets "the actual effects of this" and then finishes the interface
     * (Press [inlineScreen] to attach interface differences, attach pictures, report effects, and clear points obtained from looking at pictures).
     */
    suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution

    /** When it is on, the target element and anchor point are taken before the write operation is executed (set by the loop when the playback switch is on). */
    var captureTargets: Boolean

    /** For running records: the port number corresponding to the model number at this moment; if not, it is empty. */
    fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject

    /** What other reads are visible to the model at this moment (by number). */
    fun setVisible(ids: Set<String>)

    /** Wait until the recently operated screen is stable, up to [timeoutMs]; if the status cannot be read, return as usual. */
    suspend fun settle(timeoutMs: Long, stableRevision: Long?)

    /** The words that can be seen on the screen that was recently operated (one for each element, no number is registered); if not read, it will be empty. */
    suspend fun visibleText(): List<String>

    /**
     * Wait until [until] is established on the screen you recently operated on, or if you see an accident, the time limit is reached, or [interrupted] is true (the user interrupted), then wait no longer;
     * Time is calculated by [clock]. Screen reading does not register the number.
     */
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome

    /** The frame of the screen that was recently operated and its screen number; if it is protected or cannot be intercepted, it is null. */
    suspend fun imageNow(): Pair<ByteArray, Int>?

    /** What it looks like at the moment (the content and the screen are at the same moment); null when nothing is opened. The observation has not yet been recorded in the ledger. */
    suspend fun viewNow(): ToolDispatcher.Glance?

    /** The version of that place at this moment (mobile version, computer version of the web page); if not available or cannot be read, it is null. */
    suspend fun mode(): String?
}

/** Tasks that are not installed on any screen (the round in which the owner is not talking and only chatting in the group): there is no screen to see or wait for, the call is executed directly. */
internal object NoSurfaces : SurfaceLayer {
    override val current: String get() = ""
    override fun enter(id: String?) {}
    override fun leave(succeeded: Boolean) {}
    override fun surfaceOf(tool: AgentTool?): String? = null
    override fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution? = null
    override fun skip() {}
    override suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution) = body(false)
    override var captureTargets: Boolean = false
    override fun portRecord(tool: AgentTool?, args: JsonObject) = JsonObject(emptyMap())
    override fun setVisible(ids: Set<String>) {}
    override suspend fun settle(timeoutMs: Long, stableRevision: Long?) {}
    override suspend fun visibleText(): List<String> = emptyList()
    override suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean) = UntilOutcome(false, UntilOutcome.TIMEOUT, 0)
    override suspend fun imageNow(): Pair<ByteArray, Int>? = null
    override suspend fun viewNow(): ToolDispatcher.Glance? = null
    override suspend fun mode(): String? = null
}
