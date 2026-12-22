package com.wangzan101.ultronpro.voice.ui

import android.content.Context
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.about.DownloadPhase
import com.wangzan101.ultronpro.about.UpdateMirrorStore
import com.wangzan101.ultronpro.download.DownloadProgress
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.model.VoiceModelRef
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceCatalog
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceLanguage
import com.wangzan101.ultronpro.voice.ondevice.VoicePackCatalog
import com.wangzan101.ultronpro.voice.ondevice.VoicePackEntry
import com.wangzan101.ultronpro.voice.ondevice.VoicePackInstaller
import com.wangzan101.ultronpro.voice.ondevice.VoicePackInstaller.Preflight
import com.wangzan101.ultronpro.voice.ondevice.VoicePackStatus
import com.wangzan101.ultronpro.voice.ondevice.VoicePackStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * An item on the voice package page. [progress] only appears when the download is in progress or the last download failed (it has not been installed yet).
 */
data class VoicePackCard(
    val entry: VoicePackEntry,
    val status: VoicePackStatus,
    val progress: DownloadProgress?,
    val recommended: Boolean,
)

/** What the user needs to confirm before downloading. */
sealed interface VoicePackPrompt {
    /** Network billed by traffic: indicate the size, and the user confirms before downloading. */
    data class Metered(val entry: VoicePackEntry, val bytes: Long) : VoicePackPrompt
}

/** A result prompt above the card (the latest one). */
sealed interface VoicePackNotice {
    data class NoSpace(val needed: Long, val free: Long) : VoicePackNotice
    data object Unsupported : VoicePackNotice
    /** Already downloading, or there is no available source. */
    data object NotStarted : VoicePackNotice
    data object DeleteFailed : VoicePackNotice
    /** The "Down through Mirror" switch was not stored. */
    data object MirrorSaveFailed : VoicePackNotice
}

/** The installation operation used by the voice pack card; in the App, it is [VoicePackInstaller] plus [VoicePackStore], and the test is replaced with a fake one. */
interface VoicePackOps {
    /** Packages in the list (engines and model families recognized by the current version). */
    val packs: List<VoicePackEntry>
    /** Whether this device can run this package (the engine recognizes this model family and the processor architecture supports it). */
    fun runnable(entry: VoicePackEntry): Boolean
    fun status(entry: VoicePackEntry): VoicePackStatus
    fun preflight(entry: VoicePackEntry): Preflight
    fun download(entry: VoicePackEntry): Boolean
    fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress>
    fun cancel(entry: VoicePackEntry)
    suspend fun delete(entry: VoicePackEntry)
    /** Download first the mirror (and the same settings as the page "Use mirror download" for App updates and voice packages shared). */
    val mirrorEnabled: StateFlow<Boolean>
    /** Change this switch; returns false if not saved. Can write files, do not call it on the main thread. */
    fun setMirrorEnabled(on: Boolean): Boolean
}

/**
 * The status and actions of the "outline speech pack" section of the settings. [recommended] is a package recommended to the current interface language (see [OnDeviceLanguage.recommended])
 * Come to the top. When the device cannot run a single package, [visible] is false and the entire section is not displayed.
 * The download only starts when the user clicks: [download] First go through [VoicePackOps.preflight], if there is not enough space, just prompt, and ask first ([prompt]) for billing based on traffic.
 * The status of the card depends on the file (not pushed): when the download progress changes, the import and deletion is completed, and [refresh] (the page returns to the foreground) is recalculated, it is counted in [io].
 */
