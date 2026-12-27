package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter

/**
 * A SKILL.md shared by others becomes a draft to be accepted (#165). No model or direct trial use: users must view and accept it in the "Pending Confirmation" section before using it.
 * The source is written in code as an import ([[PersonalSkill.SOURCE_IMPORTED]), with a few lines removed for self-study; Format, size, and sensitive content are checked on the same level as the self-study draft
 * ([SkillDrafter.validate])。 Built-in skill names cannot be used; Personal skills with the same name sometimes become draft updates; before accepting, you can see which lines have been changed.
 */
object SkillImport {
    sealed interface Result {
        /** Numbers and drafts to be placed for collection. */
        data class Ready(val id: String, val skill: PersonalSkill) : Result
        /** Not accepted: [problem] is the code of [SkillDrafter.validate], or `builtin_name`, `draft_pending`. */
        data class Rejected(val problem: String) : Result
    }

    /** Lines that are meaningful only on the local machine (source, last run of the learner, update point); Remove it when sharing, and rewrite it in code when importing. */
    private val LOCAL_FIELDS = listOf("updates", "learned_from", "source")

    /** Full text shared: Remove [LOCAL_FIELDS], leave the rest as is. */
    fun shareable(markdown: String): String =
        LOCAL_FIELDS.fold(markdown.replace("\r\n", "\n")) { m, k -> PersonalSkills.withoutField(m, k) }

    /** Standard SKILL.md Fields recognized by headers; Extra ULTRON-PRO (display, aliases......) Move in `metadata` during export. */
    private val STANDARD_FIELDS = setOf("name", "description", "license", "compatibility", "allowed-tools", "metadata")

    /** Export the full text for other users: ULTRON-PRO moves its own header field into `metadata`, the text remains unchanged. */
    fun standardMarkdown(markdown: String): String {
        val p = SkillYaml.parse(markdown)
        if (!p.hadHeader) return markdown
        val extra = p.fields.filterKeys { it !in STANDARD_FIELDS }
        if (extra.isEmpty()) return markdown
        val metadata = LinkedHashMap(SkillYaml.map(p.fields, "metadata")).apply { putAll(extra) }
        val fields = LinkedHashMap(p.fields.filterKeys { it in STANDARD_FIELDS }).apply { put("metadata", metadata) }
        return SkillYaml.render(fields, p.body)
    }

    fun prepare(
        raw: String, store: PersonalSkills, builtinNames: Set<String>,
        toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String> = emptySet(),
        id: String, now: Long,
    ): Result {
        if (raw.length > SkillDrafter.MAX_CHARS * 2) return Result.Rejected("too_long")
        val md = PersonalSkills.withField(shareable(SkillDrafter.stripFence(raw)), "source", PersonalSkill.SOURCE_IMPORTED)
        SkillDrafter.validate(md, toolNames, scriptTool, runnableScripts)?.let { return Result.Rejected(it) }
        val name = FrontMatter.parse(md).first["name"] as String
        if (name in builtinNames) return Result.Rejected("builtin_name")
        if (store.pending().any { it.name == name || it.replacesDraftOf == name }) return Result.Rejected("draft_pending")
        val existing = store.get(name)
        return Result.Ready(id, PersonalSkill(
            name = name, markdown = md, status = SkillStatus.pending,
            learnedFrom = null, replacesDraftOf = existing?.name,
            createdAt = now, outcomes = emptyList(),
            baseHash = existing?.let { PersonalSkills.fingerprint(it.markdown) },
            source = PersonalSkill.SOURCE_IMPORTED,
        ))
    }
}

/**
 * Import the found skills ([SkillDiscovery]) into personal skills to be saved: save the entire directory in the standard format of other companies (SKILL.md not a single word changed).
 * Source and import corrections written to [SkillOrigin]; The original ULTRON-PRO format (passable [SkillDrafter.validate], no attachments) is saved as usual according to ULTRON-PRO skills.
 */
object SkillImporter {
    /** The name used when joining and its relationship to existing skills. */
    data class Placement(val name: String, val replaces: Boolean, val renamed: Boolean)

    /**
     * Name: Add `-imported` for those with the same name as built-in skills; When the name overlaps with an existing personal skill, the same source and path count as updates (replace the entire version, archive the old version).
     * Otherwise, add a number. [reserved] is a name already occupied in the same batch.
     */
    fun place(c: ImportCandidate, origin: SkillOrigin, store: PersonalSkills, builtinNames: Set<String>, reserved: Set<String> = emptySet()): Placement {
        var base = c.name
        var renamed = false
        if (base in builtinNames) { base = "${base.take(55)}-imported"; renamed = true }
        val existing = store.get(base)
        if (existing != null && base !in reserved && existing.origin?.url != null &&
            existing.origin.url == origin.url && existing.origin.path == c.path) return Placement(base, replaces = true, renamed = renamed)
        if (existing == null && base !in reserved && store.pending().none { it.name == base }) return Placement(base, replaces = false, renamed = renamed)
        var i = 2
        while (true) {
            val n = "${base.take(60)}-$i"
            if (store.get(n) == null && n !in reserved && n !in builtinNames && store.pending().none { it.name == n }) return Placement(n, replaces = false, renamed = true)
            i++
        }
    }

    /** It was originally in ULTRON-PRO format: no accessories, and it passed ULTRON-PRO's own verification. */
    fun isUltronProFormat(c: ImportCandidate, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String>): Boolean =
        c.files.isEmpty() && SkillDrafter.validate(c.markdown, toolNames, scriptTool, runnableScripts) == null

    /** Skills and attachments to be stored. [status] Generally for trial use (click to add on the preview page); Import from the conversation pending confirmation. */
    fun build(c: ImportCandidate, origin: SkillOrigin, name: String, status: SkillStatus, now: Long, ultronproFormat: Boolean): Pair<PersonalSkill, Map<String, ByteArray>> {
        val o = origin.copy(
            path = c.path, treeHash = c.treeHash, license = c.meta.license, adapters = c.fixes,
            format = if (ultronproFormat) SkillOrigin.FORMAT_ULTRONPRO else SkillOrigin.FORMAT_STANDARD,
            display = c.codexDisplay, manualOnly = c.manualOnly, mcp = c.mcp, importedAt = now,
        )
        val md = if (ultronproFormat) PersonalSkills.withName(PersonalSkills.withField(SkillImport.shareable(c.markdown), "source", PersonalSkill.SOURCE_IMPORTED), name)
            else c.markdown
        return PersonalSkill(
            name = name, markdown = md, status = status, learnedFrom = null, replacesDraftOf = null,
            createdAt = now, outcomes = emptyList(), source = PersonalSkill.SOURCE_IMPORTED, origin = o,
        ) to (if (ultronproFormat) emptyMap() else c.files)
    }
}
