package com.wangzan101.ultronpro.skills

import com.wangzan101.ultronpro.core.learn.knowledge.ScriptManifest
import com.wangzan101.ultronpro.core.learn.skills.ImportedSkillNote
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.learn.skills.SkillDeps
import com.wangzan101.ultronpro.core.learn.skills.SkillOrigin
import com.wangzan101.ultronpro.core.learn.skills.SkillTree
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import com.wangzan101.ultronpro.core.learn.skills.SkillRevision
import com.wangzan101.ultronpro.core.learn.teach.TeachSkill
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Personal skills `skills/personal/<name>/`, draft to be accepted `skills/pending/<id>/`, each contains `SKILL.md` + `meta.json`, plain text
 * (Personal information has been removed from the sediment for easy viewing and debugging. SKILL.md is listed as it is when it is not read or missing, and the skills catalogue is "battered" and disappears without a moment of silence.
 * The entire directory of imported standard skills from other companies exists in the same place (in addition to SKILL.md, there are also scripts/, references/ and other attachments), and the source is written in `origin` of meta.json;
 * The files used and tested for these skills are synchronised with [importedFiles] into the sandbox.
 */
class PersonalSkillFiles(dir: File) : PersonalSkills {
    private val root = File(dir, "skills")
    private val personalDir = File(root, "personal")
    private val pendingDir = File(root, "pending")
    private val archiveDir = File(root, "archive")
    private val journal = File(root, "changes.jsonl")

    private val restoreDir = File(root, "restore-staging")

    init {
        restoreDir.listFiles().orEmpty()
            .filter { it.isDirectory && PersonalSkills.NAME.matches(it.name) }
            .forEach { finishRestore(it) }
        // In the previous version, the skills drafted by ULTRON-PRO were left waiting for the user to accept them on the skills page. That page is gone now: accept them for trial according to the new rules. If left, it will not inject,
        // The draft of the model instruction has its own review interface and is not moving.
        // The latest draft of the original version, which was drafted and changed, cannot be collected: "No" is the word for it, so it does not remain a name.
        drafts().forEach { (id, draft) -> if (!TeachSkill.isDemonstrated(draft)) approve(id) ?: reject(id) }
    }

    @Synchronized override fun list(): List<PersonalSkill> = readAll(personalDir)

    @Synchronized override fun get(name: String): PersonalSkill? =
        if (PersonalSkills.NAME.matches(name)) read(File(personalDir, name), name) else null

    @Synchronized override fun put(s: PersonalSkill) {
        require(PersonalSkills.NAME.matches(s.name)) { "invalid skill name: ${s.name}" }
        archive(s.name, "put")
        write(File(personalDir, s.name), s)
        changed()
    }

    @Synchronized override fun update(name: String, transform: (PersonalSkill) -> PersonalSkill?): PersonalSkill? {
        val current = get(name) ?: return null
        val next = transform(current) ?: return null
        require(next.name == name) { "update must keep the name" }
        // Every time a run is done, a result is recorded (tried change, disabled); only the result is that the / state is not a change of skill content
        // Do not copy the entire skill directory or write a change log - otherwise the entire imported skill (maximum 10MB/1000 files) will be archived every time it is used.
        // changes.jsonl also grows infinitely.
        val sameContent = next.copy(outcomes = current.outcomes, status = current.status) == current
        if (!sameContent) archive(name, "update")
        write(File(personalDir, name), next)
        changed()
        return next
    }

    @Synchronized override fun remove(name: String) {
        if (PersonalSkills.NAME.matches(name)) {
            archive(name, "remove")
            File(personalDir, name).deleteRecursively()
            changed()
        }
    }

    @Synchronized override fun pending(): List<PersonalSkill> = drafts().values.toList()

    @Synchronized override fun drafts(): Map<String, PersonalSkill> =
        pendingDir.listFiles { f -> f.isDirectory && ID.matches(f.name) }.orEmpty().sortedBy { it.name }
            .mapNotNull { d -> read(d, null)?.let { d.name to it.copy(status = SkillStatus.pending) } }.toMap()

    @Synchronized override fun putPending(id: String, s: PersonalSkill) {
        require(ID.matches(id)) { "invalid draft id: $id" }
        require(PersonalSkills.NAME.matches(s.name)) { "invalid skill name: ${s.name}" }
        write(File(pendingDir, id), s.copy(status = SkillStatus.pending))
    }

    @Synchronized override fun approve(id: String, editedMarkdown: String?): PersonalSkill? {
        if (!ID.matches(id)) return null
        val draftDir = File(pendingDir, id)
        val draft = read(draftDir, null) ?: return null
        // Update the draft and cover the skills it points to
        val name = draft.replacesDraftOf?.takeIf { PersonalSkills.NAME.matches(it) } ?: draft.name
        if (draft.replacesDraftOf != null && draft.baseHash != null &&
            get(name)?.markdown?.let { PersonalSkills.fingerprint(it) } != draft.baseHash) return null
        // Head and stored names: updated drafts, user-modified full text may not be available; original format is not maintained in the original format and head is not changed
        val text = editedMarkdown ?: draft.markdown
        val markdown = if (draft.standardImport) text else PersonalSkills.withName(text, name)
        val skill = draft.copy(name = name, markdown = markdown, status = SkillStatus.trial, replacesDraftOf = null, baseHash = null,
            origin = draft.origin?.let { o -> if (editedMarkdown != null && editedMarkdown != draft.markdown) o.copy(edited = true) else o })
        val attachments = filesOf(draftDir)
        archive(name, "approve")
        val target = File(personalDir, name)
        if (attachments.isNotEmpty() || draft.standardImport) target.deleteRecursively()
        write(target, skill)
        writeFiles(target, attachments)
        draftDir.deleteRecursively()
        changed()
        return skill
    }

    @Synchronized override fun reject(id: String) {
        if (ID.matches(id)) {
            val d = File(pendingDir, id)
            if (d.exists()) {
                val revision = UUID.randomUUID().toString()
                d.copyRecursively(File(archiveDir, revision), overwrite = true)
                log(revision, "reject", id, false)
                d.deleteRecursively()
            }
        }
    }

    /**
     * Undo a deletion or overwrite: only accept old versions in the local change log and do not read from external paths.
     * Only the rows that can be restored by [restore] are listed (the archive directory is still there); the current copy saved during restoration is also recorded as a row, so restore again and return to the copy before restoration.
     */
    @Synchronized override fun revisions(name: String): List<SkillRevision> {
        if (!PersonalSkills.NAME.matches(name)) return emptyList()
        return journal.takeIf { it.exists() }?.useLines { lines -> lines.mapNotNull { line ->
            val row = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return@mapNotNull null
            if ((row["name"] as? JsonPrimitive)?.contentOrNull != name || row["hadPrevious"] != JsonPrimitive(true)) return@mapNotNull null
            SkillRevision((row["revision"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                (row["operation"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                (row["at"] as? JsonPrimitive)?.longOrNull ?: 0L)
        }.filter { ID.matches(it.id) && File(archiveDir, it.id).isDirectory }.toList() }?.asReversed() ?: emptyList()
    }

    @Synchronized override fun restore(revision: String): Boolean = try {
        restoreRevision(revision)
    } catch (_: IOException) {
        false
    }

    private fun restoreRevision(revision: String): Boolean {
        if (!ID.matches(revision)) return false
        val row = journal.takeIf { it.exists() }?.useLines { lines -> lines.mapNotNull {
            runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
        }.firstOrNull { (it["revision"] as? JsonPrimitive)?.contentOrNull == revision } } ?: return false
        if (row["hadPrevious"] != JsonPrimitive(true)) return false
        val name = (row["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(PersonalSkills.NAME::matches) ?: return false
        val before = File(archiveDir, revision)
        if (!before.isDirectory || read(before, name) == null) return false
        val target = File(personalDir, name)
        val stage = File(restoreDir, name)
        if (!finishRestore(stage)) return false
        try {
            val next = File(stage, "next")
            if (!before.copyRecursively(next)) return false
            val existed = target.exists()
            val undo = UUID.randomUUID().toString()
            if (existed && !target.copyRecursively(File(archiveDir, undo))) return false
            log(undo, "restore", name, existed, protect = revision)

            personalDir.mkdirs()
            if (existed && !target.renameTo(File(stage, "previous"))) return false
            if (!next.renameTo(target)) return false
            changed()
            return true
        } finally {
            finishRestore(stage)
        }
    }

    /** If the replacement is not completed (including the process exiting midway), put the moved version back. */
    private fun finishRestore(stage: File): Boolean {
        val previous = File(stage, "previous")
        val target = File(personalDir, stage.name)
        if (previous.exists() && !target.exists() && !previous.renameTo(target)) return false
        return stage.deleteRecursively()
    }

    /**
     * "All Clear": the entire skill catalogue (skills, drafts, filings, changing logs, and the temporary saving left in the "restoration of the previous edition") was deleted.
     * The imported skill files ([importedFiles]) placed in the cache are also invalidated, and the copy in `/opt/ultronpro/skills/imported/` in the sandbox will be lost during the next synchronization.
     */
    @Synchronized fun clearAll() {
        root.deleteRecursively()
        changed()
    }

    @Synchronized override fun files(name: String): List<String> =
        if (PersonalSkills.NAME.matches(name)) filesOf(File(personalDir, name)).keys.sorted() else emptyList()

    @Synchronized override fun readFile(name: String, rel: String): ByteArray? {
        if (!PersonalSkills.NAME.matches(name) || !SkillTree.safe(rel) || rel == SKILL_FILE || rel == META) return null
        return File(File(personalDir, name), rel).takeIf { it.isFile }?.readBytes()
    }

    @Synchronized override fun draftFiles(id: String): Map<String, ByteArray> =
        if (ID.matches(id)) filesOf(File(pendingDir, id)) else emptyMap()

    @Synchronized override fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String?) {
        require(PersonalSkills.NAME.matches(s.name)) { "invalid skill name: ${s.name}" }
        val d = if (pendingId == null) {
            archive(s.name, "import")
            File(personalDir, s.name)
        } else {
            require(ID.matches(pendingId)) { "invalid draft id: $pendingId" }
            File(pendingDir, pendingId)
        }
        // Replace the whole: no attachments from the previous edition
        d.deleteRecursively()
        write(d, if (pendingId == null) s else s.copy(status = SkillStatus.pending))
        writeFiles(d, files)
        changed()
    }

    @Volatile private var generation = 0L
    @Volatile private var cached: Pair<Long, Map<String, ByteArray>>? = null

    private fun changed() { generation++ }

    /**
     * Standard skills for imported in use, tested, to be placed in sandbox files:`imported/<name>/<Relative Path>`,Add a script and a dependent.
     * `imported/<name>/scripts/manifest.json` (manifest recognized by run_bundled_script). Cache by change algebra.
     */
    fun importedFiles(): Map<String, ByteArray> {
        val g = generation
        cached?.takeIf { it.first == g }?.let { return it.second }
        val out = synchronized(this) {
            val map = LinkedHashMap<String, ByteArray>()
            for (s in list()) {
                if (!s.standardImport || s.status == SkillStatus.suspended || s.status == SkillStatus.pending) continue
                val files = filesOf(File(personalDir, s.name))
                val base = "${ImportedSkillNote.DIR}/${s.name}"
                map["$base/$SKILL_FILE"] = s.markdown.toByteArray(Charsets.UTF_8)
                for ((rel, bytes) in files) map["$base/$rel"] = bytes
                val entries = SkillDeps.manifest(s.markdown, files)
                if (entries.isNotEmpty()) map["$base/scripts/manifest.json"] = ScriptManifest.encode(entries).toByteArray(Charsets.UTF_8)
            }
            map
        }
        cached = g to out
        return out
    }

    /** Ordinary files other than SKILL.md and meta.json in the directory (relative path → content). */
    private fun filesOf(d: File): Map<String, ByteArray> {
        if (!d.isDirectory) return emptyMap()
        val base = d.toPath()
        return d.walkTopDown().filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .map { base.relativize(it.toPath()).joinToString("/") to it }
            .filter { (rel, _) -> rel != SKILL_FILE && rel != META }
            .associate { (rel, f) -> rel to f.readBytes() }
    }

    private fun writeFiles(d: File, files: Map<String, ByteArray>) {
        for ((rel, bytes) in files) {
            if (!SkillTree.safe(rel) || rel == SKILL_FILE || rel == META) continue
            val f = File(d, rel)
            f.parentFile?.mkdirs()
            f.writeBytes(bytes)
        }
    }

    private fun archive(name: String, operation: String) {
        val previous = File(personalDir, name)
        val revision = UUID.randomUUID().toString()
        val existed = previous.isDirectory
        if (existed) previous.copyRecursively(File(archiveDir, revision), overwrite = true)
        log(revision, operation, name, existed)
    }

    private fun log(revision: String, operation: String, name: String, existed: Boolean, protect: String? = null) {
        journal.parentFile.mkdirs()
        journal.appendText(buildJsonObject {
            put("revision", revision); put("at", System.currentTimeMillis()); put("operation", operation)
            put("name", name); put("hadPrevious", existed)
        }.toString() + "\n")
        prune(protect)
    }

    /**
     * Archive retention limit. The total size of the imported standard skills can be up to 10MB/1000 files. If you do not cut it, a copy will be kept for each change and will never be deleted:
     * - Each skill retains the most recent [KEEP_PER_SKILL] old versions that can be restored;
     * - There is no restoration entry for rejected drafts, only the most recent [KEEP_REJECTED] copies are retained;
     * - The total number of archive directories does not exceed [MAX_ARCHIVES], exceeding the last one, but the old version of each skill must be kept (which is the basis for "restoring the previous edition");
     * - The archive directory that is not mentioned in the change log (copied halfway, or that line is not written) does not have a recovery entry, so it will be cleared together;
     * - The change log only retains lines that still point to the archive - lines pointing to the deleted archive [revisions] are not listed and [restore] cannot be read.
     *
     * Try your best throughout the process: nothing will happen if the log cannot be read; change the log atoms first and then delete the archive directory. Failure in any step will not affect the write just now.
     * The extra directories will be cleared next time. [protect] is the archive being read (during recovery), and this copy will remain unchanged.
     */
    private fun prune(protect: String? = null) {
        runCatching {
            var total = 0
            val rows = journal.takeIf { it.exists() }?.useLines { lines -> lines.mapIndexedNotNull { i, line ->
                total = i + 1
                val row = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return@mapIndexedNotNull null
                val revision = (row["revision"] as? JsonPrimitive)?.contentOrNull?.takeIf { ID.matches(it) } ?: return@mapIndexedNotNull null
                if (!File(archiveDir, revision).isDirectory) return@mapIndexedNotNull null
                ArchiveRow(i, line, revision, (row["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    row["hadPrevious"] == JsonPrimitive(true))
            }.toList() } ?: return
            // Not a single line is recognized (the log is broken, or all points to deleted archives): it is unclear which archives are still being referenced, and nothing is moved.
            if (rows.isEmpty()) return
            val restorable = rows.filter { it.restorable }
            val keep = LinkedHashSet<String>()
            restorable.groupBy { it.name }.forEach { (_, list) -> keep += list.last().revision }
            protect?.let { keep += it }
            val candidates = (restorable.groupBy { it.name }.flatMap { (_, list) -> list.takeLast(KEEP_PER_SKILL) } +
                rows.filterNot { it.restorable }.takeLast(KEEP_REJECTED)).sortedByDescending { it.at }
            for (r in candidates) if (r.revision in keep || keep.size < MAX_ARCHIVES) keep += r.revision
            val doomed = archiveDir.listFiles().orEmpty().filter { it.isDirectory && it.name !in keep }
            val live = rows.filter { it.revision in keep }
            if (doomed.isEmpty() && live.size == total) return
            if (!AtomicFiles.write(journal, live.joinToString("\n", postfix = if (live.isEmpty()) "" else "\n") { it.raw }, durable = false)) return
            doomed.forEach { runCatching { it.deleteRecursively() } }
        }
    }

    /** A line in the change log that also points to the archive directory. [at] is its order in the log (the original order is maintained when rewriting the log). */
    private class ArchiveRow(val at: Int, val raw: String, val revision: String, val name: String, val restorable: Boolean)

    private fun readAll(root: File): List<PersonalSkill> =
        root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }.mapNotNull { read(it, null) }

    /** When [expectedName] is null, the name is meta.json (the draft directory name is the number). If it is missing, the directory name is used. */
    private fun read(d: File, expectedName: String?): PersonalSkill? {
        if (!d.isDirectory) return null
        val meta = try {
            File(d, META).takeIf { it.exists() }?.readText()?.let { Json.parseToJsonElement(it) as? JsonObject }
        } catch (e: SerializationException) {
            null
        }
        fun str(k: String) = (meta?.get(k) as? JsonPrimitive)?.contentOrNull
        val md = File(d, SKILL_FILE).takeIf { it.exists() }?.readText() ?: ""
        return PersonalSkill(
            name = expectedName ?: str("name") ?: d.name,
            markdown = md,
            status = str("status")?.let { s -> SkillStatus.entries.find { it.name == s } } ?: SkillStatus.active,
            learnedFrom = str("learnedFrom"),
            replacesDraftOf = str("replacesDraftOf"),
            createdAt = (meta?.get("createdAt") as? JsonPrimitive)?.longOrNull ?: 0L,
            outcomes = (meta?.get("outcomes") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
            baseHash = str("baseHash"),
            source = str("source"),
            origin = meta?.get("origin")?.toString()?.let(SkillOrigin::decode),
        )
    }

    private fun write(d: File, s: PersonalSkill) {
        d.mkdirs()
        val meta = buildJsonObject {
            put("name", s.name)
            put("status", s.status.name)
            s.learnedFrom?.let { put("learnedFrom", it) }
            s.replacesDraftOf?.let { put("replacesDraftOf", it) }
            put("createdAt", s.createdAt)
            put("outcomes", JsonArray(s.outcomes.map(::JsonPrimitive)))
            s.baseHash?.let { put("baseHash", it) }
            s.source?.let { put("source", it) }
            s.origin?.let { put("origin", Json.parseToJsonElement(it.encode())) }
        }
        atomicWrite(File(d, SKILL_FILE), s.markdown)
        atomicWrite(File(d, META), meta.toString())
    }

    private fun atomicWrite(f: File, text: String) {
        AtomicFiles.write(f, text, durable = false)
    }

    private companion object {
        const val SKILL_FILE = "SKILL.md"
        const val META = "meta.json"
        val ID = Regex("[A-Za-z0-9_-]+")
        /** Each skill keeps several old versions that can be restored (the interface provides only "restoration of the previous edition" and several more are intended to be attached to recovery and undo recovery). */
        const val KEEP_PER_SKILL = 5
        /** Rejected drafts are kept in the archive in their entirety. There is no recovery entry, just a bottom copy: how many copies are left at most. */
        const val KEEP_REJECTED = 3
        /** The upper limit of the total number of archive directories: when there are many skills and each copy has been modified multiple times (the latest old version of each skill must be kept). */
        const val MAX_ARCHIVES = 50
    }
}
