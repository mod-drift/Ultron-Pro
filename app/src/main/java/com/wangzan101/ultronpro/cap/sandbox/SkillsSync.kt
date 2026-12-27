package com.wangzan101.ultronpro.cap.sandbox

import androidx.annotation.VisibleForTesting
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.cap.sandbox.RootfsExtractor
import com.wangzan101.ultronpro.core.workspace.SandboxError
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/**
 * Sync the skill scripts packaged with the app (manifest + files listed in the list) to `files/sandbox/skills/`, with the sandbox set as `/opt/ultronpro/skills`.
 * This directory can be written in the sandbox (PRoot binding is writable), so each time it checks against the actual contents on the disk: it matches exactly as packaged to stay unchanged;
 * For redundant, missing, or modified files, or links appearing in unusual files, first write a new one next to it and then replace it as a whole.
 *
 * Parallel tasks: synchronization is done by [lock] serial; At the moment of redirectory, the script running in another task might not find the file and throw an error (return as is),
 * The interpreter that was already running had already read the script and was unaffected. run_bundled_script Before running, it will check byte by byte ([matches]).
 */
object SkillsSync {
    private val lock = Mutex()
    private val packaged by lazy { GuideCatalog.loadBundled().scriptFiles() }

    /** For real device testing only: temporarily add a testing skill. The official code does not set it. */
    @VisibleForTesting
    @Volatile var extraForTests: Map<String, ByteArray> = emptyMap()

    /** Standard skills imported by users (currently in use or trial) should be placed in files `imported/<name>/`; UltronProApp connects to personal skill storage. */
    @Volatile var imported: () -> Map<String, ByteArray> = { emptyMap() }

    val bundled: Map<String, ByteArray> get() {
        val extra = runCatching(imported).getOrDefault(emptyMap())
        return if (extraForTests.isEmpty() && extra.isEmpty()) packaged else packaged + extra + extraForTests
    }

    /**
     * and installation and reset are mutually exclusive (this step in installation runs within the license held by the installation); [proceed] After obtaining permission, review again:
     * If the runtime environment is reset (no longer ready) during the licensing period, don't write it, so you don't have to create a skill directory in the just deleted directory.
     */
    suspend fun sync(dirs: SandboxDirs, files: Map<String, ByteArray> = bundled, proceed: () -> Boolean = { true }) = dirs.tree.shared { lock.withLock {
        withContext(Dispatchers.IO) {
            if (!proceed()) return@withContext
            if (onDisk(dirs)?.let(::hashOf) == hashOf(files)) return@withContext
            val staging = File(dirs.root, "skills.new")
            RootfsExtractor.deleteTree(staging)
            staging.mkdirs()
            for ((rel, bytes) in files) {
                // Paths from the packaged list; Still parse according to the rules, preventing it from being written outside the directory
                val f = SandboxPaths.resolveHost(staging, rel) ?: continue
                f.parentFile?.mkdirs()
                f.writeBytes(bytes)
            }
            // Skill directory sandbox works: delete entire trees by handle, and directories that get replaced with links midway are not followed
            dirs.gate.deleteTree(dirs.root, dirs.skills.name)
            check(staging.renameTo(dirs.skills)) { "could not move synced skills into place" }
            // The old version is no longer used by the tag file
            File(dirs.root, "skills.sha256").delete()
        }
    } }

    /** [rel] on disk (read via the gate, without following the link) is the same as the packaged [expected] byte-byte. */
    internal fun matches(dirs: SandboxDirs, rel: String, expected: ByteArray): Boolean = try {
        dirs.gate.openRead(dirs.skills, rel).use { g -> g.size == expected.size.toLong() && g.read(0, expected.size).contentEquals(expected) }
    } catch (e: SandboxError) {
        false
    } catch (e: IOException) {
        false
    }

    /** All files in the directory (relative path → content); Links included, special files, large files, or unreadable are null (always treated as inconsistencies). Listing the table of contents is just to find the names; the content is read through the pass. */
    private fun onDisk(dirs: SandboxDirs): Map<String, ByteArray>? {
        val base = dirs.skills.toPath()
        if (!Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS)) return null
        val out = HashMap<String, ByteArray>()
        var total = 0L
        return try {
            Files.walk(base).use { paths ->
                for (p in paths) {
                    if (p == base || Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) continue
                    if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) return null
                    val rel = base.relativize(p).joinToString("/")
                    out[rel] = dirs.gate.openRead(dirs.skills, rel).use { g ->
                        total += g.size
                        if (total > MAX_ON_DISK) return null
                        g.read(0, g.size.toInt())
                    }
                }
            }
            out
        } catch (e: SandboxError) {
            null
        } catch (e: IOException) {
            null
        } catch (e: java.io.UncheckedIOException) {
            null
        }
    }

    /** The packaged skill scripts plus imported skills (up to 10 MB per copy) are much smaller than this; Large files stuffed into the sandbox are not read into memory; they are resynchronized as inconsistencies. */
    private const val MAX_ON_DISK = 256L shl 20

    internal fun hashOf(files: Map<String, ByteArray>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for ((rel, bytes) in files.toSortedMap()) {
            md.update(rel.toByteArray(Charsets.UTF_8)); md.update(0)
            md.update(bytes.size.toString().toByteArray()); md.update(0)
            md.update(bytes)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
