package com.wangzan101.ultronpro.core.assembly

import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.agent.CoreSections
import com.wangzan101.ultronpro.core.general.GeneralGroup
import com.wangzan101.ultronpro.core.run.GUEST_VERBS
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolConfig
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.NoSurfaces
import com.wangzan101.ultronpro.core.screen.uistate.Interfaces

/** Each Run is opened by the Provider at the start; The Provider captures its own ports and resources without entering the core loop. */
internal interface CapabilityProvider {
    val id: String
    fun open(spec: RunSpec): Capability?
}

internal class RunAssembler(private val providers: List<CapabilityProvider>) {
    fun assemble(spec: RunSpec, config: ToolConfig, stableRefs: Boolean,
        formerPrefix: Map<String, String>, renamed: Map<String, String>,
        retired: Map<String, String>, moved: Map<String, List<String>>): ToolDispatcher {
        check(providers.map { it.id }.distinct().size == providers.size) { "duplicate capability provider ids" }
        val child = spec.provenance.origin == RunOrigin.Child
        val readOnly = spec.readOnly
        // What abilities of subtasks are written into the capabilities by SpawnAgent (which can be operated just like the main task; Side-by-side factions don't give you a phone screen)
        val capabilities = providers.filter { !spec.guest && (spec.capabilities == null || it.id in spec.capabilities) }
            .mapNotNull { it.open(spec) }
        val general = GeneralGroup.tools.filterNot { (spec.readOnly || child) && it.verb == Verb.MemoryEdit }
            .filterNot { spec.provenance.attendance == Attendance.Unattended &&
            it.verb in setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.HandToUser, Verb.ScheduleTask, Verb.ProfileEdit, Verb.SkillSave, Verb.SkillImport, Verb.MemoryEdit) }
            .filterNot { spec.provenance.origin == RunOrigin.Child && it.verb in setOf(Verb.SpawnAgent, Verb.MemorySave, Verb.MemoryEdit, Verb.ProfileEdit, Verb.ScheduleTask, Verb.SkillSave, Verb.SkillImport,
                Verb.AskUser, Verb.RequestConfirmation, Verb.HandToUser) }
            .filter { !readOnly || it.risk == Risk.Read }
            // Not the owner speaking: only keep the few items that don't touch the owner's data (whitelist, newly added general tools do not provide by default)
            .filter { !spec.guest || it.verb in GUEST_VERBS }
        val capabilityTools = capabilities.flatMap { it.tools() }.filter { !readOnly || it.risk == Risk.Read ||
            it.capability == "web" && it.verb == Verb.Navigate }
        return ToolDispatcher(capabilities, general + capabilityTools,
            listOf(CoreSections) + capabilities, config, { ctx -> capabilities.mapNotNull { it.surface }.takeIf { it.isNotEmpty() }?.let { Interfaces.attach(ctx, it, stableRefs) } ?: NoSurfaces },
            formerPrefix, renamed, retired, moved,
            dynamicCapabilities = capabilities.filter { it.dynamicAvailability }.map { it.id }.toSet())
    }
}
