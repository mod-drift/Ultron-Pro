package com.wangzan101.ultronpro.core.miniapp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.ZoneId

/** Test run the new interface (Design Draft §11.3 Step 4): Return the original text of script errors, bridge call failures, etc.; empty lists are fine. */
fun interface UiProbe {
    suspend fun probe(manifest: MiniAppManifest, files: Map<String, ByteArray>): List<String>
}

/**
 * A single save of miniapp_save. [id] is null, which means creating a new one: the entire [manifest], [files] is all content;
 * Modify existing ones to [baseVersion] equal to the current version, and provide the entire list, give [manifestPatch], or none at all (only modify the interface).
 * app.json Can only be modified through the list and cannot appear in [files]. [conversationId] Only recorded as bound conversations when created.
 */
data class SaveRequest(
    val id: String?,
    val baseVersion: Int?,
    val manifest: JsonObject?,
    val manifestPatch: JsonArray?,
    val files: List<FileChange>,
    val note: String,
    val confirmDestructive: Boolean,
    val conversationId: String?,
    val origin: AppOrigin = AppOrigin.Own,
)

sealed interface SaveOutcome {
    /** Created or saved as a new version; [steps] is a completed migration, with one English sentence at each step; if not migrated, it is empty. */
    data class Saved(val entry: MiniAppEntry, val created: Boolean, val steps: List<String>) : SaveOutcome

    /** If the request itself or the list is incorrect, each item is translated in English (patch and checklist messages are forwarded as-is). */
    data class Invalid(val issues: List<String>) : SaveOutcome

    /** Data will be lost: first use ask_user to ask the user, then restore with confirmDestructive. */
    data class NeedsConfirm(val destructive: List<Destructive>) : SaveOutcome

    /** baseVersion does not match: It was altered elsewhere midway and the model is reopened. */
    data class Conflict(val current: Int) : SaveOutcome

    /** Error during test run, no new version generated. */
    data class ProbeFailed(val errors: List<String>) : SaveOutcome
}

/**
 * Save process (Design Drafts §11.1, §11.3): Synthesize new manifests and new documents → [ManifestCheck] → [SchemaDiff.plan] →
 * Data may be lost and → stop without confirmation → [MiniAppStore.create] or [[MiniAppStore.commit] (snapshots, migrations, and write versions are all in storage).
 * Local time in the migration default value is interpreted as [zone].
 * Existing mini apps are updated to the current version (saved to the new version, rollback successfully), and then [onVersionChanged] (the app side rearranges data sources according to the new list);
 * It throws out only its own: the version has changed, but the result is still the same.
 */
