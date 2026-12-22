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

/** Small application capabilities (Design Draft §10.1): A fixed set of tools that does not change with the number of small applications; it will not be installed if there are no ports. */
const val MINIAPP = "miniapp"

/**
 * A small application capability for a task. Tools only give run numbers via [port]; [spec], session, read-only and [RunSpec.miniappScope].
 * [mentioned] Determine whether the name of a small application is mentioned in this sentence (whether to expand this group at the beginning).
 */
internal class MiniAppCapability(
    val port: MiniAppPort,
    val spec: RunSpec,
    private val mentioned: (String) -> Boolean,
) : Capability {
    // Small application id → Improvements in this task (design draft §11.5) to port at end of the mission
    private val signals = LinkedHashMap<String, MutableSet<String>>()

    /** The tool records an improvement signal: `rejected_params` (parameters were rejected), `raw_sql` (read-only SQL was used). */
    @Synchronized fun note(id: String, signal: String) {
        signals.getOrPut(id) { linkedSetOf() } += signal
    }

    @Synchronized private fun drain(): Map<String, Set<String>> = signals.mapValues { it.value.toSet() }.also { signals.clear() }

    // No user answers after the data has been denied (miniapp_needs_confirm) (design §11.3: model asked the user with ask_user, only if it was taken)
    // confirmDestructive (restore). If the user rejects and then answers, the confirmDestructive will count this time; if it is counted once, it will be cleared, and the next time the data will be deleted, the question will be asked again.
    private var lossRefused = false
    private var answeredSinceRefusal = false

    /** Once the save of the data to be deleted is rejected: after the user has answered, confirmDestructive will count. */
    @Synchronized fun lossRefused() {
        lossRefused = true
        answeredSinceRefusal = false
    }

    /** confirmDestructive Does it count this time: the user answered after the last save of the data to be deleted was rejected. */
    @Synchronized fun lossAgreed(): Boolean = lossRefused && answeredSinceRefusal

    /** The deletion of data that the user agreed to is saved: the consent is only used once and will be asked again the next time the data is deleted. */
    @Synchronized fun lossSaved() {
        lossRefused = false
        answeredSinceRefusal = false
    }

    /**
     * The task is written in the name of which application is written (`_source`): the run for data sources is the same as the direct text of the notifying data source
     * displaying "Auto-Records" in the list; other entries `ultronpro:<Run-IDs>`。
     */
    val writer: String get() = spec.miniappFeed?.takeIf { spec.miniappScope != null }?.let { "feed:$it" } ?: "ultronpro:${spec.id.value}"

    /**
     * Run of the data source: If the fixed ending (English, with small application ID) in the goal is not the user, the reply language will only be determined by the goal written by the data source.
     * The value filled in the target in the page task (ask_ultronpro) is removed uniformly by [com.wangzan101.ultronpro.core.agent.UserWords], so don’t worry about it here.
     */
    override fun userWords(text: String): String = if (spec.miniappScope != null) Feeds.ownGoal(text) else text

    /** The user has answered (answered questions such as ask_user). */
    override fun onUserAnswered(ctx: ToolContext) {
        synchronized(this) { if (lossRefused) answeredSinceRefusal = true }
    }

    // Small application id name, is it written by someone else: write the results to which application, and others to put untrustworthy tags;
    // There is no need to list it every time (the list will count the number of rows in each table)
    private val known = HashMap<String, IndexApp>()

    /** Write it down as you go through the list. */
    @Synchronized fun remember(apps: List<IndexApp>) {
        apps.forEach { known[it.id] = it }
    }

    /** List it again if you haven’t seen it in this task. */
    @Synchronized private fun known(id: String): IndexApp? = known[id] ?: run {
        remember(port.list())
        known[id]
    }

    /** The name of the mini application; use id if not available. */
    fun nameOf(id: String): String = known(id)?.name ?: id

    /**
     * A small application imported from a directory: its description, forUltronPro, and files are all written by others (Design Draft §4).
     * If you have relisted and still can’t find the source, treat it as written by someone else: I would rather add an extra layer of marks than treat other people’s words as your own.
     */
    fun foreign(id: String): Boolean = known(id)?.foreign ?: true

    /** The name may have changed after saving: write down the new one; the source is the one that was saved ([foreign]), no guessing. */
    @Synchronized fun named(id: String, name: String, foreign: Boolean) {
        known[id] = known[id]?.copy(name = name, foreign = foreign) ?: IndexApp(id, name, "", emptyMap(), 0, 0, foreign)
    }

    override val id = MINIAPP
    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = MiniAppGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(MINIAPP))) else emptyList()

    /** It starts at the beginning: the Run of the data source, the dialogue bound to the small application, and this time the name of a certain small application is mentioned (Design Draft §10.1). */
    override fun preload(task: String): Boolean =
        spec.miniappScope != null || runCatching { port.boundTo(spec.threadId) != null || port.list().also(::remember).any { mentioned(it.name) } }.getOrDefault(false)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    /** Only draft improvement suggestions (Design Draft §11.5, §10.2) for tasks where the user is present (interface, channel, MCP). */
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
