package com.wangzan101.ultronpro.voice.ondevice

import android.os.StatFs
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** The status of a voice package on this machine, the card on the settings page is displayed according to it. */
enum class VoicePackStatus {
    NotInstalled,
    Installed,

    /** The directory of the current version is there, but the files are missing or the sizes do not match; you need to download it again. */
    Corrupt,

    /** Only the old version is installed: it can be used as usual ([VoicePackStore.installedAny]), the card prompts that there is a new version, and it is up to the user to decide whether to update it. */
    UpdateAvailable,
}

/**
 * The voice bag is in the room of this plane.:`<root>/<Packageid>/<Version>/<Filename>`,root Yes. `filesDir/voice-models`(Backup does not contain this directory)。
 * Download and Import First Write `<root>/.staging/<Packageid>-<Version>/`,After all is passed [commit] Effective once a change of name,And then delete the old version.;
 * Only staging will be lost if it fails midway, and the installed version will not be affected.
 *
 * Only check the file size when loading, and do not recalculate the hash (a few hundred MB is too slow); the hash is verified when the download and import are completed.
 * [freeSpace] is replaceable only for testing. By default, [StatFs] is used to obtain the available space of the partition where root is located.
 *
 * Concurrency: [stagingDir], [commit], [abandon], [delete], [cleanup] are mutually exclusive in the same process (process-level lock, no matter how many instances are created),
 * Both blocking file operations, in the back channel line. [stagingDir] gives a directory "in use" until [commit] or [abandon];
 * [cleanup] Do not leave staging in use. After the process is killed, the registration will be cleared, and the [cleanup] that is started next time will clear out the residue.
 * Therefore, downloading and importing (Task 7) must be staging, submitted or abandoned through this class, and you cannot create directories under `.staging` yourself.
 *
 * Deletion does not follow symbolic links: the link itself is deleted, and the things pointed to by the links are not moved; things that are not under root are not deleted.
 */
