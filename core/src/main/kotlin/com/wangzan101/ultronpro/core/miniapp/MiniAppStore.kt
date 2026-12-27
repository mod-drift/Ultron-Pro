package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** Where do mini apps come from: self-created, imported, or installed from the directory. */
@Serializable
enum class AppOrigin { Own, Imported, Directory }

/** The toggle status of a data source in a small application; [apps] is the application of notification class bindings, and [triggerId] is the trigger on the queue. */
@Serializable
data class FeedState(val enabled: Boolean = false, val apps: List<String> = emptyList(), val triggerId: String? = null)

/** A draft improvement proposal for ULTRON-PRO (Design Draft §11.5): [text] for example, [goal] can be directly used as an iteration target, and [signal] is the cause. */
@Serializable
data class Suggestion(val id: String, val text: String, val goal: String, val signal: String, val atMs: Long)

/**
 * index.json Registration in the section; [version] is the current version, [feeds] according to the data source ID.
 * [suggestions] are improvement suggestions that have not yet been addressed; [drafted] is the last time a proposal was drafted for each signal (even if the suggestion was deleted, remember it and don't repeat it for 7 days).
 */
@Serializable
data class MiniAppEntry(
    val id: String,
    val name: String,
    val version: Int,
    val createdMs: Long,
    val updatedMs: Long,
    val usedMs: Long,
    val origin: AppOrigin,
    val conversationId: String? = null,
    val feeds: Map<String, FeedState> = emptyMap(),
    val suggestions: List<Suggestion> = emptyList(),
    val shortcut: Boolean = false,
    val drafted: Map<String, Long> = emptyMap(),
)

/** An item in the version list that contains `versions/<n>/note.json`. */
data class VersionInfo(val version: Int, val atMs: Long, val note: String)

/** Reverted results (Design Draft §11.4). */
sealed interface RollbackResult {
    data object Done : RollbackResult

    /** That version of the table structure was not a subset of the current one: to restore a snapshot from [atMs], the [newerRows] entry will be lost, and if the user agrees, then use useSnapshot. */
    data class NeedsSnapshot(val atMs: Long, val newerRows: Int) : RollbackResult

    /** Not a subset, and no usable snapshots. */
    data object NoSnapshot : RollbackResult
}

/**
 * File layout of the mini app (Design Draft §6.1):
 * ```
 * <root>/index.json All registered
 * <root>/<id>/versions/<n>/ Version n :app.json, note.json, interface, and script files
 * <root>/<id>/current Current version number
 * <root>/<id>/data/app.db Database (does not follow version)
 * <root>/<id>/data/files/ file files stored in the column
 * <root>/<id>/data/snapshots/<n>.db Snapshot before migration from version n
 * ```
 * Registration, document reading, and version reading and writing are all locked in one place; The action is written into the walk [engine], without passing through this lock.
 */
