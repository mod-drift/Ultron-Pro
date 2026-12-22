package com.wangzan101.ultronpro.cap.phone.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.wangzan101.ultronpro.core.device.DeviceProfile
import java.io.FileDescriptor
import java.lang.reflect.InvocationTargetException
import kotlin.math.abs

/** Cellular audio only. Control stays on the authenticated helper Binder; PCM uses anonymous pipes. */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "MissingPermission")
internal class ShellCallAudio(private val context: Context) {
    private val manager: AudioManager by lazy {
        AudioManager::class.java.getConstructor(Context::class.java).newInstance(context)
    }
    private var active: Session? = null
    private var lastOwner: IBinder? = null
    private var lastStats: Bundle? = null

    /** Looks at platform contracts and routing topology without opening an audio stream. */
    fun probe(mode: Int): Bundle {
        // The assistant is root (Shizuku) mode that did not fall to shell: no call is possible, it is marked to give App to the user, not just one sentence in English.
        if (Process.myUid() != ShellContext.SHELL_UID) {
            return Bundle().apply {
                putBoolean("ready", false)
                putBoolean("verified", false)
                putBoolean("active", false)
                putString("reason", "Call audio must run as Android shell.")
                putBoolean("needsShell", true)
            }
        }
        return try {
            require(mode in AUTO..REDIRECT) { "Unknown cellular audio mode." }
            val rx = telephonyDevice(AudioManager.GET_DEVICES_INPUTS) != null
            val tx = telephonyDevice(AudioManager.GET_DEVICES_OUTPUTS) != null
            val canMute = granted("MODIFY_AUDIO_SETTINGS")
            val directMissing = listOf("RECORD_AUDIO", "CAPTURE_AUDIO_OUTPUT", "MODIFY_PHONE_STATE")
                .filterNot(::granted)
            val direct = canMute && directMissing.isEmpty() && rx && tx
            val redirectDetail = runCatching {
                check(Build.VERSION.SDK_INT >= 33) { "PSTN redirection requires Android 13+." }
                check(granted("CALL_AUDIO_INTERCEPTION")) { "Missing CALL_AUDIO_INTERCEPTION." }
                RedirectApi() // Resolve the hidden methods without instantiating a builder or stream.
                val available = AudioManager::class.java.getMethod("isPstnCallAudioInterceptable")
                    .invoke(manager) == true
                check(available) { "Android audio policy does not expose PSTN interception." }
            }.exceptionOrNull()?.let(::describe)
            val redirect = canMute && redirectDetail == null
            val ready = candidates(mode, direct, redirect).isNotEmpty()
            Bundle().apply {
                putBoolean("ready", ready)
                putBoolean("verified", false)
                putBoolean("direct", direct)
                putBoolean("redirect", redirect)
                putBoolean("telephonyRx", rx)
                putBoolean("telephonyTx", tx)
                putInt("uid", Process.myUid())
                putInt("sdk", Build.VERSION.SDK_INT)
                putString("reason", when {
                    ready -> ""
                    !canMute -> "Missing MODIFY_AUDIO_SETTINGS."
                    // Neither is ready
                    else -> "Direct: " + (if (directMissing.isEmpty()) "telephony RX/TX unavailable" else
                        "missing ${directMissing.joinToString()}") + "; redirect: $redirectDetail"
                })
            }
        } catch (e: Exception) {
            failure(describe(e))
        }
    }

    @Synchronized
    fun open(mode: Int, owner: IBinder): Bundle {
        if (active != null) return failure("A call audio session is already open.")
        if (!owner.isBinderAlive) return failure("Call audio owner is gone.")
        val capability = probe(mode)
        if (!capability.getBoolean("ready")) return rejected(owner, capability)
        if (!inPstnCall()) return rejected(owner, failure("Cellular call audio is not active.").apply {
            // This is the only retryable rejection: no AudioRecord, AudioTrack or pipe exists yet.
            // Telecom ACTIVE can arrive before AudioManager has entered its cellular mode.
            putString("errorCode", "cellular_audio_not_ready")
        })
        val modes = candidates(mode, capability.getBoolean("direct"), capability.getBoolean("redirect"))
        val errors = ArrayList<String>(modes.size)
        for (backend in modes) {
            try {
                return start(backend, owner)
            } catch (e: Exception) {
                // Bringing the transceiving device that was actually taken when it failed
                val route = (e as? StartFailure)?.route?.let { " [$it]" }.orEmpty()
                errors.add("${if (backend == DIRECT) "Direct" else "Redirect"}: ${describe(e)}$route")
            }
            if (!owner.isBinderAlive || !inPstnCall()) break
        }
        return rejected(owner, failure(errors.joinToString("; ")))
    }

    private fun rejected(owner: IBinder, result: Bundle): Bundle {
        result.putBoolean("active", false)
        result.putBoolean("microphoneRestored", true)
        lastOwner = owner
        lastStats = Bundle(result)
        return result
    }

