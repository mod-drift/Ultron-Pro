package com.wangzan101.ultronpro.core.learn.skills

/** pending draft; trial has been accepted and has not been used to accomplish anything yet; active has been accomplished using it (see LearnGate); suspended has not worked recently. */
@Suppress("EnumEntryName")
enum class SkillStatus { active, pending, suspended, trial }

/**
 * Users ' own skills: settling from completed tasks, collected by users (or drafts to be collected).
 * [markdown] is the whole SKILL.md (with head); [replacesDraftOf] is the name of the skill that the draft "update" points to
 * [outcomes] are the results of the last few uses (used to deactivate rules).
 */
data class PersonalSkill(
    val name: String,
    val markdown: String,
    val status: SkillStatus,
    val learnedFrom: String?,
    val replacesDraftOf: String?,
    val createdAt: Long,
    val outcomes: List<String>,
    /** Update the fingerprint of the original text read when drafting the draft; you must re-read the original text to check before accepting it. */
    val baseHash: String? = null,
    /**
     * Where it comes from: [SOURCE_USER] was requested by the user in the task (`skill_save`); [SOURCE_IMPORTED] was imported from SKILL.md shared by others
     * (See [SkillImport]); If null, it is precipitated from the completed task.
     */
    val source: String? = null,
    /** Where the imported skills come from (see [SkillOrigin]); other standard formats ([SkillOrigin.standard]) save the entire directory as is, and add notes when reading. */
    val origin: SkillOrigin? = null,
) {
    /** Import skills in other companies’ standard format and saved as they are: If you don’t verify according to ULTRON-PRO’s five sections, you won’t be able to learn its updated draft by yourself. */
    val standardImport: Boolean get() = origin?.standard == true

    val createdByUser: Boolean get() = source == SOURCE_USER
    val imported: Boolean get() = source == SOURCE_IMPORTED

    /** Which level to return to when restoring after deactivation: those that have not been completed (precipitated, written down by user requirements) will return to trial, and those that have been completed will return to official. */
    fun restoredStatus(): SkillStatus =
        if ((learnedFrom != null || createdByUser || imported) && SkillResult.verified.name !in outcomes) SkillStatus.trial else SkillStatus.active

    companion object {
        const val SOURCE_USER = "user"
        const val SOURCE_IMPORTED = "imported"
    }
}

data class SkillRevision(val id: String, val operation: String, val atMs: Long)

/** Access to personal skills and drafts to be accepted; placement is implemented by the app layer. */
interface PersonalSkills {
    /** Received (active and deactivated), excluding drafts. */
    fun list(): List<PersonalSkill>
    fun get(name: String): PersonalSkill?
    fun put(s: PersonalSkill)
    fun remove(name: String)
    /** Read and modify a skill, which is mutually exclusive with other writes (the results will not be lost when parallel tasks record the results at the same time); [transform] returns null to indicate no changes. Return the modified one. */
    fun update(name: String, transform: (PersonalSkill) -> PersonalSkill?): PersonalSkill?

    fun pending(): List<PersonalSkill>
    /** For drafts to be accepted, press the draft number (used when accepting or not using the interface). */
    fun drafts(): Map<String, PersonalSkill>
    fun putPending(id: String, s: PersonalSkill)
    /** Accept the draft: become a personal skill in use (update draft coverage [PersonalSkill.replacesDraftOf]); [editedMarkdown] is the full text modified by the user. Draft does not exist → null. */
    fun approve(id: String, editedMarkdown: String? = null): PersonalSkill?
    fun reject(id: String)
    fun revisions(name: String): List<SkillRevision> = emptyList()
    fun restore(revision: String): Boolean = false

    /** Files other than SKILL.md and meta.json in the skills directory (relative paths, sorted); only imported standard skills are included. */
    fun files(name: String): List<String> = emptyList()
    fun readFile(name: String, rel: String): ByteArray? = null
    /** Attachment with draft [id] to be confirmed (for preview and acceptance). */
    fun draftFiles(id: String): Map<String, ByteArray> = emptyMap()

    /**
     * Import: Save the entire skill (SKILL.md as is + [files]). When [pendingId] is null, it directly becomes the skill in use (the one with the same name is archived first and the entire copy is replaced),
     * Otherwise, put it in for confirmation.
     */
    fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String? = null) {
        if (pendingId == null) put(s) else putPending(pendingId, s)
    }

    companion object {
        /** The version number shown to the model: the first 12 digits of the original fingerprint (read it and then change it, bring it with you when you change it, if it doesn’t match, it means it was changed halfway). */
        fun version(markdown: String): String = fingerprint(markdown).take(12)
        fun fingerprint(markdown: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(markdown.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        /** Skill name: lowercase letters, numbers, hyphens, and also the directory name. */
        val NAME = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")

        /** Change the `name:` line in the header to [name] (when accepting the updated draft and modifying the full text, the header name must be consistent with the stored name); if there is no header, return it as it is. */
        fun withName(markdown: String, name: String): String = withField(markdown, "name", name)

        /** Replace the [key] line in the header with [value] (if not, add it); only one duplicate field is left, and the one without the header is returned as is. */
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

        /** Remove all [key] lines from the header; return unchanged without the header or this line. */
        fun withoutField(markdown: String, key: String): String {
            val lines = markdown.replace("\r\n", "\n").split("\n").toMutableList()
            if (lines.firstOrNull()?.trimEnd() != "---") return markdown
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" } ?: return markdown
            val matches = (1 until end).filter { isField(lines[it], key) }
            if (matches.isEmpty()) return markdown
            matches.asReversed().forEach(lines::removeAt)
            return lines.joinToString("\n")
        }

        /** Accepts whitespace around key names like FrontMatter. */
        private fun isField(line: String, key: String): Boolean {
            val colon = line.indexOf(':')
            return colon > 0 && line.substring(0, colon).trim() == key
        }
    }
}
