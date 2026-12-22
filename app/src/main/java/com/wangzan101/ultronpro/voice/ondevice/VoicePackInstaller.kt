package com.wangzan101.ultronpro.voice.ondevice

import android.content.Context
import android.net.ConnectivityManager
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.about.ApkIntegrity
import com.wangzan101.ultronpro.about.MirrorSettings
import com.wangzan101.ultronpro.about.UpdateMirrors
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.download.DownloadFile
import com.wangzan101.ultronpro.download.DownloadProgress
import com.wangzan101.ultronpro.download.DownloadUrls
import com.wangzan101.ultronpro.download.VerifiedDownload
import com.wangzan101.ultronpro.voice.model.VoiceCatalogStore
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * To download and delete voice packs, adjust it through the voice pack line on the settings page (it has no interface itself).
 *
 * - **There is only one download of the same package at the same time**: The second request is not queued, `download` returns false; [busy] can be used to judge the interface.
 * Deletion does not count as a second request: it first cancels the download that is running, waits for the task to be completely completed, and then deletes it.
 * - Download and staging through [VoicePackStore], and after all passes, [VoicePackStore.commit] will take effect once, and then write the model into the voice directory
 * ([VoiceCatalogStore.installVoicePack]). [VoicePackStore.abandon], staging will not be retained in case of failure or cancellation; when submission fails, the old version will be used and the directory will remain unchanged.
 * `commit` may also throw an error when deleting the old version after the new version has been renamed and takes effect. At this time, take a look at [VoicePackStore.installed]: it will be successful if installed.
 * (The remaining old versions will be cleared by `cleanup` at the next startup).
 * - The download only starts when the user clicks ([download] will not be automatically called elsewhere); it uses the application proxy and does not bind Wi-Fi. Before starting, adjust [preflight] on the interface.
 * - File operations on delete on [io].
 */
