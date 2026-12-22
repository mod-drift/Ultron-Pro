package com.wangzan101.ultronpro.memory.ui

import java.util.Locale
import com.wangzan101.ultronpro.settings.ui.models.edit
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.learn.memory.MemoryIndex
import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemoryRejected
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.core.learn.memory.MemoryStatus
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import com.wangzan101.ultronpro.core.learn.skills.SkillDrafter
import com.wangzan101.ultronpro.core.learn.skills.SkillMeta
import com.wangzan101.ultronpro.skills.SkillImportFlow
import com.wangzan101.ultronpro.core.assembly.knownToolNames
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import com.wangzan101.ultronpro.i18n.uiLocale
import com.wangzan101.ultronpro.core.assembly.knownTools
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.voice.ui.nameOf

/** A memory in the list; [source] is "You said on 10 Day: "..." or "You wrote it by hand." */
data class Row(
    val id: String, val kind: MemoryKind, val content: String, val keywords: List<String>, val source: String,
    val pinned: Boolean, val pending: Boolean, val replaces: String?,
)

/** [message] is a one-off hint (such as "I don't know how to remember this information"). */
data class MemoryUi(
    val query: String = "",
    val rows: List<Row> = emptyList(),
    val brokenNotice: String? = null,
    val message: String? = null,
    val skills: SkillsUi = SkillsUi(),
)

/**
 * Status of memory page and skill page: search (empty query is in reverse order of update time), edit, pin to top, delete, handwritten addition. See [SkillsUi] for skills.
 */