class VoicePacksViewModel(
    private val ops: VoicePackOps,
    private val recommended: VoicePackEntry?,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val packs = ops.packs.filter(ops::runnable)
        .sortedBy { if (it.id == recommended?.id) 0 else 1 }

    val visible: Boolean get() = packs.isNotEmpty()

    private val tick = MutableStateFlow(0)

    private val _prompt = MutableStateFlow<VoicePackPrompt?>(null)
    val prompt: StateFlow<VoicePackPrompt?> = _prompt.asStateFlow()

    private val _notice = MutableStateFlow<VoicePackNotice?>(null)
    val notice: StateFlow<VoicePackNotice?> = _notice.asStateFlow()

    val cards: StateFlow<List<VoicePackCard>> =
        if (packs.isEmpty()) MutableStateFlow(emptyList())
        else combine(combine(packs.map(ops::progress)) { it.toList() }, tick) { progress, _ -> progress }
            .map { build(it) }
            .flowOn(io)
            .stateIn(scope, SharingStarted.Eagerly, build(packs.map { ops.progress(it).value }))

    private fun build(progress: List<DownloadProgress>): List<VoicePackCard> =
        packs.mapIndexed { i, entry ->
            val status = ops.status(entry)
            val p = progress[i]
            val shown = when (p.phase) {
                DownloadPhase.Downloading, DownloadPhase.Paused -> p
                // Download failed: prompts until installation, you can try again
                DownloadPhase.Failed -> p.takeIf { status != VoicePackStatus.Installed }
                DownloadPhase.Idle, DownloadPhase.Ready -> null
            }
            VoicePackCard(entry, status, shown, entry.id == recommended?.id)
        }

    /** Called when the page returns to the foreground: the file may have been deleted or installed elsewhere. */
    fun refresh() = tick.update { it + 1 }

    fun download(entry: VoicePackEntry) {
        _notice.value = null
        when (val p = ops.preflight(entry)) {
            Preflight.Ready -> start(entry)
            is Preflight.ConfirmMetered -> _prompt.value = VoicePackPrompt.Metered(entry, p.bytes)
            is Preflight.NoSpace -> _notice.value = VoicePackNotice.NoSpace(p.needed, p.free)
            Preflight.UnsupportedDevice -> _notice.value = VoicePackNotice.Unsupported
        }
    }

    fun confirmMetered() {
        val p = _prompt.value as? VoicePackPrompt.Metered ?: return
        _prompt.value = null
        start(p.entry)
    }

    fun dismissPrompt() {
        _prompt.value = null
    }

    private fun start(entry: VoicePackEntry) {
        if (!ops.download(entry)) _notice.value = VoicePackNotice.NotStarted
    }

    fun cancel(entry: VoicePackEntry) {
        ops.cancel(entry)
        refresh()
    }

    fun delete(entry: VoicePackEntry) {
        _notice.value = null
        scope.launch {
            try {
                ops.delete(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _notice.value = VoicePackNotice.DeleteFailed
            }
            refresh()
        }
    }

    /** Download the mirror first: Used when GitHub is slow or cannot be connected. */
    val mirrorEnabled: StateFlow<Boolean> get() = ops.mirrorEnabled

    fun setMirrorEnabled(on: Boolean) {
        scope.launch(io) {
            if (!ops.setMirrorEnabled(on)) _notice.value = VoicePackNotice.MirrorSaveFailed
        }
    }

    companion object {
        /** One copy in the App: the list, storage and installer are all shared among the processes; it is recommended to use the current interface language. */
        fun forApp(context: Context, scope: CoroutineScope): VoicePacksViewModel {
            val ops = AppVoicePackOps.from(context)
            val recommended = ops.catalog?.let { OnDeviceLanguage.recommended(it, AppLanguage.current(context)) }
            return VoicePacksViewModel(ops, recommended, scope)
        }
    }
}

/** App implementation of [VoicePackOps]. When the list cannot be read, there is no package (the entire section is not displayed). */
internal class AppVoicePackOps(
    val catalog: VoicePackCatalog?,
    private val store: VoicePackStore?,
    private val environment: VoiceModelEnvironment,
    private val installer: () -> VoicePackInstaller,
    private val mirrors: UpdateMirrorStore,
) : VoicePackOps {
    override val packs: List<VoicePackEntry> = catalog?.packs.orEmpty()
    override fun runnable(entry: VoicePackEntry) = environment.runsVoicePack(entry)
    override fun status(entry: VoicePackEntry) = store?.status(entry) ?: VoicePackStatus.NotInstalled
    override fun preflight(entry: VoicePackEntry) = installer().preflight(entry)
    override fun download(entry: VoicePackEntry) = installer().download(entry)
    override fun progress(entry: VoicePackEntry) = installer().progress(entry)
    override fun cancel(entry: VoicePackEntry) = installer().cancel(entry)
    override suspend fun delete(entry: VoicePackEntry) = installer().delete(entry)
    override val mirrorEnabled: StateFlow<Boolean> get() = mirrors.enabled
    override fun setMirrorEnabled(on: Boolean) = mirrors.setEnabled(on) == null

    companion object {
        fun from(context: Context): AppVoicePackOps {
            val env = VoiceModelEnvironment.get(context)
            val mirrors = (context.applicationContext as UltronProApp).updateMirrors.also { it.ensureLoaded() }
            return AppVoicePackOps(env.voicePackCatalogOrNull(), env.voicePacks, env, { VoicePackInstaller.get(context) }, mirrors)
        }
    }
}

/** List; null when there is no voice package environment (test) or the list cannot be read. */
internal fun VoiceModelEnvironment.voicePackCatalogOrNull(): VoicePackCatalog? = try {
    voicePackCatalog?.invoke()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** Whether this device can run [entry]: It has its engine, the engine recognizes this model family, and the processor architecture supports it. */
internal fun VoiceModelEnvironment.runsVoicePack(entry: VoicePackEntry): Boolean =
    voicePackBackends?.find(entry.backend)?.let { it.supports(entry.family) && it.abiSupported() } == true

/** The device has a runable voice pack section, the entry to the selected page and the "download offline voice pack" hint, which is displayed as it appears. */
internal fun VoiceModelEnvironment.hasRunnableVoicePacks(): Boolean =
    voicePackCatalogOrNull()?.packs?.any(::runsVoicePack) == true

/**
 * The selection list is the voice package, the file is not available (recovered from backup, deleted): the label "needs to download" is left, the choice is left, and the selection is not re-selected.
 * Only check whether the file is present (older versions also count and can still be used), not the checksum.
 */
internal fun VoiceModelEnvironment.voicePackNeedsDownload(ref: VoiceModelRef): Boolean {
    if (!OnDeviceCatalog.isOnDevice(ref)) return false
    val store = voicePacks ?: return false
    val entry = voicePackCatalogOrNull()?.entry(ref.modelId) ?: return true
    return store.installedAny(entry) == null
}
