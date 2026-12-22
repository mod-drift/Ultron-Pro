package com.wangzan101.ultronpro.backup

import android.content.Context
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

/** The "backup and data" page store occupied one: each corresponds to a piece from the App private directory. */
enum class StorageItem { CONVERSATIONS, RUNS, WORKSPACES, SANDBOX, VOICE_PACKS, MINI_APPS, WEBVIEW, TRACES, CACHE,
    /** The actual occupancy of the App minus the above items: anything not listed separately is counted here, so the total is always the actual occupancy. */
    OTHER }

data class StorageEntry(val item: StorageItem, val bytes: Long)

/** Sum the space occupied by apps by directory. Reading from the disk must be done in the IO thread. */
object StorageUsage {
    /** Which directories each item contains (directories that do not exist are counted as 0). */
    fun dirs(context: Context): Map<StorageItem, List<File>> {
        val files = context.filesDir
        val data = context.dataDir
        return mapOf(
            StorageItem.CONVERSATIONS to listOf(File(files, "conversations")),
            StorageItem.RUNS to listOfNotNull(File(files, "runs"), context.getExternalFilesDir(null)?.let { File(it, "runs") }),
            StorageItem.WORKSPACES to listOf(File(files, "sandbox/work")),
            StorageItem.SANDBOX to listOf(File(files, "sandbox/rootfs")),
            StorageItem.VOICE_PACKS to listOf(File(files, VoiceModelEnvironment.VOICE_PACK_DIR)),
            StorageItem.MINI_APPS to listOf(File(files, "miniapps")),
            StorageItem.WEBVIEW to data.listFiles { f -> f.name.startsWith("app_webview") }.orEmpty().toList(),
            StorageItem.TRACES to listOf(File(context.noBackupFilesDir, "harness-traces")),
            StorageItem.CACHE to listOfNotNull(context.cacheDir, context.externalCacheDir),
        )
    }

    /** All private storage of the App: Android/data/package name in the internal data directory and external storage. */
    fun roots(context: Context): List<File> =
        listOfNotNull(context.dataDir, context.getExternalFilesDir(null)?.parentFile)

    /**
     * Measure the size of each item, with the largest one first. When [roots] is given, add another item [StorageItem.OTHER]: the total size of roots minus the sum of each item,
     * So the new catalogue, even if not listed separately, would appear in "others" and would not be undercalculable.
     */
    fun measure(dirs: Map<StorageItem, List<File>>, roots: List<File> = emptyList()): List<StorageEntry> {
        val listed = dirs.map { (item, list) -> StorageEntry(item, list.sumOf { treeBytes(it.toPath()) }) }
        val other = if (roots.isEmpty()) emptyList()
        else listOf(StorageEntry(StorageItem.OTHER, (roots.sumOf { treeBytes(it.toPath()) } - listed.sumOf { it.bytes }).coerceAtLeast(0)))
        return (listed + other).sortedByDescending { it.bytes }
    }

    /**
     * Which lines are listed above: Cache in conjunction with "others", and [showTraces] in detail when it is a fake (official version) Trace; byte of 0 not in column; from large to small.
     * The only thing that is added is not separate columns, the total is still the sum of all.
     */
    fun shown(entries: List<StorageEntry>, showTraces: Boolean): List<StorageEntry> {
        val folded = setOfNotNull(StorageItem.CACHE, StorageItem.TRACES.takeUnless { showTraces })
        val other = entries.filter { it.item == StorageItem.OTHER || it.item in folded }.sumOf { it.bytes }
        return (entries.filter { it.item != StorageItem.OTHER && it.item !in folded } + StorageEntry(StorageItem.OTHER, other))
            .filter { it.bytes > 0 }
            .sortedByDescending { it.bytes }
    }

    /** The sum of the sizes of ordinary files in the directory tree, without following links. */
    fun treeBytes(root: Path): Long = when {
        root.isRegularFile(LinkOption.NOFOLLOW_LINKS) -> runCatching { Files.size(root) }.getOrDefault(0L)
        // There's a file on the margin that's been deleted and then there's another
        root.isDirectory(LinkOption.NOFOLLOW_LINKS) -> root.toFile().listFiles().orEmpty().sumOf { treeBytes(it.toPath()) }
        else -> 0L
    }
}