class MiniAppStore(
    val root: File,
    private val opener: SqlOpener,
    /** Clocks used for registration, versioning, and change records; Port refresh also uses "Recently Used." */
    val clock: () -> Long,
    private val random: Random = Random.Default,
) {
    /** Data in a small app changes (actions: write, undo, save to new version, rollback); The open interface refreshes with it. */
    var onChange: (String) -> Unit = {}

    private val lock = Any()
    private val dbs = HashMap<String, SqlDb>()
    private val readDbs = HashMap<String, SqlDb>()
    private val dataVersions = ConcurrentHashMap<String, Long>()

    /** During backup and recovery (from [[beginRestore] to [[endRestore]), it is not null: the person wanting to open the library waits here and only opens after replacing the files. */
    @Volatile private var restoreGate: java.util.concurrent.CountDownLatch? = null

    // ---- Registration ----

    fun list(): List<MiniAppEntry> = synchronized(lock) { loadIndex() }

    fun entry(id: String): MiniAppEntry? = if (!ID.matches(id)) null else list().firstOrNull { it.id == id }

    /**
     * Change a new entry (used time, data source switch, suggestions, etc.); Unable to change the id.
     * When bound to another conversation, this entry is moved to the end of the registration: the order of registration is the order of establishment or binding, [boundTo] to pick the newest one.
     */
    fun update(id: String, f: (MiniAppEntry) -> MiniAppEntry): Unit = synchronized(lock) {
        known(id)
        val all = loadIndex()
        val old = all.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
        val new = f(old)
        require(new.id == id) { "update cannot change the id of $id" }
        val rebound = new.conversationId != null && new.conversationId != old.conversationId
        saveIndex(if (rebound) all.filter { it.id != id } + new else all.map { if (it.id == id) new else it })
    }

    /** A small application bound to this dialog (iterative dialogue, design draft §11.2); When binding several items, take the most recently created or recently bound. */
    fun boundTo(conversationId: String): String? = list().lastOrNull { it.conversationId == conversationId }?.id

    /** The Latin letters and numbers in the name are connected into a lowercase short horizontal line (if not available, use the app), plus 4 random hexadecimal digits; and what already exists is not heavy. */
    fun newId(name: String): String = synchronized(lock) {
        val slug = name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("-")
            .take(MAX_SLUG).trimEnd('-').ifEmpty { "app" }
        val taken = loadIndex().map { it.id }.toSet()
        generateSequence { "$slug-" + "%04x".format(random.nextInt(0x10000)) }
            .first { it !in taken && !root.resolve(it).exists() }
    }

    /**
     * If the name overlaps with another mini-app ([self] does not count yourself), add the ...... "(2)" and "(3)", and return as is; When comparing, do not look at whitespace at both ends and case uppercase.
     * Create, import, install from the directory, and rename all go through here: users and models recognize the app by name; two people with the same name can't tell the difference, and the error is found or misspelled.
     */
    private fun distinctName(m: MiniAppManifest, self: String?): MiniAppManifest {
        fun key(n: String) = n.trim().lowercase()
        val taken = loadIndex().filter { it.id != self }.map { key(it.name) }.toSet()
        if (key(m.name) !in taken) return m
        val base = m.name.trim()
        val name = generateSequence(2) { it + 1 }.map { "$base ($it)" }.first { key(it) !in taken }
        return m.copy(name = name)
    }

    // ---- Version Content ----

    /** Specify the version to read the original list; The current list uses the registry name (the old name may already be taken at the time of rollback). */
    fun manifest(id: String, version: Int? = null): MiniAppManifest = synchronized(lock) {
        val n = version ?: currentVersion(known(id))
        val m = parseManifest(versionDir(known(id), n).resolve(APP_JSON).readText()).getOrThrow()
        val name = if (version == null) indexedName(id, n) else null
        if (name == null || name == m.name) m else m.copy(name = name)
    }

    private fun indexedName(id: String, version: Int): String? =
        loadIndex().firstOrNull { it.id == id && it.version == version }?.name

    /** Interface files, scripts, etc. in version [version]: relative path → bytes (excluding app.json). */
    fun files(id: String, version: Int? = null): Map<String, Long> {
        val dir = versionDir(known(id), version ?: currentVersion(id))
        return dir.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it.length() }
            .filter { (path, _) -> path != APP_JSON && path != NOTE_JSON }
            .toMap(sortedMapOf())
    }

    /** Read a file in version [version]; Path is null if non-compliant or does not exist. */
    fun read(id: String, path: String, version: Int? = null): ByteArray? {
        if (!ID.matches(id) || (pathIssue(path) != null && path != APP_JSON)) return null
        if (path == APP_JSON && version == null) return synchronized(lock) {
            val n = currentVersion(id)
            val raw = read(id, path, n) ?: return@synchronized null
            val name = indexedName(id, n) ?: return@synchronized raw
            val m = parseManifest(raw.decodeToString()).getOrNull() ?: return@synchronized raw
            if (m.name == name) raw
            else MiniAppJson.encodeToString(MiniAppManifest.serializer(), m.copy(name = name)).toByteArray()
        }
        val f = versionDir(id, version ?: currentVersion(id)).resolve(path)
        return if (f.isFile) f.readBytes() else null
    }

    /** Current version's directory: interface address 'https://app.ultronpro.local/` maps here, and the UI in the list is relative to it. */
    fun uiDir(id: String): File = versionDir(known(id), currentVersion(id))

    /** Version list, listed by version number from smallest to largest. */
    fun versions(id: String): List<VersionInfo> = synchronized(lock) {
        versionNumbers(known(id)).map { n ->
            val note = JSON.decodeFromString(VersionNote.serializer(), versionDir(id, n).resolve(NOTE_JSON).readText())
            VersionInfo(n, note.atMs, note.note)
        }
    }

    // ---- Creating and Saving New Versions ----

    /**
     * New: write version 1 ([note] is the change note for this version), create the database, and register. Any failure will delete the app's directory and throw it out.
     * When a name collides with an existing mini app, save it as [requested] plus "(2)", and the returned registration will prevail.
     */
    fun create(
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        conversationId: String?,
        note: String = "",
    ): MiniAppEntry {
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, null)
            val id = newId(m.name)
            val now = clock()
            val dir = root.resolve(id)
            try {
                writeVersion(versionDir(id, 1), m, files, now, note)
                writeCurrent(id, 1)
                SchemaSql.init(db(id), m)
                MiniAppEntry(id, m.name, 1, now, now, now, origin, conversationId).also { saveIndex(loadIndex() + it) }
            } catch (e: Throwable) {
                closeDbs(id)
                dir.deleteRecursively()
                throw e
            }
        }
        return entry
    }

    /**
     * Save the new version (Design Draft §11.3 Steps 3 and 5): When migrating, first snapshot → [SchemaDiff.apply] (with built-in transactions, also increments 1 schema_version)
     * → Write 'versions/<max+1>/' → Change current and register; Keep the last 20 versions and 3 snapshots.
     * If any step fails, the library, file, current, and registration all return to the previous call and throw again.
     * When the name is changed to another app, save it as [requested] plus "(2)", and the returned registration will be the standard.
     */
    fun commit(
        id: String,
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        plan: SchemaPlan,
        note: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): MiniAppEntry {
        known(id)
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, id)
            val index = loadIndex()
            val old = index.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
            val oldVersion = currentVersion(id)
            val newVersion = (versionNumbers(id).maxOrNull() ?: 0) + 1
            val now = clock()
            val staging = versionsDir(id).resolve("$newVersion$TMP")
            val final = versionDir(id, newVersion)
            val snapshot = snapshotFile(id, oldVersion)
            val snapshotTmp = File(snapshot.path + TMP)
            val snapshotBak = File(snapshot.path + BAK)
            val updated = old.copy(name = m.name, version = newVersion, updatedMs = now)
            var migrated = false
            var snapshotMoved = false
            try {
                staging.deleteRecursively()
                writeVersion(staging, m, files, now, note)
                if (plan.steps.isNotEmpty()) takeSnapshot(id, snapshotTmp, now)
                SchemaDiff.apply(db(id), plan, zone)
                migrated = plan.steps.isNotEmpty()
                move(staging, final)
                if (plan.steps.isNotEmpty()) {
                    if (snapshot.exists()) move(snapshot, snapshotBak)
                    move(snapshotTmp, snapshot)
                    snapshotMoved = true
                }
                writeCurrent(id, newVersion)
                saveIndex(index.map { if (it.id == id) updated else it })
            } catch (e: Throwable) {
                runCatching {
                    if (migrated) restoreDb(id, if (snapshotMoved) snapshot else snapshotTmp)
                    if (snapshotMoved) {
                        snapshot.delete()
                        if (snapshotBak.exists()) move(snapshotBak, snapshot)
                    }
                    snapshotTmp.delete()
                    staging.deleteRecursively()
                    final.deleteRecursively()
                    writeCurrent(id, oldVersion)
                    saveIndex(index)
                }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
            snapshotBak.delete()
            pruneVersions(id, newVersion)
            pruneSnapshots(id)
            updated
        }
        bump(id)
        return entry
    }

    // ---- Revert ----

    /**
     * Return to edition [version] (Design Draft §11.4). That version of the table structure was a subset of the existing structure in the library (just missing the columns or tables added later), so I just reverted directly,
     * Extra columns and tables are left undisplayed; Not a subset to restore snapshot: [useSnapshot] returns only [RollbackResult.NeedsSnapshot] when false.
     * Revert without creating a new version, only referring to the current version.
     */
    fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult {
        val result = synchronized(lock) {
            require(version in versionNumbers(known(id))) { "no version $version of $id" }
            val target = manifest(id, version)
            if (isSubset(id, target)) {
                pointTo(id, version, target)
                return@synchronized RollbackResult.Done
            }
            val (file, atMs) = findSnapshot(id, target) ?: return@synchronized RollbackResult.NoSnapshot
            if (!useSnapshot) return@synchronized RollbackResult.NeedsSnapshot(atMs, newerRows(id, atMs))
            restoreDb(id, file)
            pointTo(id, version, target)
            RollbackResult.Done
        }
        if (result == RollbackResult.Done) bump(id)
        return result
    }

    // ---- Library ----

    /** Read-write connections, one cache per small application; Do not close the caller. */
    fun db(id: String): SqlDb = synchronized(lock) {
        known(id)
        awaitRestore()
        dbs.getOrPut(id) { opener.open(dbFile(id).also { it.parentFile.mkdirs() }, false) }
    }

    /** Read-only connections (for read-only SQL), one cache per small application; Do not close the caller. */
    fun readDb(id: String): SqlDb = synchronized(lock) {
        // First, make sure the write connection is open: both the library file and WAL settings are set by it
        db(id)
        readDbs.getOrPut(id) { opener.open(dbFile(id), true) }
    }

    /** An engine that performs actions according to the current version manifest; Increment the data version number after each write or revocation. After rolling back or saving a new version, you need to retake it. */
    fun engine(id: String, zone: ZoneId): ActionEngine = ActionEngine(db(known(id)), manifest(id), clock, zone) { bump(id) }

    /** Notification writes share this lock with toggling and switching versions, preventing the verified source from changing before writing. */
    internal fun runIfNoticeFeedCurrent(
        id: String,
        version: Int,
        feed: FeedDecl,
        state: FeedState,
        write: () -> ActionResult,
    ): ActionResult? = synchronized(lock) {
        awaitRestore()
        val current = entry(id)
        if (current?.version != version || !state.enabled || current.feeds[feed.id] != state ||
            feed.on.notification == null || feed !in manifest(id).feeds
        ) return@synchronized null
        write()
    }

    /** file Directory where files are stored `data/files/` (does not follow version; The column contains paths relative to it). */
    fun filesDir(id: String): File = dataDir(known(id)).resolve("files")

    /** Data version number in memory: add one after action, write, save new version, rollback. */
    fun dataVersion(id: String): Long = dataVersions[id] ?: 0L

    /**
     * Import the data included in the package (Design Draft §12.2 Step 3): Copy the rows from [source] into the library of this small application ([ImportedData.copy]] according to the current list:
     * First, I checked, only copy the columns declared in the manifest, always using import as the source. After copying, add one to the data version number. The library file itself is not changed, so there is no need to close the connection;
     * [source] is a temporary copy of the caller, which will be opened here. Returns the number of lines copied in; When data is unusable, it discards [IllegalArgumentException], but the library remains unchanged.
     */
    fun importData(id: String, source: File): Int {
        known(id)
        val n = synchronized(lock) { ImportedData.copy(source, db(id), manifest(id), opener) }
        bump(id)
        return n
    }

    /**
     * Close all cached connections (before and after replacing library files during backup or recovery): open connections will continue to read and write to the replaced old files.
     * Next time, click [db], [[readDb] to reopen the file on the disk. [reopened] When true (after the file is replaced), each registered small application data version number is incremented by one,
     * The open interface reloads and reconnects the connection.
     */
    fun closeAll(reopened: Boolean = false) {
        val ids = synchronized(lock) {
            (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
            if (reopened) loadIndex().map { it.id } else emptyList()
        }
        ids.forEach(::bump)
    }

    /**
     * Backup and restore need to replace library files: close all connections, and no one can open the library before [[endRestore] ([[db], [[readDb], etc.).
     * If you don't block it, notify the distribution and data source connections at this time to grab the old files that were to be replaced. After replacing them, when you close them, they will delete the restored -wal and -shm files by path.
     */
    fun beginRestore(): Unit = synchronized(lock) {
        restoreGate = java.util.concurrent.CountDownLatch(1)
        (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
    }

    /**
     * Restore files after replacement (or fail halfway): Release the person waiting to open the library (they opened the files that have been replaced on the disk). Each registered app's data version number is incremented by one,
     * The open interface reloaded. No longer close the connection: when the door is closed, no one can open the library; after release, the connection is connected to a new file, and closing it disconnects the user who is currently using it.
     * Let go and not take [lock]: The person waiting is waiting inside [lock].
     */
    fun endRestore() {
        restoreGate?.countDown()
        restoreGate = null
        synchronized(lock) { loadIndex().map { it.id } }.forEach(::bump)
    }

    /** Delete this small app: close links, delete the directory, and register it. */
    fun delete(id: String): Unit = synchronized(lock) {
        if (!ID.matches(id)) return
        closeDbs(id)
        root.resolve(id).deleteRecursively()
        val all = loadIndex()
        if (all.any { it.id == id }) saveIndex(all.filter { it.id != id })
    }

    // ---- Internal ----

    /**
     * If the id is created by [newId], if it doesn't comply, it should be treated as if this small app doesn't exist (just throw NoSuchElementException as if it can't be found in the registry).
     * Do not join the path. Defense in depth: The caller (tools, bridges, MCPs) has already checked and registered; storage itself does not rely on this.
     */
    private fun known(id: String): String = id.takeIf { ID.matches(it) } ?: throw NoSuchElementException("no mini app $id")

    private fun bump(id: String) {
        dataVersions.merge(id, 1L, Long::plus)
        onChange(id)
    }

    private fun versionsDir(id: String) = root.resolve(id).resolve("versions")
    private fun versionDir(id: String, n: Int) = versionsDir(id).resolve(n.toString())
    private fun dataDir(id: String) = root.resolve(id).resolve("data")
    private fun dbFile(id: String) = dataDir(id).resolve("app.db")
    private fun snapshotsDir(id: String) = dataDir(id).resolve("snapshots")
    private fun snapshotFile(id: String, n: Int) = snapshotsDir(id).resolve("$n.db")
    private fun indexFile() = root.resolve("index.json")

    private fun currentVersion(id: String): Int =
        root.resolve(id).resolve("current").readText().trim().toIntOrNull() ?: error("bad current version of $id")

    private fun writeCurrent(id: String, n: Int) {
        AtomicFiles.write(root.resolve(id).resolve("current"), n.toString(), durable = true)
    }

    /** Existing version numbers (directory names are purely numeric). */
    private fun versionNumbers(id: String): List<Int> =
        versionsDir(id).list().orEmpty().mapNotNull { it.toIntOrNull() }.sorted()

    private fun writeVersion(dir: File, m: MiniAppManifest, files: Map<String, ByteArray>, atMs: Long, note: String) {
        dir.mkdirs()
        files.forEach { (path, bytes) -> dir.resolve(path).also { it.parentFile.mkdirs() }.writeBytes(bytes) }
        dir.resolve(APP_JSON).writeText(MiniAppJson.encodeToString(MiniAppManifest.serializer(), m))
        dir.resolve(NOTE_JSON).writeText(JSON.encodeToString(VersionNote.serializer(), VersionNote(atMs, note)))
    }

    /** Current refers to the [version] edition, registered under that version's name, and deduplicated according to the rules at the time of saving. */
    private fun pointTo(id: String, version: Int, target: MiniAppManifest) {
        val name = distinctName(target, id).name
        val all = loadIndex()
        writeCurrent(id, version)
        saveIndex(all.map { if (it.id == id) it.copy(name = name, version = version, updatedMs = clock()) else it })
    }

    /** Only the last 20 versions are retained; The current version will not be deleted. */
    private fun pruneVersions(id: String, current: Int) {
        versionNumbers(id).dropLast(KEEP_VERSIONS).filter { it != current }.forEach { versionDir(id, it).deleteRecursively() }
    }

    /** Keep only the most recent 3 snapshots (by snapshot time). */
    private fun pruneSnapshots(id: String) {
        snapshots(id).sortedByDescending { it.second }.drop(KEEP_SNAPSHOTS).forEach { (f, _) -> (sidecars(f) + f).forEach(File::delete) }
    }

    /** Existing snapshot: File → snapshot time. */
    private fun snapshots(id: String): List<Pair<File, Long>> =
        snapshotsDir(id).listFiles().orEmpty().filter { it.isFile && SNAPSHOT_NAME.matches(it.name) }.map { it to snapshotAt(it) }

    /** VACUUM INTO copies a copy, then record the snapshot time in the copied repository (the fallback prompt "Data from X is needed"). */
    private fun takeSnapshot(id: String, target: File, now: Long) {
        target.parentFile.mkdirs()
        target.delete()
        db(id).vacuumInto(target)
        opener.open(target, false).use { snap ->
            snap.exec("INSERT OR REPLACE INTO _ultronpro_meta (key, value) VALUES (?, ?)", listOf(SNAPSHOT_AT, now.toString()))
            // Snapshot mode reverts to normal log mode: after opening read-only (check snapshot time), -wal or -shm will no longer be left, and the snapshot will always have only one file
            snap.exec("PRAGMA journal_mode=DELETE")
        }
        sidecars(target).forEach(File::delete)
    }

    private fun snapshotAt(file: File): Long = runCatching {
        opener.open(file, true).use { db ->
            (db.query("SELECT value FROM _ultronpro_meta WHERE key = ?", listOf(SNAPSHOT_AT)).rows.single().single() as String).toLong()
        }
    }.getOrElse { file.lastModified() }

    /**
     * Replace the library with [source]: first close the cached connection, delete WAL, copy it, and then open it; Delete the snapshot time entry.
     * Before replacement, record the maximum revocation number ever issued, then write back to the new repository (take the larger sides): after taking the snapshot, the number sent to the user will not be sent again.
     */
    private fun restoreDb(id: String, source: File) {
        val high = BatchNumbers.high(db(id))
        closeDbs(id)
        val target = dbFile(id)
        (sidecars(target) + target).forEach(File::delete)
        source.copyTo(target)
        val db = db(id)
        db.tx {
            db.exec("DELETE FROM _ultronpro_meta WHERE key = ?", listOf(SNAPSHOT_AT))
            BatchNumbers.record(db, maxOf(high, BatchNumbers.high(db)))
        }
    }

    /**
     * Wait here during recovery (adjust in [lock]; [endRestore] When releasing, the lock is not taken, so it does not equate).
     * If you wait too long (if recovery gets stuck), you might throw the wrong thing, and don't let the vault owner hang forever.
     */
    private fun awaitRestore() {
        val gate = restoreGate ?: return
        check(gate.await(RESTORE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) { "Restoring backup, the mini app's library is temporarily inaccessible" }
    }

    private fun closeDbs(id: String) {
        listOfNotNull(readDbs.remove(id), dbs.remove(id)).forEach { runCatching { it.close() } }
    }

    private fun sidecars(db: File) = listOf(File(db.path + "-wal"), File(db.path + "-shm"), File(db.path + "-journal"))

    /**
     * [target] table structure is a subset of existing structures in the database: every table and every column has the same storage type;
     * The current list also declares columns, and the column types must be the same (both money and time store integers; you can't tell them apart just by looking at the storage type).
     */
    private fun isSubset(id: String, target: MiniAppManifest): Boolean {
        val current = manifest(id)
        val db = db(id)
        return target.tables.all { (table, decl) ->
            val physical = db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
                val name = r.columns.indexOf("name")
                val type = r.columns.indexOf("type")
                r.rows.associate { it[name] as String to it[type] as String }
            }
            physical.isNotEmpty() && decl.columns.all { (col, d) ->
                physical[col].equals(SchemaSql.sqlType(d.type), ignoreCase = true) &&
                    current.tables[table]?.columns?.get(col)?.let { it.type == d.type } ?: true
            }
        }
    }

    /**
     * Snapshots that can replace the library back to [target] with the same version of the snapshot as the table declaration (including the snapshot of the version itself).
     * Take the latest one. Snapshots that have been cleared in the version directory cannot recognize the structure, so do not use them.
     */
    private fun findSnapshot(id: String, target: MiniAppManifest): Pair<File, Long>? =
        snapshots(id).filter { (file, _) ->
            val n = file.name.removeSuffix(".db").toInt()
            n in versionNumbers(id) && manifest(id, n).tables == target.tables
        }.maxByOrNull { it.second }

    /** Number of new or modified rows after snapshots (lost when reverting to snapshots). */
    private fun newerRows(id: String, atMs: Long): Int {
        val db = db(id)
        val tables = db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '\\_ultronpro\\_%' ESCAPE '\\'")
            .rows.map { it.single() as String }
        return tables.sumOf { t ->
            (db.query("SELECT count(*) FROM ${SchemaSql.quote(t)} WHERE _created > ? OR _updated > ?", listOf(atMs, atMs)).rows.single().single() as Long).toInt()
        }
    }

    private fun loadIndex(): List<MiniAppEntry> {
        val f = indexFile()
        if (!f.isFile) return emptyList()
        return runCatching { JSON.decodeFromString(Index.serializer(), f.readText()).apps }.getOrElse {
            // Register faults on-site to prevent the entire function from operating; The catalogs for each small app are still available
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, clock())
            emptyList()
        }
    }

    private fun saveIndex(apps: List<MiniAppEntry>) {
        root.mkdirs()
        AtomicFiles.write(indexFile(), JSON.encodeToString(Index.serializer(), Index(apps)), durable = true)
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    @Serializable
    private data class Index(val apps: List<MiniAppEntry> = emptyList())

    @Serializable
    private data class VersionNote(val atMs: Long, val note: String)

    companion object {
        const val KEEP_VERSIONS = 20
        const val KEEP_SNAPSHOTS = 3
        /** During the recovery period, the wait for opening the inventory is at most this long; Changing files involves renaming several times, and normally it can't be used from afar. */
        private const val RESTORE_WAIT_MS = 30_000L
        private const val APP_JSON = "app.json"
        private const val NOTE_JSON = "note.json"
        private const val TMP = ".tmp"
        private const val BAK = ".bak"
        private const val SNAPSHOT_AT = "snapshot_at"
        private const val MAX_SLUG = 32
        private val SNAPSHOT_NAME = Regex("^[0-9]+\\.db$")

        /** [newId] The created id: a short short line of lowercase letters and numbers, plus 4 hexadecimal digits. */
        val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")
        private val PATH = Regex("^[a-zA-Z0-9_\\-./]+$")
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** Where the file path in the version is non-compliant; null means yes. app.json are written from the list, note.json are version notes, but none are accepted. */
        fun pathIssue(path: String): String? = when {
            !PATH.matches(path) -> "only letters, digits, _ - . / are allowed"
            path.startsWith("/") -> "must be relative"
            ".." in path -> "must not contain .."
            path.split('/').any { it.isEmpty() || it == "." } -> "empty or . segment"
            path == APP_JSON || path == NOTE_JSON -> "$path is reserved"
            else -> null
        }

        private fun checkFiles(files: Map<String, ByteArray>) {
            files.keys.forEach { p -> pathIssue(p)?.let { throw IllegalArgumentException("bad file path \"$p\": $it") } }
        }
    }
}
