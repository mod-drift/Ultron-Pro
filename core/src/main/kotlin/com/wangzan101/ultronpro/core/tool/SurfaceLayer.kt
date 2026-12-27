package com.wangzan101.ultronpro.core.tool

import kotlinx.serialization.json.JsonObject

/**
 * The layer with interface capabilities (phone, webpage) shared before and after each call: which screen to operate, a quick look before and after actions to see the actual effect, attaching the interface after the action,
 * Waiting for the interface to stabilize and look like it at this moment. The distributor only uses this interface and does not recognize interface states such as screen reader, elements, or numbering; The specific implementation is provided by the assembly layer at the beginning.
 * The ID of the disabled capability refers to.
 */
internal interface SurfaceLayer {
    /** The screen currently being operated; No call is made during the most recent successful operation; the first part is at the start of the task. */
    val current: String

    /** One call starts and acts on the [id] screen; Not the screen or the current one used when not given. */
    fun enter(id: String?)

    /** That call ended; [succeeded] that screen becomes the most recent operation screen. */
    fun leave(succeeded: Boolean)

    /** Which screen does this tool work on? Screen tools are not null. */
    fun surfaceOf(tool: AgentTool?): String?

    /** When operating tools on another screen with the number of the other screen, the model results are given (do not execute); Cannot recognize or misuse null. */
    fun misaimed(tool: AgentTool, args: JsonObject, tools: ToolIndex): ToolExecution?

    /** This call is not on the interface (or did not reach [around]): the action target left last time is not retained. */
    fun skip()

    /**
     * Execute the tool once: First, prepare the interface, obtain the "Actual effect reported by the interface side this time," then perform the final touch
     * (Press [inlineScreen] to attach interface differences, attach images, report effects, and clear points obtained from viewing.)
     */
    suspend fun around(tool: AgentTool, args: JsonObject, inlineScreen: Boolean, body: suspend (reportsEffect: Boolean) -> ToolExecution): ToolExecution

    /** When enabled, retrieve the target element and anchor point before executing the write operation (when the playback switch is on, set by loop). */
    var captureTargets: Boolean

    /** For runtime records: the model number corresponds to the port number corresponding to the current moment; Nothing is empty. */
    fun portRecord(tool: AgentTool?, args: JsonObject): JsonObject

    /** Which readings the model can still see at this moment (by number). */
    fun setVisible(ids: Set<String>)

    /** Wait until the most recently operated screen stabilizes, at most [timeoutMs]; The unread status also returns as usual. */
    suspend fun settle(timeoutMs: Long, stableRevision: Long?)

    /** The most recently operated screen shows the characters visible at this moment (one per element, without numbering); If unreadable, it is null. */
    suspend fun visibleText(): List<String>

    /**
     * On the most recent screen, wait until [until] is valid, or if an unexpected event is detected, or if [interrupted] is true (user interjects), then stop waiting;
     * Time is calculated as [clock]. Screen readers do not register numbers.
     */
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome

    /** The frame and its frame number on the most recently operated screen; Protected, unintercepted is null. */
    suspend fun imageNow(): Pair<ByteArray, Int>?

    /** The current state (the content and the scene at the same moment); Null when nothing is open. The observations haven't been recorded in the ledger yet. */
    suspend fun viewNow(): ToolDispatcher.Glance?

    /** The version of the current location (mobile and desktop versions of the webpage); No or unreadable is null. */
    suspend fun mode(): String?
}

/** Tasks without a single screen installed (the group where the host is not speaking, only chatting): No screen to view, can wait, call and execute directly. */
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
