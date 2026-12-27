package com.wangzan101.ultronpro.backup

import android.content.Context
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

/** On the "Backup and Data" page, the storage usage item corresponds to a section in the app's private directory. */
enum class StorageItem { CONVERSATIONS, RUNS, WORKSPACES, SANDBOX, VOICE_PACKS, MINI_APPS, WEBVIEW, TRACES, CACHE,
    /** Actual app usage minus the above items: those not listed are counted here, so the total is always actual usage. */
    OTHER }

data class StorageEntry(val item: StorageItem, val bytes: Long)

/** Sum the space occupied by the app by directory. Disk read, set on the IO thread. */
object StorageUsage {
    /** Which directories are included in each item (directories that do not exist count as 0). */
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

    /** All private storage of the app: Android/data/package names in the internal data directory and external storage. */
    fun roots(context: Context): List<File> =
        listOfNotNull(context.dataDir, context.getExternalFilesDir(null)?.parentFile)

    /**
     * Measure the size of each item, with the largest item in front. When [roots] is given, add an additional term [[StorageItem.OTHER]: the total size of roots minus the sum of the terms,
     * This way, even if the newly added table of contents isn't listed separately, it will still appear under 'Other', so the total will not be undercounted.
     */
    fun measure(dirs: Map<StorageItem, List<File>>, roots: List<File> = emptyList()): List<StorageEntry> {
        val listed = dirs.map { (item, list) -> StorageEntry(item, list.sumOf { treeBytes(it.toPath()) }) }
        val other = if (roots.isEmpty()) emptyList()
        else listOf(StorageEntry(StorageItem.OTHER, (roots.sumOf { treeBytes(it.toPath()) } - listed.sumOf { it.bytes }).coerceAtLeast(0)))
        return (listed + other).sortedByDescending { it.bytes }
    }

    /**
     * Which rows on the page are listed: cache merged into "Other"; if [showTraces] is fake (official version), detailed trace is also merged; 0 bytes are not listed; From large to small.
     * What is merged is just not listed separately; the total is still the sum of all as usual.
     */
    fun shown(entries: List<StorageEntry>, showTraces: Boolean): List<StorageEntry> {
        val folded = setOfNotNull(StorageItem.CACHE, StorageItem.TRACES.takeUnless { showTraces })
        val other = entries.filter { it.item == StorageItem.OTHER || it.item in folded }.sumOf { it.bytes }
        return (entries.filter { it.item != StorageItem.OTHER && it.item !in folded } + StorageEntry(StorageItem.OTHER, other))
            .filter { it.bytes > 0 }
            .sortedByDescending { it.bytes }
    }

    /** The sum of the sizes of ordinary files in the directory tree, without following the link. */
    fun treeBytes(root: Path): Long = when {
        root.isRegularFile(LinkOption.NOFOLLOW_LINKS) -> runCatching { Files.size(root) }.getOrDefault(0L)
        // While measuring files, files are deleted (cache often does), and others are being measured as well
        root.isDirectory(LinkOption.NOFOLLOW_LINKS) -> root.toFile().listFiles().orEmpty().sumOf { treeBytes(it.toPath()) }
        else -> 0L
    }
}
