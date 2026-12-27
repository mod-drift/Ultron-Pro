package com.wangzan101.ultronpro.about

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.core.net.NetProxy
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Manually check the results of this update; Automatic check does not change it (does not disturb if it fails). */
enum class CheckStatus { Idle, Checking, Done, Failed }

/**
 * Check the status of the update. [latest] is the most recently found version (for update history), [update] is the newer version (only with it does the red dot).
 * [manualRounds] Each time a manual check is completed, add one; the page will then display prompts like "Already latest" or "Not connectable."
 */
data class UpdateState(
    val latest: ReleaseInfo? = null,
    val update: ReleaseInfo? = null,
    val status: CheckStatus = CheckStatus.Idle,
    val manualRounds: Int = 0,
) {
    val hasUpdate: Boolean get() = update != null
}

/**
 * Every time I open the app, it automatically checks again, only blocking the incoming ones: if the last automatic check doesn't reach [MIN_GAP_MS] (switch back and forth, rotate the screen), don't check again.
 * The last time was even later than now (after changing the system time), it also counts as expiration.
 */
object UpdateSchedule {
    const val MIN_GAP_MS = 2 * 60 * 1000L

    fun due(lastAttempt: Long?, now: Long): Boolean = lastAttempt == null || now - lastAttempt >= MIN_GAP_MS || now < lastAttempt
}

/**
 * Checking updates, no own server: directly connected to GitHub publishing page interface, and when enabling the image, also asking users for the image in order;
 * Unable to connect, restricted traffic, or incomprehensible read—all count as missing this time. If the mirror does not support the API, return to the publishing page to retrieve tags and attachment information.
 * The version found and the last automatic check time are [file], and the red dot remains after the app is reopened; After installing the new version, the current version is no longer outdated, and the red dot naturally disappears.
 * Here, only the version is checked; User active download and installation are handled by [ApkUpdater].
 */
