package com.wangzan101.ultronpro.core.learn.skills

/** pending draft; Trial has been accepted, but has not yet used it to accomplish anything; active: Done with it (see LearnGate); suspended Recently inactive. */
@Suppress("EnumEntryName")
enum class SkillStatus { active, pending, suspended, trial }

/**
 * User's own skills: accumulated from completed tasks and accepted (or pending drafts) by the user.
 * [markdown] is the entire SKILL.md (including head); [replacesDraftOf] is the name of an existing skill pointed to in the "Update" draft;
 * [outcomes] is the result of the most recent usage (for disable rules).
 */
data class PersonalSkill(
    val name: String,
    val markdown: String,
    val status: SkillStatus,
    val learnedFrom: String?,
    val replacesDraftOf: String?,
    val createdAt: Long,
    val outcomes: List<String>,
    /** The fingerprints of the original text read during the drafting of the updated draft; The original text must be reread and verified before acceptance. */
    val baseHash: String? = null,
    /**
     * Where it comes from: [SOURCE_USER] is what the user requested to write in the task (`skill_save`); [SOURCE_IMPORTED] is imported from SKILL.md shared by others
     * (see [SkillImport]); Being null is built from completed tasks.
     */
    val source: String? = null,
    /** Where do the imported skills come from (see [SkillOrigin]); Save the entire table of contents in other standard formats ([[SkillOrigin.standard]) as is, and add notes when reading. */
    val origin: SkillOrigin? = null,
) {
    /** Import skills that save in other standard formats as-is: If you don't check according to ULTRON-PRO's five-bar check, you can't learn its updated drafts on your own. */
    val standardImport: Boolean get() = origin?.standard == true

    val createdByUser: Boolean get() = source == SOURCE_USER
    val imported: Boolean get() = source == SOURCE_IMPORTED

    /** When restoring after deactivation, which level should you return to: unfinished (accumulated or written by the user) return to trial, and completed items return to formal. */
    fun restoredStatus(): SkillStatus =
        if ((learnedFrom != null || createdByUser || imported) && SkillResult.verified.name !in outcomes) SkillStatus.trial else SkillStatus.active

    companion object {
        const val SOURCE_USER = "user"
        const val SOURCE_IMPORTED = "imported"
    }
}

data class SkillRevision(val id: String, val operation: String, val atMs: Long)

/** Personal skills and access to drafts to be received; Placement is implemented at the app layer. */
interface PersonalSkills {
    /** Accepted (in use and discontinued) does not include drafts. */
    fun list(): List<PersonalSkill>
    fun get(name: String): PersonalSkill?
    fun put(s: PersonalSkill)
    fun remove(name: String)
    /** Read and rewrite one skill, mutually exclusive with other writes (no loss when recording results on parallel tasks); [transform] Returns null means no change. Returns the modified version. */
    fun update(name: String, transform: (PersonalSkill) -> PersonalSkill?): PersonalSkill?

    fun pending(): List<PersonalSkill>
    /** Drafts to be received are numbered by draft (used when accepting or not using the interface). */
    fun drafts(): Map<String, PersonalSkill>
    fun putPending(id: String, s: PersonalSkill)
    /** Receive draft: become an active personal skill (update draft override [PersonalSkill.replacesDraftOf]); [editedMarkdown] is the full text edited by the user. Draft does not have → null. */
    fun approve(id: String, editedMarkdown: String? = null): PersonalSkill?
    fun reject(id: String)
    fun revisions(name: String): List<SkillRevision> = emptyList()
    fun restore(revision: String): Boolean = false

    /** Files in the skill directory except SKILL.md and meta.json (relative paths, sorted); Only the imported standard skills are included. */
    fun files(name: String): List<String> = emptyList()
    fun readFile(name: String, rel: String): ByteArray? = null
    /** Attachments to the pending draft [id] (for preview and receipt). */
    fun draftFiles(id: String): Map<String, ByteArray> = emptyMap()

    /**
     * Import: Save the entire skill set (SKILL.md as is + [files]). [pendingId] If it is null, it immediately becomes the active skill (archive the same name first, replace the entire copy),
     * Otherwise, put it in to be confirmed.
     */
    fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String? = null) {
        if (pendingId == null) put(s) else putPending(pendingId, s)
    }

    companion object {
        /** Version number shown to the model: the first 12 digits of the original fingerprint (read and then revise; include it when modifying; if it doesn't match, it means it was altered midway). */
        fun version(markdown: String): String = fingerprint(markdown).take(12)
        fun fingerprint(markdown: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(markdown.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        /** Skill name: lowercase letters, numbers, hyphens, which also serve as catalog names. */
        val NAME = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")

        /** Change the `name:` line in the header to [name] (when receiving an updated draft or revising the entire text, the header name must match the stored name); No head returns as is. */
        fun withName(markdown: String, name: String): String = withField(markdown, "name", name)

        /** Replace the [key] line in the head with [value] (add it if not available); Repeat fields with only one remaining; return without headers. */
        fun withField(markdown: String, key: String, value: String): String {
            val lines = markdown.replace("\r\n", "\n").split("\n").toMutableList()
            if (lines.firstOrNull()?.trimEnd() != "---") return markdown
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } ?: return markdown
            val matches = (1 until end).filter { isField(lines[it], key) }
            if (matches.isEmpty()) lines.add(end, "$key: $value") else {
                lines[matches.first()] = "$key: $value"
                matches.drop(1).asReversed().forEach(lines::removeAt)
            }
            return lines.joinToString("\n")
        }

        /** Remove all [key] rows from the head; Return as is without the head or without this line. */
        fun withoutField(markdown: String, key: String): String {
            val lines = markdown.replace("\r\n", "\n").split("\n").toMutableList()
            if (lines.firstOrNull()?.trimEnd() != "---") return markdown
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } ?: return markdown
            val matches = (1 until end).filter { isField(lines[it], key) }
            if (matches.isEmpty()) return markdown
            matches.asReversed().forEach(lines::removeAt)
            return lines.joinToString("\n")
        }

        /** Accepts whitespace on both sides of the key name, just like FrontMatter. */
        private fun isField(line: String, key: String): Boolean {
            val colon = line.indexOf(':')
            return colon > 0 && line.substring(0, colon).trim() == key
        }
    }
}
