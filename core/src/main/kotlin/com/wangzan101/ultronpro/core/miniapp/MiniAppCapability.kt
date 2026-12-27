package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ToolContext

/** Small Application Capability (Design Draft §10.1): A fixed set of tools that does not change with the number of small applications; Do not install when there is no port. */
const val MINIAPP = "miniapp"

/**
 * A small application capability for a task. Tools only go through [port]; [[spec] Provides run number, dialog, read-only, and [RunSpec.miniappScope].
 * [mentioned] Determine whether the name of a particular app was mentioned in this conversation (whether this group was expanded at the start).
 */
internal class MiniAppCapability(
    val port: MiniAppPort,
    val spec: RunSpec,
    private val mentioned: (String) -> Boolean,
) : Capability {
    // Mini application ID → Improvement signals that appear in this task (Design Draft §11.5), handed over to the port at the end of the task
    private val signals = LinkedHashMap<String, MutableSet<String>>()

    /** The tool notes an improvement signal: `rejected_params` (parameter rejected), `raw_sql` (using read-only SQL). */
    @Synchronized fun note(id: String, signal: String) {
        signals.getOrPut(id) { linkedSetOf() } += signal
    }

    @Synchronized private fun drain(): Map<String, Set<String>> = signals.mapValues { it.value.toSet() }.also { signals.clear() }

    // After the data saving was rejected (miniapp_needs_confirm), the user responded whether it was (Design Draft §11.3: Model ask_user asked the user before it was brought
    // confirmDestructive restore). If the user rejects and then responds, this time confirmDestructive counts; After calculating once, clear it; next time delete data, ask again
    private var lossRefused = false
    private var answeredSinceRefusal = false

    /** A save attempt to delete data was refused: only after the user responded did the confirmDestructive count. */
    @Synchronized fun lossRefused() {
        lossRefused = true
        answeredSinceRefusal = false
    }

    /** Does confirmDestructive count this time: After the last data deletion save was rejected, the user responded. */
    @Synchronized fun lossAgreed(): Boolean = lossRefused && answeredSinceRefusal

    /** The deleted data that the user agreed to saved was saved: agreed to be used only once, asked again for the next deletion. */
    @Synchronized fun lossSaved() {
        lossRefused = false
        answeredSinceRefusal = false
    }

    /**
     * The line entry entry for this task into the mini application is under whose name ('_source'): the record running for the data source 'feed:<Data source id>', just like the notification data source written directly.
     * The list shows "Auto-memorized"; Other notes 'ultronpro:<Run number>'.
     */
    val writer: String get() = spec.miniappFeed?.takeIf { spec.miniappScope != null }?.let { "feed:$it" } ?: "ultronpro:${spec.id.value}"

    /**
     * The fixed ending in the data source's Run: goal (in English, with the mini app ID) is not user-based; the reply language should only be based on the goal written by the data source.
     * For page faction activity (ask_ultronpro), the target value is uniformly removed from [com.wangzan101.ultronpro.core.agent.UserWords], so don't worry about it here.
     */
    override fun userWords(text: String): String = if (spec.miniappScope != null) Feeds.ownGoal(text) else text

    /** The user has answered (answered follow-up questions like ask_user). */
    override fun onUserAnswered(ctx: ToolContext) {
        synchronized(this) { if (lossRefused) answeredSinceRefusal = true }
    }

    // Mini app ID → name, whether it was written by someone else: the input result should specify which mini app it was written in, and if someone else wrote it, tag it as untrustworthy;
    // No need to list them every time (the list counts rows in each table)
    private val known = HashMap<String, IndexApp>()

    /** When listing them once, jot them down casually. */
    @Synchronized fun remember(apps: List<IndexApp>) {
        apps.forEach { known[it.id] = it }
    }

    /** If you haven't seen it in this quest, list it again. */
    @Synchronized private fun known(id: String): IndexApp? = known[id] ?: run {
        remember(port.list())
        known[id]
    }

    /** The name of the app; If not, use the id. */
    fun nameOf(id: String): String = known(id)?.name ?: id

    /**
     * Imported, directory-based small applications: their descriptions, forUltronPro, and files are all written by others (Design Draft §4).
     * If you relist and can't find the source, treat it as someone else's writing: better to add another layer of marking than treat others' words as your own.
     */
    fun foreign(id: String): Boolean = known(id)?.foreign ?: true

    /** After saving it, the name may change: record the new one; The one preserved according to the source ([foreign]), no guess. */
    @Synchronized fun named(id: String, name: String, foreign: Boolean) {
        known[id] = known[id]?.copy(name = name, foreign = foreign) ?: IndexApp(id, name, "", emptyMap(), 0, 0, foreign)
    }

    override val id = MINIAPP
    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = MiniAppGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(MINIAPP))) else emptyList()

    /** From the start, the data source run, the conversation bound to the miniapp, and this time the name of a mini-app mentioned (Design Draft §10.1). */
    override fun preload(task: String): Boolean =
        spec.miniappScope != null || runCatching { port.boundTo(spec.threadId) != null || port.list().also(::remember).any { mentioned(it.name) } }.getOrDefault(false)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    /** Only tasks present by users (Interface, Channel, MCP) draft improvement proposals (Design Drafts §11.5, §10.2). */
    override fun onTaskEnd(ctx: ToolContext) {
        val found = drain()
        if (spec.provenance.origin !in USER_PRESENT) return
        found.forEach { (app, s) -> runCatching { port.signals(app, s) } }
    }

    companion object {
        val KEY = CapabilityKey<MiniAppCapability>(MINIAPP)

        /** Sources of user presence (Design Draft §10.2): Triggers (data sources, timing) and subtasks are not counted. */
        val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)
    }
}