class MemoryViewModel(
    private val store: MemoryStore,
    private val skills: PersonalSkills?,
    scope: CoroutineScope,
    brokenNotice: StateFlow<String?> = MutableStateFlow(null),
    private val clock: () -> Long = System::currentTimeMillis,
    /** A memory is deleted: the prompts pointing to it in the dialogue are also removed. */
    private val onForgotten: (String) -> Unit = {},
    /** Verify the tool name mentioned when accepting the modified skill. */
    private val toolNames: Set<String> = knownToolNames(),
    /** The tool name for running skill scripts. */
    private val scriptTool: String? = knownTools().nameOf(Verb.RunBundledScript),
    /** When accepting modified skills: When it comes to tools for running scripts, the script must be marked as runnable in the list. */
    private val runnableScripts: Set<String> = emptySet(),
    /** The name of the built-in skill: the imported skill cannot be used. */
    private val builtinSkillNames: Set<String> = emptySet(),
    /** Clear the local track after accepting, rejecting or deleting the demonstration draft. */
    private val onSkillRetired: (PersonalSkill) -> Unit = {},
) {
    private val local = MutableStateFlow(MemoryUi())
    private val skillsVersion = MutableStateFlow(0)

    val ui: StateFlow<MemoryUi> = combine(local, store.items, brokenNotice, skillsVersion) { l, items, broken, _ ->
        val all = filtered(items, l.query)
        l.copy(
            rows = all.filter { it.status == MemoryStatus.active }.map(::row),
            brokenNotice = broken,
            skills = skillsUi(),
        )
    }.stateIn(scope, SharingStarted.Eagerly, MemoryUi())

    fun search(q: String) = local.update { it.copy(query = q) }
    fun dismissMessage() = local.update { it.copy(message = null) }

    /** Add a new one by handwriting ([id] is null) or change one ([id] is given): if it is passed, null will be returned, if it is not passed, the return reason will be displayed in the input box itself (the box is still open, and the typed words will not be lost). */
    fun save(id: String?, kind: MemoryKind, content: String, keywords: List<String>): String? {
        val source = MemorySource("manual", atMs = clock())
        // The user wrote it himself: What he wrote about
        val result = if (id == null) store.add(kind, content, keywords, source, userAsked = true) else store.update(id, content, keywords, source, userAsked = true)
        return when ((result.exceptionOrNull() as? MemoryRejected)?.code) {
            null -> null
            "too_long" -> tr(R.string.memory_too_long)
            "memory_full" -> tr(R.string.memory_full)
            "unavailable" -> tr(R.string.memory_unavailable)
            else -> tr(R.string.memory_not_changed)
        }
    }

    fun setPinned(id: String, pinned: Boolean) = store.setPinned(id, pinned)
    fun delete(id: String) {
        if (store.forget(id).isSuccess) onForgotten(id)
    }


    private fun filtered(items: List<MemoryItem>, query: String): List<MemoryItem> =
        if (query.isBlank()) items.sortedByDescending { it.updatedAt }
        // Users search: all the contents or search words that contain the words searched are listed
        else MemoryIndex(items).lookup(query, items.size.coerceAtLeast(1), includePending = true).map { it.first }

    private fun row(m: MemoryItem) = Row(m.id, m.kind, m.content, m.keywords, sourceLine(m.source), m.pinned, m.status == MemoryStatus.pending, m.replaces)

    // ---- Skill segmentation ----
    private fun skillsUi(): SkillsUi = skills?.let { SkillsUi.of(it) } ?: SkillsUi()
    private fun skillsChanged() = skillsVersion.update { it + 1 }

    /** The process used for the "Import Skills" page (skill-seeking, trial-testing, updating, export of zip) */
    val importFlow: SkillImportFlow? by lazy {
        skills?.let { SkillImportFlow(it, builtinSkillNames, toolNames, scriptTool, runnableScripts, clock = clock) }
    }

    /** [count] copies added to the import page: refresh the list and say something. */
    fun importedSkills(count: Int) {
        skillsChanged()
        if (count > 0) local.update { it.copy(message = tr(R.string.skill_import_added, count)) }
    }

    fun skill(name: String): PersonalSkill? = skills?.get(name)

    fun say(message: String) = local.update { it.copy(message = message) }

    fun suspendSkill(name: String) = changeSkill(name) { it.copy(status = SkillStatus.suspended) }

    /** Clear old results when restoring to avoid being deactivated immediately next time something goes wrong. */
    fun restoreSkill(name: String) = changeSkill(name) {
        it.copy(status = it.restoredStatus(), outcomes = emptyList())
    }

    fun deleteSkill(name: String) {
        val before = skills?.get(name)
        skills?.remove(name)
        before?.let(onSkillRetired)
        skillsChanged()
    }

    /**
     * Directly change the full text of the accepted skill (#956): pass and accept, import the same verification, but the reason for the return (displayed in the edit box, no words are lost);
     * The header is a match directory name, source, result, state; the old version is archived by update and "restore the previous version" is always available.
     */
    fun editSkill(name: String, text: String): String? {
        val p = skills ?: return tr(R.string.skill_bad_format)
        // Imported standard skills: originals are always stored, and the label "removed" (the alarm is replaced when the upstream update is checked)
        if (p.get(name)?.standardImport == true) {
            p.update(name) { it.copy(markdown = text, origin = it.origin?.copy(edited = true)) } ?: return tr(R.string.skill_changed)
            skillsChanged()
            return null
        }
        SkillDrafter.validate(text, toolNames, scriptTool, runnableScripts, userAsked = true)?.let { return SKILL_PROBLEMS[it] ?: tr(R.string.skill_bad_format) }
        p.update(name) { it.copy(markdown = PersonalSkills.withName(text, name)) } ?: return tr(R.string.skill_changed)
        skillsChanged()
        return null
    }

    fun restorePreviousSkill(name: String) {
        val p = skills ?: return
        val revision = p.revisions(name).firstOrNull() ?: return
        if (!p.restore(revision.id)) local.update { it.copy(message = tr(R.string.skill_restore_failed)) }
        skillsChanged()
    }

    private fun changeSkill(name: String, change: (PersonalSkill) -> PersonalSkill) {
        val p = skills ?: return
        p.get(name)?.let { p.put(change(it)) }
        skillsChanged()
    }

    companion object {
        private val SKILL_PROBLEMS get() = mapOf(
            "invalid_name" to tr(R.string.skill_invalid_name),
            "missing_description" to tr(R.string.skill_missing_description),
            "missing_section" to tr(R.string.skill_missing_section),
            "too_long" to tr(R.string.skill_too_long),
            "unknown_tool" to tr(R.string.skill_unknown_tool),
            "builtin_name" to tr(R.string.skill_builtin_name),
            "draft_pending" to tr(R.string.skill_draft_pending),
        )

        fun sourceLine(s: MemorySource): String =
            if (s.type == "manual") tr(R.string.memory_manual)
            else SimpleDateFormat(tr(R.string.date_pattern_md), uiLocale()).format(Date(s.atMs)).let { day ->
                // ULTRON-PRO itself: The quote from the user's request cannot be said to be "you said"
                if (s.type == com.wangzan101.ultronpro.core.learn.memory.MemoryContext.INFERRED) tr(R.string.memory_inferred, day, s.quote.orEmpty())
                else if (s.channel != null && s.channel != "Ui") tr(R.string.memory_said_via, day, s.channel, s.quote.orEmpty())
                else tr(R.string.memory_said, day, s.quote.orEmpty())
            }
    }
}