class VoicePackInstaller(
    private val catalog: VoicePackCatalog,
    private val store: VoicePackStore,
    private val download: VerifiedDownload,
    private val mirrors: () -> MirrorSettings,
    /** Whether the current network is billed by traffic; in the product it is `ConnectivityManager.isActiveNetworkMetered()`. */
    private val metered: () -> Boolean,
    private val voiceCatalog: VoiceCatalogStore,
    private val engines: OnDeviceEngines,
    private val backends: OnDeviceBackends = OnDeviceBackends(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** The results of the pre-download check; the order is device not supported → insufficient space → billing by traffic needs to be confirmed. */
    sealed interface Preflight {
        data object Ready : Preflight
        /** Pay-per-traffic network: first tell the user to download [bytes] bytes, and then [download] after confirmation. */
        data class ConfirmMetered(val bytes: Long) : Preflight
        data class NoSpace(val needed: Long, val free: Long) : Preflight
        data object UnsupportedDevice : Preflight
    }

    /** One lock for each package: hold it from the beginning of the download to the complete end of the task and deletion. */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lock(entry: VoicePackEntry) = locks.getOrPut(entry.id) { Mutex() }

    /** This package is being downloaded. */
    fun busy(entry: VoicePackEntry): Boolean = lock(entry).isLocked

    /**
     * The source of downloading of a document, in order of order: the user ' s mirror (open, user queue) + Release address, official Release address, fixed submission address upstream.
     * Each one has passed [DownloadUrls.requireTrusted]; those that are unqualified (for example, the user filled in a mirror that is not HTTPS) are not used.
     */
    fun sources(entry: VoicePackEntry, file: VoicePackFile): List<String> {
        val settings = mirrors()
        val release = catalog.releaseUrl(entry, file)
        val upstream = catalog.upstreamUrl(entry, file)
        val candidates = UpdateMirrors.candidates(release, settings).map { it to release } + (upstream to upstream)
        return candidates.filter { (url, official) ->
            try {
                DownloadUrls.requireTrusted(url, official, settings.mirrors, null)
                true
            } catch (_: IllegalArgumentException) {
                false
            }
        }.map { it.first }.distinct()
    }

    fun preflight(entry: VoicePackEntry): Preflight {
        if (!supported(entry)) return Preflight.UnsupportedDevice
        space(entry)?.let { (needed, free) -> return Preflight.NoSpace(needed, free) }
        if (metered()) return Preflight.ConfirmMetered(entry.totalBytes)
        return Preflight.Ready
    }

    /**
     * Start downloading (user point "download" after [preflight]). The package already has downloads that do nothing while they are going on, back to false;
     * Also returns false when there is no available source. See [progress] for progress.
     *
     * On the calling thread, only take the lock and calculate the address of this package (the image settings will be read for the first time), and do not touch staging: build staging (the remnants of the last time will be deleted) in the download task,
     * Do it on a background thread. The lock is held until the task is completely completed; give up staging, release the lock and hang it on the end of the task itself (onEnd of [VerifiedDownload.start]),
     * It does not rely on a new coroutine, so it will not be missed even if the scope is cancelled.
     */
    fun download(entry: VoicePackEntry): Boolean {
        val lock = lock(entry)
        if (!lock.tryLock()) return false
        var started = false
        try {
            val sources = entry.files.map { sources(entry, it) }
            if (sources.any { it.isEmpty() }) return false
            val staging = store.stagingPath(entry)
            val files = entry.files.mapIndexed { i, f ->
                DownloadFile(File(staging, f.name), sources[i], verify = { verify(it, f) }, size = f.size)
            }
            started = download.start(
                key(entry), files,
                prepare = {
                    // Empty new directory, registered as active; only this locked operation will touch it
                    check(store.stagingDir(entry) == staging) { "unexpected staging dir" }
                },
                onEnd = {
                    // When it succeeds, staging has changed its name and this step does nothing; it fails, it cancels, it clears, it cancels.
                    try {
                        store.abandon(entry)
                    } finally {
                        lock.unlock()
                    }
                },
            ) { install(entry, staging) }
        } finally {
            // No start (no source, key occupied, start thrown wrong): staging is not built, only unlocked
            if (!started) lock.unlock()
        }
        return started
    }

    fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress> = download.progress(key(entry))

    /** Cancel the download; staging is cleared after the task is completely stopped, and then [busy] changes back to false. */
    fun cancel(entry: VoicePackEntry) = download.cancel(key(entry))

    /**
     * Delete this package: If there is any download, cancel it first and wait for it to stop completely; then release the loaded model, delete the file, and remove it from the voice directory
     * (The word is entered back to "automatic" when it is selected. Deletes the file by error and then throws it out.
     */
    suspend fun delete(entry: VoicePackEntry) {
        download.cancel(key(entry))
        val lock = lock(entry)
        lock.lock()
        try {
            download.join(key(entry))
            engines.release(entry.id)
            withContext(io) {
                try {
                    store.abandon(entry)
                    store.delete(entry.id)
                } finally {
                    voiceCatalog.removeVoicePack(entry.id)
                }
            }
        } finally {
            lock.unlock()
        }
    }

    /**
     * Submit staging and write it into the voice directory, and then release the loaded model of this package (the old model will not remain in the memory when the version is changed, and the new one will be loaded next time).
     * When submitting an error, staging is no longer there (the name change has taken effect) and the new version is fully installed. This means that an error occurred when deleting the old version later, and it is considered a success;
     * Otherwise, it will be thrown out, and the old version and directory will not be moved. When the same version is re-downloaded, the rename fails. The old copy will be moved back to its original location, and `installed` is not empty either.
     * So just looking at `installed` is not enough, it depends on whether staging is still there.
     */
    private fun install(entry: VoicePackEntry, staging: File) {
        try {
            store.commit(entry, staging)
        } catch (e: IOException) {
            if (staging.exists() || store.installed(entry) == null) throw e
        }
        voiceCatalog.installVoicePack(entry)
        engines.release(entry.id)
    }

    private fun verify(file: File, manifest: VoicePackFile) = ApkIntegrity.verify(file, manifest.size, "sha256:" + manifest.sha256)

    private fun supported(entry: VoicePackEntry): Boolean =
        backends.find(entry.backend)?.let { it.supports(entry.family) && it.abiSupported() } == true

    /** Returned when there is not enough space (required, available). */
    private fun space(entry: VoicePackEntry): Pair<Long, Long>? {
        val needed = entry.totalBytes + VoicePackStore.SPACE_MARGIN
        val free = store.freeBytes()
        return if (free < needed) needed to free else null
    }

    companion object {
        fun key(entry: VoicePackEntry) = "voice-pack:${entry.id}"

        /**
         * When the App is started, [VoicePackStore.cleanup] is called (background thread): the file is installed (any version will work), but there is no package registration of the model in the voice directory.
         * This will happen if the process is killed after the new version is submitted and the rename takes effect but before it is written into the voice directory; if you do not fix it, it will be packaged but cannot be selected. The registered ones do not move or write.
         */
        fun restoreInstalled(catalog: VoicePackCatalog, store: VoicePackStore, voiceCatalog: VoiceCatalogStore) {
            voiceCatalog.restoreVoicePacks(catalog.packs.filter { store.installedAny(it) != null })
        }

        @Volatile
        private var shared: VoicePackInstaller? = null

        /** A shared copy in the App (shares the same [VoicePackStore], list and voice directory with [VoiceModelEnvironment]). */
        fun get(context: Context): VoicePackInstaller = shared ?: synchronized(this) {
            shared ?: create(context.applicationContext).also { shared = it }
        }

        private fun create(context: Context): VoicePackInstaller {
            val env = VoiceModelEnvironment.get(context)
            val app = context as UltronProApp
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            return VoicePackInstaller(
                catalog = env.voicePackCatalog!!(),
                store = env.voicePacks!!,
                // Go-applicing agent (including SOCKS), without binding Wi-Fi: downloads only start at user point on time
                download = VerifiedDownload(NetProxy.shared.client(OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS))),
                mirrors = app.updateMirrors::snapshot,
                // I'd rather ask more when I can't get the information on the Internet
                metered = { connectivity?.isActiveNetworkMetered ?: true },
                voiceCatalog = env.catalog,
                engines = OnDeviceEngines.shared,
            )
        }
    }
}