class MiniAppSaver(
    private val store: MiniAppStore,
    private val probe: UiProbe,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val onVersionChanged: (id: String) -> Unit = {},
) {
    // Only one save at a time: both saves count as migrations based on the same baseVersion, commit sequentially, and the second migration applies to the changed libraries.
    // Rollbacks also use this lock: otherwise, after a test run, rollbacks between version verification and commits would affect the repositories after rollback
    private val mutex = Mutex()

    suspend fun save(req: SaveRequest): SaveOutcome = mutex.withLock {
        requestIssue(req)?.let { return SaveOutcome.Invalid(listOf(it)) }
        if (req.id == null) create(req) else edit(req.id, req)
    }

    /**
     * Install an imported package (Design Draft §12.2 Step 3): follow the same path as the new one—path check, [ManifestCheck] (including file presence or not), test run,
     * [MiniAppStore.create]； No tied conversations. Files are stored by byte ([FileChange] can only hold text; binary files like icons will be corrupted).
     * The binding items in the list are cleared by the caller first.
     */
    suspend fun install(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, note: String): SaveOutcome = mutex.withLock {
        files.keys.firstNotNullOfOrNull { p -> MiniAppStore.pathIssue(p)?.let { "files: bad path \"$p\": $it" } }
            ?.let { return invalid(it) }
        createChecked(m, files, origin, conversationId = null, note = note)
    }

    /** Return to version [[version] ([MiniAppStore.rollback]), and queue for save: only revert after the save is finished. */
    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult = mutex.withLock {
        store.rollback(id, version, useSnapshot).also { if (it == RollbackResult.Done) versionChanged(id) }
    }

    /** Adjust in lock: Next time you save or roll back, wait until the data source aligns with this version. */
    private fun versionChanged(id: String) {
        try {
            onVersionChanged(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Record your own log by calling back; The version has already changed, so I can't report it as not being updated
        }
    }

    private suspend fun create(req: SaveRequest): SaveOutcome {
        val json = req.manifest
            ?: return invalid("manifest: required when creating a mini app (manifestPatch only changes an existing one)")
        req.files.firstOrNull { it.content == null || it.edits.isNotEmpty() || it.delete }
            ?.let { return invalid("files.${it.path}: only content is allowed when creating a mini app") }
        val m = decode(json).getOrElse { return invalid(it) }
        val files = PackagePatch.files(emptyMap(), req.files).getOrElse { return invalid(it) }
        return createChecked(m, files, req.origin, req.conversationId, req.note)
    }

    /** New and import shared: Inventory check → Trial run → Build. */
    private suspend fun createChecked(
        m: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        conversationId: String?,
        note: String,
    ): SaveOutcome {
        ManifestCheck.issues(m, files.keys).ifNotEmpty { return SaveOutcome.Invalid(it) }
        probe.probe(m, files).ifNotEmpty { return SaveOutcome.ProbeFailed(it) }
        val entry = store.create(m, files, origin, conversationId, note)
        return SaveOutcome.Saved(entry, created = true, steps = emptyList())
    }

    private suspend fun edit(id: String, req: SaveRequest): SaveOutcome {
        val entryAtStart = store.entry(id) ?: return invalid("id: no mini app \"$id\"")
        val current = entryAtStart.version
        if (req.baseVersion != current) return SaveOutcome.Conflict(current)
        val old = store.manifest(id, current).copy(name = entryAtStart.name)
        val (json, renames) = when {
            req.manifest != null -> req.manifest to emptyList()
            req.manifestPatch != null -> {
                val base = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), old).jsonObject
                PackagePatch.manifest(base, req.manifestPatch).getOrElse { return invalid(it) }
            }
            // No Provisions: Only the interface changes, the checklist remains unchanged
            else -> null to emptyList()
        }
        val m = if (json == null) old else decode(json).getOrElse { return invalid(it) }
        val base = store.files(id, current).keys.associateWith { path ->
            store.read(id, path, current) ?: error("file $path of $id v$current vanished")
        }
        val files = PackagePatch.files(base, req.files).getOrElse { return invalid(it) }
        ManifestCheck.issues(m, files.keys).ifNotEmpty { return SaveOutcome.Invalid(it) }
        val plan = try {
            SchemaDiff.plan(old, m, renames, store.db(id))
        } catch (e: IllegalArgumentException) {
            return invalid(e)
        }
        if (plan.destructive.isNotEmpty() && !req.confirmDestructive) return SaveOutcome.NeedsConfirm(plan.destructive)
        probe.probe(m, files).ifNotEmpty { return SaveOutcome.ProbeFailed(it) }
        // During those few seconds of the trial run, users may have reverted in the version list: migration counts based on the old version, and if the version changes, it can't be used
        val now = store.entry(id)?.version ?: return invalid("id: no mini app \"$id\"")
        if (now != current) return SaveOutcome.Conflict(now)
        val entry = store.commit(id, m, files, plan, req.note, zone)
        versionChanged(id)
        return SaveOutcome.Saved(entry, created = false, steps = plan.steps.map(::describe))
    }

    /** Request shape issues related to both new creation and modification; null means no problem. */
    private fun requestIssue(req: SaveRequest): String? {
        if (req.manifest != null && req.manifestPatch != null) return "give either manifest or manifestPatch, not both"
        if (req.files.any { it.path == APP_JSON }) return "files: app.json must be changed through manifest or manifestPatch"
        // You need to check the path before the test run: the test run will write the file to a temporary directory
        return req.files.firstNotNullOfOrNull { c -> MiniAppStore.pathIssue(c.path)?.let { "files: bad path \"${c.path}\": $it" } }
    }

    /** Convert the JSON of the list to [MiniAppManifest]; The failure message only leaves the first line (prompts like "change JSON configuration" attached to kotlinx are useless for the model). */
    private fun decode(json: JsonObject): Result<MiniAppManifest> = try {
        Result.success(MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), json))
    } catch (e: SerializationException) {
        Result.failure(IllegalArgumentException("manifest: " + (e.message?.lineSequence()?.first() ?: "cannot be read")))
    }

    private fun invalid(message: String) = SaveOutcome.Invalid(listOf(message))

    private fun invalid(e: Throwable) = invalid(e.message ?: e.toString())

    private inline fun List<String>.ifNotEmpty(block: (List<String>) -> Nothing) {
        if (isNotEmpty()) block(this)
    }

    private companion object {
        const val APP_JSON = "app.json"

        /** English description of the one-step migration. */
        fun describe(step: SchemaStep): String = when (step) {
            is SchemaStep.AddTable -> "add table ${step.name}"
            is SchemaStep.AddColumn -> "add column ${step.table}.${step.column}"
            is SchemaStep.DropTable -> "drop table ${step.name}"
            is SchemaStep.Rebuild -> {
                val details = step.renames.map { (from, to) -> "rename $from→$to" } + step.dropped.map { "drop $it" }
                "rebuild table ${step.table}" + if (details.isEmpty()) "" else details.joinToString("; ", " (", ")")
            }
        }
    }
}