    private fun start(backend: Int, owner: IBinder): Bundle {
        var record: AudioRecord? = null
        var track: AudioTrack? = null
        var fromCall: Array<ParcelFileDescriptor>? = null
        var toCall: Array<ParcelFileDescriptor>? = null
        var session: Session? = null
        try {
            // A specification, built once for the opening scene, and used for the suspended animation reconstruction; the tracks that come out are all confirmed to be playing.
            val trackFactory: () -> AudioTrack = {
                val built = if (backend == DIRECT) {
                    trackBuilder(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build().also { t ->
                        val tx = checkNotNull(telephonyDevice(AudioManager.GET_DEVICES_OUTPUTS)) {
                            "Telephony uplink device is no longer available."
                        }
                        check(t.setPreferredDevice(tx)) { "Telephony uplink routing was rejected." }
                    }
                } else {
                    RedirectApi().track(::trackBuilder)
                }
                check(built.state == AudioTrack.STATE_INITIALIZED) { "Uplink audio could not be initialized." }
                built.play()
                check(built.playState == AudioTrack.PLAYSTATE_PLAYING) { "Uplink did not start." }
                built
            }
            // The same specification for downlink recording: it is built once at the beginning, and is also used for reconstruction when the recording only receives line noise (see checkCaptureHealth); the recording is not started at all.
            val recordFactory: () -> AudioRecord = {
                val built = if (backend == DIRECT) {
                    recordBuilder().setAudioSource(MediaRecorder.AudioSource.VOICE_DOWNLINK).build()
                } else {
                    // Explicitly attribute the builders to shell. The framework convenience
                    // helpers create context-free builders, whose attribution depends on bootstrap.
                    RedirectApi().record(recordBuilder())
                }
                try {
                    check(built.state == AudioRecord.STATE_INITIALIZED) { "Downlink audio could not be initialized." }
                    check(built.audioSource == MediaRecorder.AudioSource.VOICE_DOWNLINK) {
                        "The recorder is not using the cellular downlink source."
                    }
                } catch (e: Exception) {
                    runCatching { built.release() }
                    throw e
                }
                built
            }
            record = recordFactory()
            track = trackFactory()
            fromCall = ParcelFileDescriptor.createPipe()
            toCall = ParcelFileDescriptor.createPipe()
            nonBlocking(fromCall[1].fileDescriptor)
            nonBlocking(toCall[0].fileDescriptor)
            val created = Session(owner, backend, record, recordFactory, track, trackFactory, fromCall[1], toCall[0])
            session = created
            owner.linkToDeath(created.death, 0)
            check(inPstnCall() && owner.isBinderAlive) { "Cellular call or its owner ended." }
            created.requireCallMicrophoneMute()
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Downlink did not start." }
            created.establishRoute()
            active = created
            lastOwner = null
            lastStats = null
            created.launch()
            // In a remote Binder call, the Stub serializes this Bundle; Bundle does not
            // transfer PFD ownership on its own. Close these server copies after parceling.
            return Bundle().apply {
                putBoolean("ready", true)
                putBoolean("verified", false)
                putString("reason", "")
                putInt("mode", backend)
                putInt("captureRate", CAPTURE_RATE)
                putInt("playRate", PLAY_RATE)
                putParcelable("downlink", fromCall[0])
                putParcelable("uplink", toCall[1])
            }
        } catch (e: Exception) {
            if (active === session) active = null
            // Write down the actual route before release; no routedDevice is read after release
            val route = session?.route() ?: routeSummary(record, track)
            if (session != null) {
                session.release()
                lastOwner = owner
                lastStats = session.snapshot(false, describe(e))
            } else {
                runCatching { record?.release() }
                runCatching { track?.release() }
            }
            fromCall?.forEach { runCatching { it.close() } }
            toCall?.forEach { runCatching { it.close() } }
            throw StartFailure(describe(e), route, e)
        }
    }

    private class StartFailure(message: String, val route: String, cause: Throwable) : Exception(message, cause)

    /** The device and stream sampling rate that the radio (rx)/pronunciation (tx) is actually routed to; when tx fails to reach the phone uplink, the sampling rate supported by the phone uplink device in the system is attached. */
    private fun routeSummary(record: AudioRecord?, track: AudioTrack?): String = runCatching {
        val rx = record?.routedDevice
        val tx = track?.routedDevice
        val pstnTx = if (tx?.type == AudioDeviceInfo.TYPE_TELEPHONY) "" else
            telephonyDevice(AudioManager.GET_DEVICES_OUTPUTS).let { ", telephony tx " + routeDevice(it?.type, it?.productName, it?.sampleRates) }
        "rx " + routeDevice(rx?.type, rx?.productName, rx?.sampleRates) + " stream ${record?.sampleRate ?: -1}Hz, " +
            "tx " + routeDevice(tx?.type, tx?.productName, tx?.sampleRates) + " stream ${track?.sampleRate ?: -1}Hz" + pstnTx
    }.getOrElse { "route unreadable (${it.javaClass.simpleName})" }

    @Synchronized
    fun stop(owner: IBinder, reason: String = "Stopped.") {
        active?.takeIf { it.owner == owner }?.let { finish(it, reason) }
    }

    @Synchronized
    fun stopAll() {
        active?.let { finish(it, "Helper released.") }
    }

    @Synchronized
    fun flush(owner: IBinder): Boolean {
        val session = active?.takeIf { it.owner == owner } ?: return false
        return try {
            session.flush()
            true
        } catch (e: Exception) {
            finish(session, "Uplink flush failed: ${describe(e)}")
            false
        }
    }

    @Synchronized
    fun stats(owner: IBinder): Bundle {
        return active?.takeIf { it.owner == owner }?.snapshot(true, "")
            ?: if (lastOwner == owner) Bundle(lastStats!!) else failure("No call audio session for this owner.")
    }

    @Synchronized
    private fun finish(session: Session, reason: String) {
        if (active !== session) return
        session.release()
        lastOwner = session.owner
        lastStats = session.snapshot(false, reason)
        active = null
    }

    // Retain only scalar observations; the recording configuration may disappear after stop.
    private data class RecordingDiagnostics(
        val silenced: Boolean,
        val source: Int,
        val clientRate: Int,
        val clientChannels: Int,
        val clientEncoding: Int,
        val deviceRate: Int,
        val deviceChannels: Int,
        val deviceEncoding: Int,
    )

    /** Counts only intervals corroborated by fresh, consecutive framework observations. */
    internal class CaptureSilenceDiagnostics {
        var maxMs = 0L
            private set
        private var firstSilencedAtMs = -1L
        private var lastSilencedAtMs = -1L

        fun observe(silenced: Boolean?, atMs: Long): Boolean {
            if (silenced != true) {
                firstSilencedAtMs = -1L
                lastSilencedAtMs = -1L
                return false
            }
            if (lastSilencedAtMs < 0L || atMs - lastSilencedAtMs !in 0L..MAX_CAPTURE_SILENCE_POLL_GAP_MS) {
                firstSilencedAtMs = atMs
            }
            lastSilencedAtMs = atMs
            val spanMs = atMs - firstSilencedAtMs
            maxMs = maxOf(maxMs, spanMs)
            return spanMs >= MAX_CAPTURE_SILENCED_MS
        }
    }

    /** Scalar uplink observations only. Session serializes access under its I/O lock. */
    internal class PlaybackDiagnostics {
        var writeZeroCount = 0L
            private set
        var playbackHeadFrames = -1L
            private set
        var playbackEpoch = 0L
            private set
        var playbackEpochDataBytes = 0L
            private set
        var playbackPrimeFrames = 0L
            private set
        var flushMaxMs = 0L
            private set
        var rebuildCount = 0L
            private set
        var rebuildDroppedBytes = 0L
            private set
        private var zeroSinceMs = -1L
        private var completedZeroMaxMs = 0L
        private var lastWriteMs = -1L
        private var stoppedAtMs = -1L
        private var lastHeadFrames = -1L
        private var lastHeadAdvanceMs = -1L

        fun recordWrite(bytes: Int, atMs: Long) {
            if (bytes == 0) {
                writeZeroCount++
                if (zeroSinceMs < 0L) zeroSinceMs = atMs
            } else if (bytes > 0) {
                endZeroStreak(atMs)
                lastWriteMs = atMs
                playbackEpochDataBytes += bytes.toLong()
            }
        }

        fun endZeroStreak(atMs: Long) {
            completedZeroMaxMs = zeroMaxMs(atMs)
            zeroSinceMs = -1L
        }

        fun zeroMaxMs(nowMs: Long): Long = maxOf(completedZeroMaxMs, currentZeroStreakMs(nowMs))

        fun zeroStreakMs(nowMs: Long): Long = currentZeroStreakMs(nowMs)

        fun pendingWriteStalled(nowMs: Long): Boolean =
            stoppedAtMs < 0L && currentZeroStreakMs(nowMs) >= MAX_UPLINK_WRITE_STALL_MS

        fun lastWriteAgeMs(nowMs: Long): Long = if (lastWriteMs < 0L) -1L else observationTime(nowMs) - lastWriteMs

        fun recordPlaybackHead(rawFrames: Int, atMs: Long) {
            val frames = rawFrames.toLong() and 0xffff_ffffL
            if (frames != lastHeadFrames) lastHeadAdvanceMs = atMs
            lastHeadFrames = frames
            playbackHeadFrames = frames
        }

        /**
         * The playhead is frozen ([HEAD_STALL_MS] is not moved) and there is still something to play (data has just been written, or there is still something in the track that has not been played):
         * track is dead (shambles die), and writing will only make the backlog so big that it can be rebuilt.
         */
        fun headStalled(nowMs: Long): Boolean =
            playbackHeadFrames >= 0L && lastHeadAdvanceMs >= 0L && nowMs - lastHeadAdvanceMs >= HEAD_STALL_MS &&
                (nowMs - lastWriteMs <= HEAD_FLOW_MS || trackQueuedFrames() > 0L)

        /** The track contains the number of unplayed frames (this epoch data + pilot silence − playhead); the unknown head is -1. */
        fun trackQueuedFrames(): Long =
            if (playbackHeadFrames < 0L) -1L
            else (playbackEpochDataBytes / 2L + playbackPrimeFrames - playbackHeadFrames).coerceAtLeast(0L)

        fun resetPlaybackHead() {
            playbackHeadFrames = -1L
            lastHeadFrames = -1L
            lastHeadAdvanceMs = -1L
        }

        fun recordTrackFlush() {
            playbackEpoch++
            playbackEpochDataBytes = 0L
            playbackPrimeFrames = 0L
            resetPlaybackHead()
        }

        fun recordPrime(bytes: Int) { playbackPrimeFrames += bytes.toLong() / 2L }

        fun recordFlush(durationMs: Long) { flushMaxMs = maxOf(flushMaxMs, durationMs) }

        fun recordRebuild(droppedBytes: Long) {
            rebuildCount++
            rebuildDroppedBytes += droppedBytes
        }

        fun stop(atMs: Long) {
            endZeroStreak(atMs)
            stoppedAtMs = atMs
        }

        private fun observationTime(nowMs: Long) = stoppedAtMs.takeIf { it >= 0L } ?: nowMs

        private fun currentZeroStreakMs(nowMs: Long): Long = if (zeroSinceMs < 0L) 0L
            else observationTime(nowMs) - zeroSinceMs
    }

    /**
     * Throttling of playback reconstruction: A track that is suspended in suspended animation will probably come back after a single reconstruction, but a really bad reconstruction will not be able to save it.
     * Maximum [maxInWindow] times in the window [windowMs], and at least [minIntervalMs] between two consecutive times; give up and return to the system.
     */
    internal class PlaybackRebuildPolicy(
        private val maxInWindow: Int = 3,
        private val windowMs: Long = 15_000,
        private val minIntervalMs: Long = 1_000,
    ) {
        private var lastRebuildAtMs = -1L
        private val recent = ArrayDeque<Long>()

        /** Too close to the last reconstruction: don’t move this time (waiting for the next evaluation point), it is not considered a failure. */
        @Synchronized fun throttled(nowMs: Long): Boolean =
            lastRebuildAtMs >= 0L && nowMs - lastRebuildAtMs < minIntervalMs

        /** Remember to rebuild once; return false when the number of times in the window is exhausted (really bad, return to the system). */
        @Synchronized fun allow(nowMs: Long): Boolean {
            while (recent.isNotEmpty() && nowMs - recent.first() > windowMs) recent.removeFirst()
            if (recent.size >= maxInWindow) return false
            recent.addLast(nowMs)
            lastRebuildAtMs = nowMs
            return true
        }
    }

    /**
     * Downstream recording is alive or not. On some models (seen on Huawei and Honor), the VOICE_DOWNLINK recording only produces line noise (peak value: a few LSBs) after it is connected.
     * They can't record anything. Just re-enact the recording. After the recording, there's no noise in [firstDeadMs] and then there's no noise in [deadMs]
     * (The other party’s speech, breathing, and ULTRON-PRO’s own echo will be higher than it) Rebuild, up to [maxRebuilds] times per pass;
     * When the line is already quiet, reconstruction only takes tens of milliseconds and nothing is lost. Session is called serially on the I/O lock.
     */
    internal class CaptureLivenessPolicy(
        private val loudPeak: Int = CAPTURE_LOUD_PEAK,
        private val deadMs: Long = CAPTURE_DEAD_MS,
        private val maxRebuilds: Int = MAX_CAPTURE_REBUILDS,
        private val firstDeadMs: Long = CAPTURE_FIRST_DEAD_MS,
    ) {
        var rebuilds = 0
            private set
        /** The loudest sound since the last time there was sound (or reconstruction), that is, the peak of the line noise floor. */
        var quietPeak = 0
            private set
        private var quietSinceMs = -1L
        private var awaitingAlive = false

        /** Remember the peak value of a frame; return true (only once) when hearing a sound higher than the noise floor for the first time after reconstruction. */
        fun observe(peak: Int, atMs: Long): Boolean {
            if (quietSinceMs < 0L) quietSinceMs = atMs
            if (peak < loudPeak) {
                quietPeak = maxOf(quietPeak, peak)
                return false
            }
            quietSinceMs = atMs
            quietPeak = 0
            val first = awaitingAlive
            awaitingAlive = false
            return first
        }

        fun quietMs(nowMs: Long): Long = if (quietSinceMs < 0L) 0L else (nowMs - quietSinceMs).coerceAtLeast(0L)

        /** This is re-established: one time to count. The number is used to keep false, which is used as usual. */
        fun shouldRebuild(nowMs: Long): Boolean {
            val window = if (rebuilds == 0) firstDeadMs else deadMs
            if (rebuilds >= maxRebuilds || quietSinceMs < 0L || nowMs - quietSinceMs < window) return false
            rebuilds++
            quietSinceMs = nowMs
            quietPeak = 0
            awaitingAlive = true
            return true
        }
    }

    internal enum class UplinkFlushStage { NONE, DRAIN, PAUSE, FLUSH, PLAY, PRIME, DONE }

    private inner class Session(
        val owner: IBinder,
        private val backend: Int,
        private var record: AudioRecord,
        /** To reconstruct the downstream recording: Create a new recording according to the same specifications as the opening, which has not yet started recording. */
        private val recordFactory: () -> AudioRecord,
        private var track: AudioTrack,
        /** To rebuild a suspended animation track, use: Create a new track that has started playing according to the same specifications as the opening. */
        private val trackFactory: () -> AudioTrack,
        private val down: ParcelFileDescriptor,
        private val up: ParcelFileDescriptor,
    ) {
        private val io = Any()
        private val playbackDiagnostics = PlaybackDiagnostics()
        private val rebuildPolicy = PlaybackRebuildPolicy()
        private val captureSilence = CaptureSilenceDiagnostics()
        private val captureLiveness = CaptureLivenessPolicy()
        private var closed = false
        private var downBytes = 0L
        private var upBytes = 0L
        private var downPeak = 0
        private var rxDevice = -1
        private var txDevice = -1
        private var recordingDiagnostics: RecordingDiagnostics? = null
        private var clientSilencedEver = false
        private var downSize = 0
        private var downOffset = 0
        private var upSize = 0
        private var upOffset = 0
        private var downStalledSince = 0L
        private var routeMissingSince = 0L
        private var flushStage = UplinkFlushStage.NONE
        private val downBuffer = ByteArray(CAPTURE_RATE / 50 * 2)
        private val upBuffer = ByteArray(PLAY_RATE / 50 * 2)
        private val checkUp = StructPollfd().apply { fd = up.fileDescriptor }
        private val checkDown = StructPollfd().apply { fd = down.fileDescriptor }
        private val descriptors = arrayOf(checkUp, checkDown)
        val death = IBinder.DeathRecipient { finish(this, "Call audio owner died.") }

        /** The current actual route, plus the collection device format reported by the system (if it has been obtained). */
        fun route(): String = routeSummary(record, track) + (recordingDiagnostics?.let {
            ", capture device ${it.deviceRate}Hz/${it.deviceChannels}ch"
        } ?: "")

        /** The mobile phone microphone is still muted as required; muting will not mute the model that mutes the injection uplink together, and will not be checked (see VendorFamily.callMuteSilencesInjectedUplink). */
        private fun handsetMicMuteHeld(): Boolean = !MUTE_SILENCES_UPLINK || manager.isMicrophoneMute

        fun requireCallMicrophoneMute() {
            // Telecom owns this state. AudioManager writes race its authoritative state,
            // and could re-mute after the user has explicitly taken control.
            check(handsetMicMuteHeld()) { "Telecom has not muted the handset microphone." }
        }

        fun establishRoute() {
            // AudioFlinger may not activate the output until the start threshold has data.
            // Only silence is allowed to leave the track until the route has been inspected.
            awaitStartupRoute(backend, SystemClock::elapsedRealtime, SystemClock::sleep,
                ensureActive = {
                    check(!closed && owner.isBinderAlive && inPstnCall()) { "Cellular call or its owner ended." }
                    requireCallMicrophoneMute()
                },
                sampleRoutes = {
                    updateRoutes(checkDevices = false)
                    rxDevice to txDevice
                },
                primeSilence = { startupGuard -> primePlayback(startupGuard) },
            )
        }

        private fun primePlayback(startupGuard: (() -> Unit)? = null) {
            val initialFrames = if (Build.VERSION.SDK_INT >= 31) {
                track.setStartThresholdInFrames(minOf(PLAY_RATE / 50, track.bufferSizeInFrames).coerceAtLeast(1))
            } else track.bufferSizeInFrames
            val silence = ByteArray(initialFrames.coerceIn(1, PLAY_RATE / 4) * 2)
            val accepted = writePlaybackPrime(silence.size,
                nowMs = SystemClock::elapsedRealtime,
                awaitRetry = { SystemClock.sleep(it) },
                ensureActive = {
                    if (startupGuard != null) startupGuard() else {
                        check(!closed && owner.isBinderAlive && inPstnCall()) { "Cellular call or its owner ended." }
                        check(handsetMicMuteHeld()) { "Handset microphone was unmuted." }
                        updateRoutes()
                    }
                },
                write = { offset, size -> track.write(silence, offset, size, AudioTrack.WRITE_NON_BLOCKING) },
            )
            playbackDiagnostics.recordPrime(accepted)
        }

        private fun updateRoutes(checkDevices: Boolean = true) {
            rxDevice = record.routedDevice?.type ?: -1
            txDevice = track.routedDevice?.type ?: -1
            val observation = try {
                record.activeRecordingConfiguration?.let { config ->
                    val client = config.clientFormat
                    val device = config.format
                    RecordingDiagnostics(
                        config.isClientSilenced,
                        config.clientAudioSource,
                        client.sampleRate,
                        client.channelCount,
                        client.encoding,
                        device.sampleRate,
                        device.channelCount,
                        device.encoding,
                    )
                }
            } catch (_: Exception) {
                null
            }
            // Retain the last known diagnostic, but never let it extend the live guard.
            if (observation != null) {
                recordingDiagnostics = observation
                clientSilencedEver = clientSilencedEver || observation.silenced
            }
            val captureSilenced = captureSilence.observe(observation?.silenced, SystemClock.elapsedRealtime())
            if (checkDevices) requireTelephonyRoutes(rxDevice, txDevice)
            check(!captureSilenced) { "Android silenced the cellular audio capture." }
        }

        fun launch() {
            Thread({
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                var reason = "Cellular audio ended."
                var checkedAt = 0L
                try {
                    while (true) {
                        val now = SystemClock.elapsedRealtime()
                        val result = synchronized(io) {
                            if (closed) return@Thread
                            if (now - checkedAt >= DEVICE_CHECK_MS) {
                                check(inPstnCall()) { "Cellular audio mode ended." }
                                check(handsetMicMuteHeld()) { "Handset microphone was unmuted." }
                                updateRoutes()
                                checkPlaybackHealth(now)
                                checkCaptureHealth(now)
                                checkedAt = now
                            }
                            pump(now)
                        }
                        if (!result) SystemClock.sleep(5)
                    }
                } catch (e: Exception) {
                    reason = describe(e)
                } finally {
                    finish(this, reason)
                }
            }, "ultronpro-cellular-pcm").apply { isDaemon = true }.start()
        }

        private fun pump(now: Long): Boolean {
            // Report hangup on either end even while the model sends no audio.
            Os.poll(descriptors, 0)
            check(descriptors.none { (it.revents.toInt() and PIPE_CLOSED) != 0 }) { "Call PCM pipe closed." }
            var progressed = false
            if (downOffset == downSize) {
                val count = record.read(downBuffer, 0, downBuffer.size, AudioRecord.READ_NON_BLOCKING)
                check(count >= 0) { "Downlink read failed ($count)." }
                if (count > 0) {
                    val peak = pcmPeak(downBuffer, count)
                    downPeak = maxOf(downPeak, peak)
                    captureLiveness.observe(peak, now)
                    downOffset = 0
                    downSize = count
                }
            }
            if (downOffset < downSize) {
                val count = noWouldBlock {
                    Os.write(down.fileDescriptor, downBuffer, downOffset, downSize - downOffset)
                }
                downBytes += count
                downOffset += count
                progressed = count > 0
                if (progressed) downStalledSince = 0L
                else if (downStalledSince == 0L) downStalledSince = now
                else check(now - downStalledSince < MAX_CAPTURE_STALL_MS) { "Downlink consumer stopped draining audio." }
            }

            // Preferred-device success is not evidence of routing. The direct path must
            // never send non-silence while the actual sink is unknown or a handset speaker.
            if (!playbackRouteReady()) {
                playbackDiagnostics.endZeroStreak(now)
                if (routeMissingSince == 0L) routeMissingSince = now
                check(txDevice < 0 && now - routeMissingSince < ROUTE_TIMEOUT_MS) {
                    "Uplink did not route to the telephony device (actual type $txDevice)."
                }
                return progressed
            }
            routeMissingSince = 0L
            if (upSize - upOffset < 2) {
                val tail = upSize - upOffset
                if (tail == 1) upBuffer[0] = upBuffer[upOffset]
                upOffset = 0
                upSize = tail + noWouldBlock { Os.read(up.fileDescriptor, upBuffer, tail, upBuffer.size - tail) }
            }
            val sampleBytes = (upSize - upOffset) and -2
            if (sampleBytes > 0) {
                val count = track.write(upBuffer, upOffset, sampleBytes, AudioTrack.WRITE_NON_BLOCKING)
                check(count >= 0) { "Uplink write failed ($count)." }
                val writtenAt = SystemClock.elapsedRealtime()
                playbackDiagnostics.recordWrite(count, writtenAt)
                // A non-blocking write can keep returning zero while the capture path still
                // progresses. Fail only with PCM waiting on this session's current route.
                check(!playbackDiagnostics.pendingWriteStalled(writtenAt)) { "Uplink playback stopped accepting audio." }
                upOffset += count
                upBytes += count
                progressed = progressed || count > 0
            }
            return progressed
        }

        fun flush() {
            val started = SystemClock.elapsedRealtime()
            synchronized(io) {
                check(!closed)
                playbackDiagnostics.endZeroStreak(SystemClock.elapsedRealtime())
                try {
                    flushStage = UplinkFlushStage.DRAIN
                    // Remove bytes already waiting in the kernel as well as AudioTrack's queue.
                    // The app invalidates its corresponding model generation before invoking this.
                    upOffset = 0
                    upSize = 0
                    val scratch = ByteArray(4096)
                    var drained = 0
                    do {
                        val n = noWouldBlock { Os.read(up.fileDescriptor, scratch, 0, scratch.size) }
                        drained += n
                        check(drained <= MAX_FLUSH_BYTES) { "Uplink writer kept sending during the interruption." }
                    } while (n > 0)
                    flushStage = UplinkFlushStage.PAUSE
                    track.pause()
                    flushStage = UplinkFlushStage.FLUSH
                    track.flush()
                    playbackDiagnostics.recordTrackFlush()
                    txDevice = -1
                    flushStage = UplinkFlushStage.PLAY
                    track.play()
                    flushStage = UplinkFlushStage.PRIME
                    try {
                        primePlayback()
                    } catch (e: Exception) {
                        // Playbacks are not available after brushing: they are rebuilt as fake deaths, and the number of reconstructions is always limited by rebuildPolicy, and the system is returned to them after all
                        val now = SystemClock.elapsedRealtime()
                        if (!rebuildPolicy.allow(now)) throw e
                        rebuildPlayback(now)
                    }
                    flushStage = UplinkFlushStage.DONE
                } finally {
                    playbackDiagnostics.recordFlush(SystemClock.elapsedRealtime() - started)
                }
            }
        }

        private fun playbackRouteReady(): Boolean = backend == REDIRECT || txDevice == AudioDeviceInfo.TYPE_TELEPHONY

        private fun samplePlaybackHead(atMs: Long = SystemClock.elapsedRealtime()): Boolean = try {
            playbackDiagnostics.recordPlaybackHead(track.playbackHeadPosition, atMs)
            true
        } catch (_: Exception) {
            // Vendor tracks may not expose a head position. Keep the last good value but mark it stale.
            false
        }

        /**
         * The track is rebuilt when it is suspended (the playhead does not move or the writing continues to be zero), instead of waiting for 1.5s to return to the system:
         * Throw away the old audio accumulated in the tube (bounded) and continue broadcasting from a place close to the scene. The accumulated audio will no longer be compounded.
         * The redevelopment was not able to (and the number of times exhausted) return the system by "no progress in the uplink."
         */
        private fun checkPlaybackHealth(now: Long) {
            samplePlaybackHead(now)
            val dead = playbackDiagnostics.headStalled(now) ||
                playbackDiagnostics.trackQueuedFrames() > MAX_TRACK_QUEUE_FRAMES ||
                playbackDiagnostics.zeroStreakMs(now) >= ZERO_REBUILD_MS && upSize > upOffset
            if (!dead || rebuildPolicy.throttled(now)) return
            check(rebuildPolicy.allow(now)) { "Uplink playback stopped accepting audio." }
            rebuildPlayback(now)
        }

        /** Rebuild the downlink recording when it only receives line noise (see [CaptureLivenessPolicy]); if it cannot be started after reconstruction, it will be thrown back to the system as usual. */
        private fun checkCaptureHealth(now: Long) {
            if (!captureLiveness.shouldRebuild(now)) return
            runCatching { record.stop() }
            runCatching { record.release() }
            downOffset = 0
            downSize = 0
            record = recordFactory()
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Downlink did not restart." }
            rxDevice = record.routedDevice?.type ?: -1
        }

        private fun rebuildPlayback(now: Long) {
            playbackDiagnostics.endZeroStreak(now)
            runCatching { track.stop() }
            runCatching { track.flush() }
            runCatching { track.release() }
            upOffset = 0
            upSize = 0
            val scratch = ByteArray(4096)
            var dropped = 0L
            while (dropped < MAX_REBUILD_DROP_BYTES) {
                val n = noWouldBlock { Os.read(up.fileDescriptor, scratch, 0, scratch.size) }
                if (n <= 0) break
                dropped += n
            }
            track = trackFactory()
            playbackDiagnostics.recordTrackFlush()
            txDevice = -1
            primePlayback()
            playbackDiagnostics.recordRebuild(dropped)
            updateRoutes()
        }

        fun snapshot(alive: Boolean, reason: String): Bundle = synchronized(io) {
            val playbackActive = alive && !closed
            val headFresh = playbackActive && samplePlaybackHead()
            val now = SystemClock.elapsedRealtime()
            Bundle().apply {
                putBoolean("active", alive)
                putBoolean("verified", false)
                putString("reason", reason)
                putInt("mode", backend)
                putLong("downBytes", downBytes)
                putLong("upBytes", upBytes)
                putLong("upWriteZeroCount", playbackDiagnostics.writeZeroCount)
                putLong("upWriteZeroMaxMs", playbackDiagnostics.zeroMaxMs(now))
                putLong("upLastWriteAgeMs", playbackDiagnostics.lastWriteAgeMs(now))
                putLong("upPlaybackHeadFrames", playbackDiagnostics.playbackHeadFrames)
                putLong("upPlaybackEpoch", playbackDiagnostics.playbackEpoch)
                putLong("upPlaybackEpochDataBytes", playbackDiagnostics.playbackEpochDataBytes)
                putLong("upPlaybackPrimeFrames", playbackDiagnostics.playbackPrimeFrames)
                putBoolean("upPlaybackHeadFresh", headFresh)
                putBoolean("upPlaybackRouteReady", playbackActive && playbackRouteReady())
                putLong("upFlushMaxMs", playbackDiagnostics.flushMaxMs)
                putString("upFlushStage", flushStage.name)
                putLong("upPlaybackRebuilds", playbackDiagnostics.rebuildCount)
                putLong("upRebuildDroppedBytes", playbackDiagnostics.rebuildDroppedBytes)
                putInt("downPeak", downPeak)
                putInt("captureRebuilds", captureLiveness.rebuilds)
                putLong("captureQuietMs", captureLiveness.quietMs(now))
                putInt("captureNoisePeak", captureLiveness.quietPeak)
                putInt("rxDevice", rxDevice)
                putInt("txDevice", txDevice)
                val config = recordingDiagnostics
                putBoolean("clientSilencedKnown", config != null)
                putBoolean("clientSilenced", config?.silenced == true)
                putBoolean("clientSilencedEver", clientSilencedEver)
                putLong("clientSilencedMaxMs", captureSilence.maxMs)
                putInt("clientSource", config?.source ?: -1)
                putInt("clientRate", config?.clientRate?.takeIf { it > 0 } ?: -1)
                putInt("clientChannels", config?.clientChannels?.takeIf { it > 0 } ?: -1)
                putInt("clientEncoding", config?.clientEncoding?.takeIf { it > 0 } ?: -1)
                putInt("deviceRate", config?.deviceRate?.takeIf { it > 0 } ?: -1)
                putInt("deviceChannels", config?.deviceChannels?.takeIf { it > 0 } ?: -1)
                putInt("deviceEncoding", config?.deviceEncoding?.takeIf { it > 0 } ?: -1)
                // This helper never changes the microphone. The runtime separately releases
                // and verifies its Telecom mute lease after the audio streams are closed.
                putBoolean("microphoneRestored", !alive)
            }
        }

        fun release() = synchronized(io) {
            if (closed) return@synchronized
            playbackDiagnostics.stop(SystemClock.elapsedRealtime())
            samplePlaybackHead()
            closed = true
            runCatching { owner.unlinkToDeath(death, 0) }
            runCatching { down.close() }
            runCatching { up.close() }
            runCatching { track.pause() }
            // Teardown never opens another playback epoch. Keep final diagnostics readable.
            runCatching { track.flush() }
            runCatching { track.release() }
            runCatching { record.stop() }
            runCatching { record.release() }
        }
    }

    private fun telephonyDevice(direction: Int): AudioDeviceInfo? =
        manager.getDevices(direction).firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY }

