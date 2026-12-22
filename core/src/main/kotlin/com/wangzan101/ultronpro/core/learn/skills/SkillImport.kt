package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter

/**
 * A SKILL.md shared becomes a draft to be collected. No model is used, and no trial is done: users are asked to read it in "to be confirmed" and accept it.
 * The source is written in code as imported ([PersonalSkill.SOURCE_IMPORTED]), and a few lines used for self-study are removed; the format, size, and sensitive content are verified in the same way as the self-study draft.
 * ([SkillDrafter.validate]). The name of the built-in skill cannot be used; the personal skill with the same name has sometimes become its update draft, and you can see which lines have been changed before accepting it.
 */
object SkillImport {
    sealed interface Result {
        /** Put in the number and draft to be used for acceptance. */
        data class Ready(val id: String, val skill: PersonalSkill) : Result
        /** Not accepted: [problem] is the code of [SkillDrafter.validate], or `builtin_name`, `draft_pending`. */
        data class Rejected(val problem: String) : Result
    }

    /** Several lines that are meaningful only to this machine (source, when it was learned from when it was run, update pointer); remove them when sharing, and rewrite them by code when importing. */
    private val LOCAL_FIELDS = listOf("updates", "learned_from", "source")

    /** Full text shared: remove [LOCAL_FIELDS] and leave the rest as is. */
    fun shareable(markdown: String): String =
        LOCAL_FIELDS.fold(markdown.replace("\r\n", "\n")) { m, k -> PersonalSkills.withoutField(m, k) }

    /** The fields recognized by the standard SKILL.md header; the extra fields of ULTRON-PRO (display, aliases...) are moved into `metadata` when exporting. */
    private val STANDARD_FIELDS = setOf("name", "description", "license", "compatibility", "allowed-tools", "metadata")

    /** Export the full text to others: ULTRON-PRO moves its own header fields into `metadata`, leaving the text as it is. */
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
 * The skills that are imported ([SkillDiscovery]) become the skills of the individual to be stored: the original format of the other standard format is the entire directory (SKILL.md is not changed), and the skills that are imported (SKILL.md is not changed)
 * The source and import modifications are written into [SkillOrigin]; it is originally in ULTRON-PRO format (passes [SkillDrafter.validate], no attachments) and is still saved according to the ULTRON-PRO skill.
 */
object SkillImporter {
    /** The name used when joining and its relationship to existing skills. */
    data class Placement(val name: String, val replaces: Boolean, val renamed: Boolean)

    /**
     * Name: If it has the same name as a built-in skill, add `-imported`; when it has the same name as an existing personal skill, the one with the same source and the same path will be updated (the entire copy will be replaced, and the old version will be archived).
     * Otherwise add the serial number. [reserved] is a name already occupied in the same batch.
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

    /** It's already in ULTRON-PRO format: without attachments, passed the ULTRON-PRO verification itself. */
    fun isUltronProFormat(c: ImportCandidate, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String>): Boolean =
        c.files.isEmpty() && SkillDrafter.validate(c.markdown, toolNames, scriptTool, runnableScripts) == null

    /** Skills and attachments to be saved. [status] Generally, it is a trial (click on the preview page to join); the imported one in the dialogue needs to be confirmed. */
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