class VoicePackStore(
    private val root: File,
    private val freeSpace: (File) -> Long = { StatFs(it.path).availableBytes },
) {
    private val staging get() = File(root, STAGING)

    /** Return it when the current version is fully installed (each file is in, size and list consistent), otherwise null. */
    fun installed(entry: VoicePackEntry): InstalledVoicePack? {
        val dir = versionDir(entry.id, entry.version)
        return if (complete(entry, dir)) InstalledVoicePack(entry, dir) else null
    }

    /**
     * The one that can be used: if the current version is fully installed, it is the one; otherwise, it is the latest one among the old versions that have been installed.
     * There is no size list in the old version, only the files (according to the file names in the current list) are there.
     */
    fun installedAny(entry: VoicePackEntry): InstalledVoicePack? =
        installed(entry) ?: olderVersions(entry).firstOrNull { (_, dir) -> filesPresent(entry, dir) }
            ?.let { (_, dir) -> InstalledVoicePack(entry, dir) }

    fun status(entry: VoicePackEntry): VoicePackStatus = when {
        installed(entry) != null -> VoicePackStatus.Installed
        versionDir(entry.id, entry.version).exists() -> VoicePackStatus.Corrupt
        installedAny(entry) != null -> VoicePackStatus.UpdateAvailable
        else -> VoicePackStatus.NotInstalled
    }

    /** The staging directory of this version of this package is a newly created empty directory every time (remnants that were not downloaded last time are cleared), and is registered as being in use. */
    fun stagingDir(entry: VoicePackEntry): File = synchronized(lock) {
        val dir = stagingFor(entry)
        deleteInside(dir)
        if (!dir.mkdirs()) throw IOException("cannot create $dir")
        active += dir.canonicalPath
        dir
    }

    /** [stagingDir] will give the path; only the path is calculated, no directory is created or registered. Used when downloading, you need to spell out the target path of each file in advance. */
    fun stagingPath(entry: VoicePackEntry): File = stagingFor(entry)

    /** Download or import failed, canceled: delete the staging of this version of this package, and cancel the registration in use. */
    fun abandon(entry: VoicePackEntry) = synchronized(lock) {
        val dir = stagingFor(entry)
        active -= dir.canonicalPath
        deleteInside(dir)
    }

    /**
     * - Okay. [stagingDir] Change name `<id>/<Version>/` Entry into force,And then we delete the rest of the package.
     * If the file in staging is incomplete or the size is incorrect, [IOException] will be thrown, and nothing will happen; if the rename fails, [IOException] will be thrown, and the original version will be retained.
     *
     * When redownloading the same version,The one you've got on the line, move it to. `<id>/<Version>.previous`,New name changed successfully and then deleted. Move to the package directory instead of
     * In staging: Whichever step of the process is killed, a usable copy can be found in the next [cleanup] (the old one will be moved back before the new one comes in).
     */
    fun commit(entry: VoicePackEntry, stagingDir: File): InstalledVoicePack = synchronized(lock) {
        if (!complete(entry, stagingDir)) throw IOException("voice pack ${entry.id} staging is incomplete")
        val target = versionDir(entry.id, entry.version)
        target.parentFile?.mkdirs()
        val previous = asideFor(target)
        deleteInside(previous)
        if (target.exists() && !target.renameTo(previous)) throw IOException("cannot move aside $target")
        if (!stagingDir.renameTo(target)) {
            if (previous.exists()) previous.renameTo(target)
            throw IOException("cannot move $stagingDir to $target")
        }
        active -= stagingDir.canonicalPath
        target.parentFile?.listFiles()?.filter { it != target }?.forEach { deleteInside(it) }
        InstalledVoicePack(entry, target)
    }

    /** Delete all versions of this package. */
    fun delete(id: String) = synchronized(lock) {
        deleteInside(File(root, safeId(id)))
    }

    /**
     * App is transferred once (backstage): remove the unused staging residue, the package that is no longer on the list, and the version of each package except "the one that works".
     * First, [commit] He was killed in the middle of the trip. `<Version>.previous` Move back to the original.(It's new, and it's not needed.)。
     * A useful version of the directory (state display "damaged" and hints for downloading) is kept, and the rest deleted.
     */
    fun cleanup(catalog: VoicePackCatalog) = synchronized(lock) {
        if (!root.isDirectory) return@synchronized
        staging.listFiles()?.filter { it.canonicalPath !in active }?.forEach { deleteInside(it) }
        if (staging.list()?.isEmpty() == true) staging.delete()
        root.listFiles()?.forEach { idDir ->
            if (idDir.name == STAGING) return@forEach
            val entry = catalog.entry(idDir.name)
            if (entry == null || isLink(idDir) || !idDir.isDirectory) {
                deleteInside(idDir)
                return@forEach
            }
            restoreAside(idDir)
            val keep = installedAny(entry)?.dir ?: versionDir(entry.id, entry.version)
            idDir.listFiles()?.filter { it != keep }?.forEach { deleteInside(it) }
        }
    }

    /** The number of available bytes in the partition where root is located; at least the package size plus [SPACE_MARGIN] is required before downloading and importing. */
    fun freeBytes(): Long {
        root.mkdirs()
        return freeSpace(root)
    }

    private fun stagingFor(entry: VoicePackEntry) = File(staging, "${safeId(entry.id)}-${entry.version}")

    private fun versionDir(id: String, version: Int) = File(File(root, safeId(id)), version.toString())

    private fun asideFor(target: File) = File(target.parentFile, target.name + ASIDE)

    /** `<Version>.previous` There's no place left.(commit He was killed after moving the old ones.):Move back. */
    private fun restoreAside(idDir: File) {
        idDir.listFiles()?.filter { it.name.endsWith(ASIDE) && !isLink(it) }?.forEach { aside ->
            val target = File(idDir, aside.name.removeSuffix(ASIDE))
            if (!target.exists() && !isLink(target)) aside.renameTo(target)
        }
    }

    /** Version directory older than the current version, newer first. Names such as `.previous` that are not pure numbers do not count. */
    private fun olderVersions(entry: VoicePackEntry): List<Pair<Int, File>> =
        File(root, safeId(entry.id)).listFiles().orEmpty()
            .mapNotNull { dir -> dir.name.toIntOrNull()?.takeIf { it < entry.version && dir.isDirectory }?.let { it to dir } }
            .sortedByDescending { it.first }

    private fun complete(entry: VoicePackEntry, dir: File): Boolean =
        dir.isDirectory && entry.files.all { f -> File(dir, f.name).let { it.isFile && it.length() == f.size } }

    private fun filesPresent(entry: VoicePackEntry, dir: File): Boolean =
        dir.isDirectory && entry.files.all { File(dir, it.name).isFile }

    private fun isLink(f: File) = Files.isSymbolicLink(f.toPath())

    /**
     * Delete [f]: If it is a symbolic link, only the link itself will be deleted; if it is not under root, it will not move; the directory will be deleted layer by layer without following the link.
     * (`File.deleteRecursively` will delete links pointing to directories).
     */
    private fun deleteInside(f: File) {
        val path = f.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(path)) {
            Files.deleteIfExists(path)
            return
        }
        val base = root.canonicalPath + File.separator
        if (!f.canonicalPath.startsWith(base)) return
        // walkFileTree does not follow links by default: the link is given to visitFile as an ordinary entry, and the link itself is deleted.
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** The package id is used as the directory name: the rules are the same as [VoicePackCatalog.isSafeName], and the name cannot be the same as the staging directory. */
    private fun safeId(id: String): String {
        require(VoicePackCatalog.isSafeName(id) && id != STAGING) { "invalid voice pack id '$id'" }
        return id
    }

    companion object {
        /** The remaining space is the excess of the package size. */
        const val SPACE_MARGIN = 50L * 1024 * 1024
        private const val STAGING = ".staging"
        private const val ASIDE = ".previous"

        /** Process level: App-initiated cleanup and download instances are also mutually exclusive. */
        private val lock = Any()

        /** The staging directory in use (canonical path), [stagingDir] registration, [commit]/[abandon] deletion. Read and write only in [lock]. */
        private val active = HashSet<String>()
    }
}