/** Contents of the skills page: Personal skills that have been accepted (the ones currently in use first). */
data class SkillsUi(val installed: List<SkillRow> = emptyList()) {
    companion object {
        fun of(skills: PersonalSkills): SkillsUi =
            SkillsUi(skills.list().sortedBy { it.status == SkillStatus.suspended }.map { row(it.name, it, skills) })

        private fun row(id: String, s: PersonalSkill, skills: PersonalSkills? = null): SkillRow {
            val origin = s.origin
            if (s.standardImport && origin != null) {
                val meta = SkillMeta.of(s.markdown)
                return SkillRow(
                    id, s.name, origin.display ?: meta.display ?: meta.name?.takeIf { it != s.name } ?: s.name, meta.description,
                    s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                    canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                    recent = s.outcomes.takeLast(3).map(::outcomeLabel), imported = true,
                    standard = true, origin = origin.label().takeIf { origin.url != null }, fixes = origin.adapters, edited = origin.edited,
                    files = skills?.files(s.name).orEmpty(), canUpdate = origin.url?.startsWith("http") == true,
                )
            }
            val meta = FrontMatter.parse(s.markdown).first
            return SkillRow(
                id, s.name, (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name, meta["description"] as? String ?: "",
                s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                recent = s.outcomes.takeLast(3).map(::outcomeLabel),
                userCreated = s.createdByUser,
                imported = s.imported,
                origin = origin?.label()?.takeIf { origin.url != null },
                canUpdate = origin?.url?.startsWith("http") == true,
            )
        }

        /** Update the draft with the original (skill or App knowledge supplement) "+" new line, "-" deleted line (no more than empty line). */
        fun changedLines(old: String, new: String): List<String> {
            val before = old.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            val after = new.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            return after.filter { it !in before }.map { "+ $it" } + before.filter { it !in after }.map { "- $it" }
        }

        private fun outcomeLabel(o: String) = when (o) {
            "verified" -> tr(R.string.verify_passed)
            "unverified" -> tr(R.string.verify_unverified)
            "verifier_rejected" -> tr(R.string.verify_returned)
            else -> tr(R.string.capsule_failed)
        }
    }
}

/** [id] is the draft number (the accepted one is the skill name); [changedLines] is the changed lines of the updated draft relative to the original skill. */
data class SkillRow(
    val id: String, val name: String, val display: String, val description: String, val markdown: String,
    val suspended: Boolean = false, val trial: Boolean = false, val canRestore: Boolean = false,
    val recent: List<String> = emptyList(), val changedLines: List<String> = emptyList(),
    /** What the user asked to write down in the task (not learned from the completed task). */
    val userCreated: Boolean = false,
    /** Imported from the full text shared by others. */
    val imported: Boolean = false,
    /** Import skills saved in other standard formats as they are. */
    val standard: Boolean = false,
    /** Source (such as `github.com/anthropics/skills · skills/pdf`). */
    val origin: String? = null,
    /** Correction code made during import. */
    val fixes: List<String> = emptyList(),
    /** Modified on this machine after importing. */
    val edited: Boolean = false,
    /** Attachments other than SKILL.md. */
    val files: List<String> = emptyList(),
    /** Import from the link to check upstream updates. */
    val canUpdate: Boolean = false,
)