    private fun inPstnCall() = manager.mode == AudioManager.MODE_IN_CALL

    private fun granted(name: String) =
        context.checkSelfPermission("android.permission.$name") == PackageManager.PERMISSION_GRANTED

    private fun recordBuilder() = AudioRecord.Builder().apply {
        if (Build.VERSION.SDK_INT >= 31) setContext(context)
        setAudioFormat(format(CAPTURE_RATE, AudioFormat.CHANNEL_IN_MONO))
        val minimum = AudioRecord.getMinBufferSize(CAPTURE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "16 kHz downlink PCM format is unavailable." }
        setBufferSizeInBytes(maxOf(minimum, CAPTURE_RATE / 10 * 2))
    }

    private fun trackBuilder(attributes: AudioAttributes) = AudioTrack.Builder().apply {
        if (Build.VERSION.SDK_INT >= 34) setContext(context)
        setAudioAttributes(attributes)
        setAudioFormat(format(PLAY_RATE, AudioFormat.CHANNEL_OUT_MONO))
        setTransferMode(AudioTrack.MODE_STREAM)
        val minimum = AudioTrack.getMinBufferSize(PLAY_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "24 kHz uplink PCM format is unavailable." }
        setBufferSizeInBytes(maxOf(minimum, PLAY_RATE / 20 * 2))
    }

