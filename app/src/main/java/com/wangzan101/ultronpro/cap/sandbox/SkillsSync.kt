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
 * Synchronize the skill scripts (manifest + files listed in the manifest) packaged with the App to `files/sandbox/skills/`, and the sandbox is `/opt/ultronpro/skills`.
 * This directory can be written in the sandbox (the binding of PRoot is writable), so every time it is checked according to the actual content on the disk: it will not be moved unless it is exactly the same as the packaged one;
 * For extra, missing, modified files, or non-ordinary files such as links, write a new one next to it and then replace it as a whole.
 *
 * Parallel tasks: synchronization is performed serially by [lock]; at the moment of changing the directory, the script being started in another task may not be able to find the file and report an error (returning truthfully).
 * The interpreter that is already running has already read the script and is not affected. run_bundled_script will be checked byte by byte ([matches]) before running.
 */
object SkillsSync {
    private val lock = Mutex()
    private val packaged by lazy { GuideCatalog.loadBundled().scriptFiles() }

    /** Only for real machine testing: temporarily add a test skill. The official code does not set it. */
    @VisibleForTesting
    @Volatile var extraForTests: Map<String, ByteArray> = emptyMap()

    /** The standard skills imported by the user (in use and on trial) must be put into the file `imported/<name>/`; UltronProApp is connected to the personal skill storage. */
    @Volatile var imported: () -> Map<String, ByteArray> = { emptyMap() }

    val bundled: Map<String, ByteArray> get() {
        val extra = runCatching(imported).getOrDefault(emptyMap())
        return if (extraForTests.isEmpty() && extra.isEmpty()) packaged else packaged + extra + extraForTests
    }

    /**
     * Mutually exclusive with installation and reset via [SandboxTree] (this step in the installation is run within the permission held by the installation); [proceed] Look again after getting the permission:
     * Do not write until the operating environment is reset (no longer ready) during the licensing period, so as not to create a new skill directory in the newly deleted directory.
     */
    suspend fun sync(dirs: SandboxDirs, files: Map<String, ByteArray> = bundled, proceed: () -> Boolean = { true }) = dirs.tree.shared { lock.withLock {
        withContext(Dispatchers.IO) {
            if (!proceed()) return@withContext
            if (onDisk(dirs)?.let(::hashOf) == hashOf(files)) return@withContext
            val staging = File(dirs.root, "skills.new")
            RootfsExtractor.deleteTree(staging)
            staging.mkdirs()
            for ((rel, bytes) in files) {
                // Paths from the pack list;shows the rule not to write outside the directory
                val f = SandboxPaths.resolveHost(staging, rel) ?: continue
                f.parentFile?.mkdirs()
                f.writeBytes(bytes)
            }
            // The skills inventory sandbox is moving: the whole deletion is by the handle, and the directory that was replaced by a link is not followed
            dirs.gate.deleteTree(dirs.root, dirs.skills.name)
            check(staging.renameTo(dirs.skills)) { "could not move synced skills into place" }
            // Old version is no longer used, as judged by tag file
            File(dirs.root, "skills.sha256").delete()
        }
    } }

    /** [rel] is byte-for-byte identical to packed [expected] on disk (read via gate, not following links). */
    internal fun matches(dirs: SandboxDirs, rel: String, expected: ByteArray): Boolean = try {
        dirs.gate.openRead(dirs.skills, rel).use { g -> g.size == expected.size.toLong() && g.read(0, expected.size).contentEquals(expected) }
    } catch (e: SandboxError) {
        false
    } catch (e: IOException) {
        false
    }

    /** All files in the directory (relative path → content); if there are links, special files, or are too large or cannot be read, they will be null (will be treated as inconsistent). The directory is listed just to find the name, and the content is read through the pass. */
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

    /** The packaged skill scripts plus imported skills (maximum 10 MB each) are much smaller than this; large files stuffed into the sandbox are not read into the memory, and are directly resynchronized as inconsistent. */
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