// ULTRON-PRO releases are checked from this repository; ULTRON-PRO namespace references remain unchanged.
class UpdateChecker(
    private val file: File,
    private val currentVersion: String,
    private val client: OkHttpClient = defaultClient(),
    private val releaseApi: String = UltronProLinks.LATEST_RELEASE_API,
    private val releasesUrl: String = UltronProLinks.RELEASES,
    /** Current mirror settings; Each inspection takes one sample, and if the user changes the order during the inspection, it does not affect this time. */
    private val mirrorSettings: () -> MirrorSettings = { MirrorSettings.OFF },
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Locally supported ABIs (Build.SUPPORTED_ABIS) are used to select suitable APKs for releases; Retrieve the full schema package when empty. */
    private val deviceAbis: List<String> = emptyList(),
) {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val mutex = Mutex()
    private var lastAttempt: Long? = null
    private var loaded = false
    // Record the source of the current result; cross-restart cannot treat the mirror summary as the official summary.
    private var latestOfficial = false

    /** Every time I open the app, it checks in the background once when it expires, and if it fails, it won't make a sound. */
    fun autoCheckInBackground() = scope.launch { autoCheck() }

    /** The user clicked "Check for updates." */
    fun checkInBackground() {
        scope.launch { check(manual = true) }
    }

    /** Read the stored result (read only once), red dot does not need to wait for network connection. */
    suspend fun load() = mutex.withLock { loadLocked() }

    /**
     * When it expires, check once and check whether you actually checked this time. Before starting the search, record the time this time: the second time you entered (still not finished) saw the time just recorded,
     * I won't check again.
     */
    suspend fun autoCheck(): Boolean {
        val due = mutex.withLock {
            loadLocked()
            UpdateSchedule.due(lastAttempt, now()).also { if (it) lastAttempt = now() }
        }
        if (due) check(manual = false)
        return due
    }

    suspend fun check(manual: Boolean) {
        mutex.withLock {
            loadLocked()
            if (manual) _state.update { it.copy(status = CheckStatus.Checking) }
            var foundAny = false
            var officialFound = false
            var manualCompleted = false
            fun completeManual(status: CheckStatus) {
                if (manual && !manualCompleted) {
                    manualCompleted = true
                    _state.update { it.copy(status = status, manualRounds = it.manualRounds + 1) }
                }
            }
            try {
                fetchLatest(mirrorSettings()) { found, official ->
                    foundAny = true
                    if (official) {
                        officialFound = true
                        val previous = _state.value.latest
                        val result = if (previous != null && AppVersion.compare(found.version, previous.version) == 0) {
                            mergeRelease(previous, found, previousOfficial = latestOfficial, candidateOfficial = true)
                        } else found
                        latestOfficial = true
                        _state.update { it.withLatest(result) }
                    } else if (!officialFound) {
                        val previous = _state.value.latest
                        val comparison = previous?.let { AppVersion.compare(found.version, it.version) } ?: 1
                        if (comparison > 0) {
                            latestOfficial = false
                            _state.update { it.withLatest(found) }
                        } else if (comparison == 0 && previous != null) {
                            val result = mergeRelease(previous, found, previousOfficial = latestOfficial, candidateOfficial = false)
                            _state.update { it.withLatest(result) }
                        }
                    }
                    if (_state.value.hasUpdate) completeManual(CheckStatus.Done)
                    save()
                }
                completeManual(if (foundAny) CheckStatus.Done else CheckStatus.Failed)
            } finally {
                // When canceling a check, also clear the manual waiting state to avoid the screen constantly spinning.
                completeManual(if (foundAny) CheckStatus.Done else CheckStatus.Failed)
                save()
            }
        }
    }

    /** Query each source in parallel, and the results are processed by the same coroutine in the order they arrive. */
    private suspend fun fetchLatest(settings: MirrorSettings, onResult: (ReleaseInfo, Boolean) -> Unit) = coroutineScope {
        val sources = buildList {
            add("")
            if (settings.enabled) settings.mirrors.forEach { add(it.prefix) }
        }
        val results = Channel<Pair<ReleaseInfo?, Boolean>>(sources.size)
        sources.forEach { source ->
            launch(Dispatchers.IO) {
                val found = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                    try {
                        UpdateProbe.fetch(client, source, releaseApi, releasesUrl, deviceAbis, "ULTRON-PRO/$currentVersion")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                results.send(found to source.isEmpty())
            }
        }
        repeat(sources.size) {
            val (found, official) = results.receive()
            if (found != null) onResult(found, official)
        }
    }

    /** Missing information is completed in the same version; The validation data only belongs to its corresponding APK address. */
    private fun mergeRelease(previous: ReleaseInfo, candidate: ReleaseInfo, previousOfficial: Boolean, candidateOfficial: Boolean): ReleaseInfo {
        val clearsGuess = candidate.apkListKnown && candidate.apkUrl == null &&
            !previous.apkListKnown && previous.apkSize == null && previous.apkDigest == null
        if (previousOfficial && !candidateOfficial) {
            return if (clearsGuess) previous.copy(apkUrl = null, apkListKnown = true) else previous
        }
        val previousPreference = Releases.apkPreference(previous.apkUrl, deviceAbis)
        val candidatePreference = Releases.apkPreference(candidate.apkUrl, deviceAbis)
        fun completeness(release: ReleaseInfo) = (if (release.apkDigest != null) 2 else 0) + (if (release.apkSize != null) 1 else 0)
        val selected = when {
            candidateOfficial && !previousOfficial && candidate.apkUrl != null -> candidate
            clearsGuess -> candidate
            previous.apkListKnown && previous.apkUrl == null && !candidate.apkListKnown -> previous
            candidate.apkUrl == null -> previous
            previous.apkUrl == null -> candidate
            candidatePreference == 0 && previousPreference > 0 -> previous
            previousPreference == 0 && candidatePreference > 0 -> candidate
            completeness(candidate) != completeness(previous) -> if (completeness(candidate) > completeness(previous)) candidate else previous
            candidatePreference != previousPreference -> if (candidatePreference > previousPreference) candidate else previous
            else -> candidate
        }
        val other = if (selected === previous) candidate else previous
        val sameApk = selected.apkUrl != null && selected.apkUrl == other.apkUrl
        val trustedSelected = !candidateOfficial || previousOfficial || selected === candidate
        val trustedOther = !candidateOfficial || previousOfficial || other === candidate
        return candidate.copy(
            name = candidate.name.takeUnless { it.isBlank() || it == candidate.version } ?: previous.name,
            // Official results first: When mirroring the proxy API, cache or error instructions may be provided, overridden by the official side.
            notes = if (candidateOfficial && !previousOfficial) {
                candidate.notes.ifBlank { previous.notes }
            } else {
                previous.notes.ifBlank { candidate.notes }
            },
            date = candidate.date ?: previous.date,
            apkUrl = selected.apkUrl,
            apkListKnown = selected.apkListKnown,
            apkSize = selected.apkUrl?.let { candidate.apkSize.takeIf { candidateOfficial && candidate.apkUrl == selected.apkUrl } ?: selected.apkSize.takeIf { trustedSelected } ?: other.apkSize.takeIf { sameApk && trustedOther } },
            apkDigest = selected.apkUrl?.let { candidate.apkDigest.takeIf { candidateOfficial && candidate.apkUrl == selected.apkUrl } ?: selected.apkDigest.takeIf { trustedSelected } ?: other.apkDigest.takeIf { sameApk && trustedOther } },
        )
    }

    private fun UpdateState.withLatest(r: ReleaseInfo?): UpdateState =
        copy(latest = r, update = r?.takeIf { AppVersion.isNewer(it.version, currentVersion) })

    private fun loadLocked() {
        if (loaded) return
        loaded = true
        val o = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull() ?: return
        lastAttempt = (o["lastAttempt"] as? JsonPrimitive)?.longOrNull
        latestOfficial = (o["latestOfficial"] as? JsonPrimitive)?.content == "true"
        val latest = (o["latest"] as? JsonObject)?.let(Releases::fromJson)?.let {
            // Old records have no source and cannot be considered reliable official data for their validation data.
            if (o["latestOfficial"] == null) it.copy(apkSize = null, apkDigest = null) else it
        }
        _state.update { it.withLatest(latest) }
    }

    private fun save() {
        val o = buildJsonObject {
            lastAttempt?.let { put("lastAttempt", it) }
            _state.value.latest?.let {
                put("latest", Releases.toJson(it))
                put("latestOfficial", latestOfficial)
            }
        }
        runCatching {
            file.parentFile?.mkdirs()
            AtomicFiles.write(file, o.toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
    }

    companion object {
        /** A single source can take at most this long (the mirror may require three requests for "API → Release Page → Attachment Page"); All paths run side by side, no stacking occurs. */
        private const val PROBE_TIMEOUT_MS = 12_000L

        /** Some networks connect to GitHub sometimes fast and slow: shorting the timeout, failing to switch to a backup source. Go to Settings › Network Proxy and Update Mirror. */
        fun defaultClient(): OkHttpClient = NetProxy.shared.client(OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS))
    }
}