    /** System APIs as declared by AOSP; unlike ordinary voice playback these tag the PSTN path. */
    private class RedirectApi {
        private val integer = Int::class.javaPrimitiveType!!
        private val pstn = AudioManager::class.java.getField("CALL_REDIRECT_PSTN").getInt(null)
        private val usage = AudioAttributes::class.java.getField("USAGE_CALL_ASSISTANT").getInt(null)
        private val systemUsage = AudioAttributes.Builder::class.java.getMethod("setSystemUsage", integer)
        private val capturePreset = AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", integer)
        private val recordAttributes = AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java)
        private val recordMode = AudioRecord.Builder::class.java.getMethod("setCallRedirectionMode", integer)
        private val trackMode = AudioTrack.Builder::class.java.getMethod("setCallRedirectionMode", integer)

        fun record(builder: AudioRecord.Builder): AudioRecord {
            val attr = AudioAttributes.Builder()
            capturePreset.invoke(attr, MediaRecorder.AudioSource.VOICE_DOWNLINK)
            recordAttributes.invoke(builder, attr.build())
            recordMode.invoke(builder, pstn)
            return builder.build()
        }

        fun track(builder: (AudioAttributes) -> AudioTrack.Builder): AudioTrack {
            val attr = AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            systemUsage.invoke(attr, usage)
            val playback = builder(attr.build())
            trackMode.invoke(playback, pstn)
            return playback.build()
        }
    }

    companion object {
        const val AUTO = 0
        const val DIRECT = 1
        const val REDIRECT = 2
        private const val CAPTURE_RATE = 16000
        private const val PLAY_RATE = 24000
        private const val DEVICE_CHECK_MS = 100L
        private const val ROUTE_TIMEOUT_MS = 700L
        /**
         * The same judgment as the App process (TelecomMuteLease via DeviceProfiles.family), the same three Build fields, both sides are consistent: these model Apps do not request muting.
         *Mute is not required here either. This section runs in the shell process (app_process) and does not have the context of the App, so it directly reads the Build and passes it to the core for judgment without going through the entrance on the App side.
         */
        private val MUTE_SILENCES_UPLINK: Boolean by lazy {
            DeviceProfile.family(Build.MANUFACTURER, Build.BRAND, Build.PRODUCT).callMuteSilencesInjectedUplink
        }
        private const val MAX_CAPTURE_STALL_MS = 500L
        private const val MAX_CAPTURE_SILENCED_MS = 2_000L
        /** The peak of the bottom noise is only a few LSBs, and the other whispers hundreds of times: even if it's higher. */
        internal const val CAPTURE_LOUD_PEAK = 24
        /** Rebuild if there is only background noise for such a long time after starting the recording (even the echo of the opening remarks will be recorded in the live downlink, and 2 seconds of pure background noise is probably dead). */
        internal const val CAPTURE_FIRST_DEAD_MS = 2_000L
        /** After that, only the noise floor is reconstructed every so long. */
        internal const val CAPTURE_DEAD_MS = 5_000L
        internal const val MAX_CAPTURE_REBUILDS = 4
        private const val MAX_CAPTURE_SILENCE_POLL_GAP_MS = DEVICE_CHECK_MS * 3
        private const val MAX_UPLINK_WRITE_STALL_MS = 1_500L
        private const val MAX_FLUSH_BYTES = 256 * 1024
        /** Playhead freezing judgment: if it has not been moved for so long, it is considered dead; during this period, there must be data being written or backlogged to be played. */
        private const val HEAD_STALL_MS = 1_000L
        private const val HEAD_FLOW_MS = 500L
        /** There is no playback in the track for more than 2 seconds: consumption cannot keep up, so the old audio is rebuilt and discarded. */
        private const val MAX_TRACK_QUEUE_FRAMES = PLAY_RATE * 2L
        /** If the writing lasts for this long and reaches zero, start rebuilding (the old 1.5s direct return system is still a guarantee). */
        private const val ZERO_REBUILD_MS = 600L
        /** The upper bound (about 4 seconds) for discarding old audio from the pipe when rebuilding; the application-side queue has its own upper bound. */
        private const val MAX_REBUILD_DROP_BYTES = PLAY_RATE * 2L * 4L
        private val PIPE_CLOSED get() = OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL

        internal fun writePlaybackPrime(
            bytes: Int,
            nowMs: () -> Long,
            awaitRetry: (Long) -> Unit,
            ensureActive: () -> Unit,
            write: (Int, Int) -> Int,
        ): Int {
            require(bytes > 0 && bytes % 2 == 0)
            val deadline = nowMs() + 100L
            var accepted = 0
            while (accepted < bytes) {
                ensureActive()
                val count = write(accepted, bytes - accepted)
                check(count >= 0) { "Uplink prime write failed ($count)." }
                check(count <= bytes - accepted && count % 2 == 0) { "Uplink prime returned an invalid byte count ($count)." }
                accepted += count
                if (accepted == bytes) return accepted
                // Zero and short transfers are valid for WRITE_NON_BLOCKING. Queue the full
                // silence threshold before waiting for the telephony route, without turning
                // a single temporary zero into a failed interruption or waiting indefinitely.
                val remaining = deadline - nowMs()
                check(remaining > 0L) { "Uplink track did not accept its initial silence within 100 ms." }
                if (count == 0) awaitRetry(minOf(5L, remaining))
            }
            return accepted
        }

        internal fun requireTelephonyRoutes(rxDevice: Int, txDevice: Int) {
            check(rxDevice < 0 || rxDevice == AudioDeviceInfo.TYPE_TELEPHONY) {
                "Downlink unexpectedly routed to device type $rxDevice."
            }
            check(txDevice < 0 || txDevice == AudioDeviceInfo.TYPE_TELEPHONY) {
                "Uplink unexpectedly routed to device type $txDevice."
            }
        }

        /** Startup only: private pipes and silence priming permit a bounded TX migration. */
        internal fun awaitStartupRoute(
            backend: Int,
            nowMs: () -> Long,
            awaitRetry: (Long) -> Unit,
            ensureActive: () -> Unit,
            sampleRoutes: () -> Pair<Int, Int>,
            primeSilence: (() -> Unit) -> Unit,
        ) {
            fun guardedSample(): Pair<Int, Int> {
                ensureActive()
                return sampleRoutes().also { (rx, _) ->
                    // Capture already runs and can buffer frames before the pipes are exposed.
                    // Never tolerate a known wrong RX; those frames could otherwise leak later.
                    requireTelephonyRoutes(rx, -1)
                }
            }
            primeSilence { guardedSample() }
            val deadline = nowMs() + ROUTE_TIMEOUT_MS
            do {
                val (_, tx) = guardedSample()
                // A redirection track may hide its physical sink; a known speaker is never ready.
                if (tx == AudioDeviceInfo.TYPE_TELEPHONY || backend == REDIRECT && tx < 0) return
                val remaining = deadline - nowMs()
                check(remaining > 0L) { "Uplink telephony route was not confirmed." }
                awaitRetry(minOf(20L, remaining))
            } while (true)
        }

        /** Device summary for diagnosis: type code, device name given by the system (truncated), supported sampling rate (empty means any). The null type indicates that it has not been routed to the device. */
        internal fun routeDevice(type: Int?, name: CharSequence?, rates: IntArray?): String {
            if (type == null) return "none"
            val label = name?.toString()?.trim()?.take(32)?.takeIf { it.isNotEmpty() }?.let { " '$it'" }.orEmpty()
            val supported = rates?.takeIf { it.isNotEmpty() }?.joinToString("/")?.let { " ${it}Hz" } ?: " any rate"
            return "type $type$label$supported"
        }

        /**
         * In what order should I try to connect this time: the one selected by the user comes first, and the other system that is available comes next.
         * For some models (mostly found on MediaTek), one model may not work (the upstream device cannot be routed, and the opening write is invalidated by the system), but the other model may work;
         * Only try the selected one, if failed, the call will be returned to the system and the other party will not be able to hear ULTRON-PRO.
         */
        internal fun candidates(mode: Int, direct: Boolean, redirect: Boolean): List<Int> {
            val order = when (mode) {
                AUTO, DIRECT -> listOf(DIRECT, REDIRECT)
                REDIRECT -> listOf(REDIRECT, DIRECT)
                else -> return emptyList()
            }
            return order.filter { if (it == DIRECT) direct else redirect }
        }

        private fun format(rate: Int, mask: Int) = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build()

        private fun nonBlocking(fd: FileDescriptor) {
            // Only used in the switch from Android 13; Os.fcntlInt from Android 11
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) error("Non-blocking pipes need Android 11+.")
            val flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0)
            Os.fcntlInt(fd, OsConstants.F_SETFL, flags or OsConstants.O_NONBLOCK)
        }

        private inline fun noWouldBlock(block: () -> Int): Int = try {
            block()
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) 0 else throw e
        }

        internal fun pcmPeak(bytes: ByteArray, length: Int): Int {
            var max = 0
            for (i in 0 until length - 1 step 2) {
                val sample = (bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)
                max = maxOf(max, abs(sample))
            }
            return max
        }

        private fun failure(reason: String) = Bundle().apply {
            putBoolean("ready", false)
            putBoolean("verified", false)
            putBoolean("active", false)
            putString("reason", reason)
        }

        private fun describe(error: Throwable): String {
            val cause = (error as? InvocationTargetException)?.targetException ?: error
            return cause.message ?: cause.javaClass.simpleName
        }
    }
}
