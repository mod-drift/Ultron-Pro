package com.wangzan101.ultronpro.calls

import android.media.AudioManager
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.shell.IUltronProShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.ultronpro.calls.CallRuntime.CallProblem
import com.wangzan101.ultronpro.calls.CallRuntime.MediaStage
import com.wangzan101.ultronpro.calls.CallRuntime.Tracked
import com.wangzan101.ultronpro.calls.CallRuntime.Work
import com.wangzan101.ultronpro.calls.CallRuntime.Companion.MAX_MEDIA_DIAGNOSTICS
import com.wangzan101.ultronpro.calls.CallRuntime.Companion.MUTE_ACK_MS
import com.wangzan101.ultronpro.calls.CallRuntime.Companion.FAREWELL_ENDING

// Telephones run: telephones, voice-laying and restoration
internal suspend fun CallRuntime.probeAudio(): Boolean {
    val helper = shell ?: return false
    val mode = settings.state.value.audioMode
    val epoch = ++probeEpoch
    val probe = withContext(Dispatchers.IO) { runCatching { helper.probeCallAudio(mode.wire) }.getOrNull() }
    if (helper !== shell || mode != settings.state.value.audioMode) return false
    val ready = probe?.getBoolean("ready") == true
    if (epoch == probeEpoch) {
        audioReady = ready
        // root The assistant can't make the call.:Show users the way.,Don't just leave it.Call audio must run as Android shellThe English version.
        audioDetail = CallText.raw(when {
            ready -> app.getString(R.string.calls_audio_probe_ready)
            probe?.getBoolean("needsShell") == true -> app.getString(R.string.calls_audio_needs_shell)
            else -> probe?.getString("reason")?.take(160)?.takeIf { it.isNotBlank() }
                ?: app.getString(R.string.calls_audio_probe_unavailable)
        })
        publish()
    }
    return ready
}

/** [pushOwnerTask]: If the status of the task in a real-time call changes, you need to push it (it is included in the notes of each round of standard calls, no need to push); [canCue]: See [PhoneDesk.canCue]. */
internal suspend fun CallRuntime.runAudio(w: Work, helper: IUltronProShell, session: CallRealtimeSession, pushOwnerTask: Boolean = false,
                                         canCue: Boolean = true) {
    val languageTag = callLanguageTag()
    val greeting = CallPolicy.spokenGreeting(w.config.greeting, hasTask = w.task != null, languageTag = languageTag)
    val notification = app.getString(
        if (greeting.isBlank()) R.string.calls_notification_connected_waiting else R.string.calls_notification_connected,
    )
    if (!notifications.show(w.id, app.getString(R.string.calls_notification_connecting_audio), ringing = false)) {
        throw CallProblem(CallMsg.NOTIFICATION_UNAVAILABLE())
    }
    // Capture is never started while ringing, dialing, held, or in a different call.
    val target = w.track ?: throw CallProblem(CallMsg.ENDED())
    if (!sameActiveMuteTarget(w, target) || target.suppressed || shell !== helper) {
        throw CallProblem(CallMsg.STATE_CHANGED_NO_AUDIO())
    }
    // The opening statement is made by making a synthesis of the silence and audio during the time of opening, and then not waiting for the model to be read out.
    if (greeting.isNotBlank()) session.prepareSpeech(greeting)
    w.mediaStage = MediaStage.MUTE_ACQUIRE
    val mute = acquireTelecomMute(w, target, helper)
    if (!sameActiveMuteTarget(w, target) || target.suppressed || shell !== helper ||
        !settings.state.value.enabled || !mute.isConfirmed(target.service.telecomMuted, microphoneMuted())) {
        throw CallProblem(CallMsg.STATE_OR_MUTE_CHANGED_NO_AUDIO())
    }
    w.mediaStage = MediaStage.SHELL_OPEN
    w.audioHelper = helper
    val audioAccount = target.call.details?.accountHandle
    val channel = awaitCallAudioOpen(
        isCurrent = {
            sameActiveMuteTarget(w, target) && !target.suppressed && shell === helper &&
                target.call.details?.accountHandle == audioAccount &&
                (w.direction != CallDirection.OUTGOING || (audioAccount != null && audioAccount == w.sim?.handle)) &&
                settings.state.value.enabled && w.config.audioMode == settings.state.value.audioMode &&
                mute.isConfirmed(target.service.telecomMuted, microphoneMuted())
        },
        nowMs = SystemClock::elapsedRealtime,
    ) {
        // A successful attempt transfers every descriptor to Work before cancellation can run cleanup.
        // Only the helper's resource-free readiness rejection can request another attempt.
        withContext(NonCancellable + Dispatchers.IO) {
            val result = helper.openCallAudio(w.config.audioMode.wire, w.audioOwner)
            if (result?.getBoolean("ready") != true) {
                if (result?.getString("errorCode") == "cellular_audio_not_ready") return@withContext null
                // The reason is to keep the traffic and the sampling rate at each back end long enough to keep the road out
                throw CallProblem(result?.getString("reason")?.take(OPEN_FAILURE_MAX_CHARS)?.takeIf { it.isNotBlank() }?.let(CallText::raw) ?: CallMsg.NO_TWO_WAY_AUDIO())
            }
            val down = result.fd("downlink")
            val up = result.fd("uplink")
            if (down == null || up == null ||
                result.getInt("captureRate") != session.inputSampleRate ||
                result.getInt("playRate") != session.outputSampleRate) {
                runCatching { down?.close() }
                runCatching { up?.close() }
                throw CallProblem(CallMsg.AUDIO_FORMAT_INCOMPATIBLE())
            }
            val capture = ParcelFileDescriptor.AutoCloseInputStream(down)
            val playback = ParcelFileDescriptor.AutoCloseOutputStream(up)
            w.capture = capture
            w.playback = playback
            CallPcmBridge(capture, playback) {
                withContext(Dispatchers.IO) { runCatching { helper.flushCallAudio(w.audioOwner) }.getOrDefault(false) }
            }
        }
    }
    if (!sameActiveMuteTarget(w, target) || target.suppressed || shell !== helper ||
        !settings.state.value.enabled || !mute.isConfirmed(target.service.telecomMuted, microphoneMuted())) {
        throw CallProblem(CallMsg.STATE_CHANGED_NO_VOICE())
    }
    // 0 = open-ended time: time-long is given by "never trigger" (Kook1KT waiting for a special decision, no alarm clock)
    val remaining = w.config.maxCallSeconds.takeIf { it > 0 }
        ?.let { (it * 1_000L - (SystemClock.elapsedRealtime() - w.activeElapsed)).coerceAtLeast(1) }
    w.mediaStage = MediaStage.PCM_BRIDGE
    // Telephone reception: only the owner can be consulted; the owner ' s response and mission status should be communicated only to the model and not to the other party as they are;
    // Call logs are recorded to hang up the response that has not been given to the model (recalls may come from another thread, back to the main line)
    val desk = PhoneDesk(
        ownerTask = { w.ownerTask },
        ask = OwnerAskNotifier(app, app.ownerQuestions, w.ownerConversationId),
        cue = { text, ended -> session.sendCue(text, ended) },
        unrelayed = { reply -> scope.launch { appendTranscript(w.transcript, CallTranscriptLine.OWNER_UNRELAYED, reply) } },
        context = { text -> session.sendContext(text) },
        canCue = canCue,
        languageTag = languageTag,
    )
    // Phone recording (#820): Only recorded in settings; synthesized encryption next to the hang-up without dragging off
    val recorder = if (settings.state.value.recordAudio) {
        CallRecorder(recordings, w.id, session.inputSampleRate, session.outputSampleRate).also { recorder ->
            scope.launch { recorder.record() }.invokeOnCompletion { recorder.releaseRecording() }
        }
    } else null
    try {
        withTimeoutOrNull(remaining ?: Long.MAX_VALUE) {
            coroutineScope {
                val ownerTaskPush = if (pushOwnerTask) launch { desk.pushOwnerTaskChanges() } else null
                // Let AI say goodbye before point; and finish here early when you're done
                val closingJob = CallPolicy.closingDelayMs(remaining)?.let { closingAt ->
                    launch {
                        delay(closingAt)
                        if (work === w && w.stopReason.value == null && w.aiActive &&
                            !target.suppressed && sameActiveMuteTarget(w, target)) {
                            runCatching { session.sendGreeting(CallPolicy.closingLine(languageTag)) }
                        }
                    }
                }
                val watchdog = launch {
                    var lastBytes = -1L
                    var stalled = 0
                    while (true) {
                        delay(if (w.aiActive) 1_500 else 350)
                        // The lock is naturally due (especially the budget for long hours and long hours) and is re-removed as it is due, and the phone is not allowed to go
                        if (w.wakeLock?.isHeld == false) acquireCallWakeLock(w)
                        val stats = withContext(Dispatchers.IO) {
                            runCatching { helper.callAudioStats(w.audioOwner) }.getOrNull()
                        }
                        if (stats?.getBoolean("active") != true) {
                            throw CallMediaFailure(shellAudioStopMessage(stats, CallMsg.DEVICE_STOPPED_AUDIO())
                                ?: CallMsg.DEVICE_STOPPED_AUDIO())
                        }
                        val bytes = stats.getLong("downBytes")
                        if (!w.aiActive) {
                            if (callAudioHasStarted(greeting, bytes, stats.getLong("upBytes"), w.mediaCounters.heardOther())) {
                                if (!notifications.show(w.id, notification, ringing = false)) {
                                    throw CallProblem(CallMsg.NOTIFICATION_UNAVAILABLE())
                                }
                                w.aiActive = true
                                detail = CallText.raw(notification)
                                if (w.direction == CallDirection.INCOMING) {
                                    w.result.complete(ok(if (greeting.isBlank()) CallMsg.ANSWERED_WAITING()
                                        else CallMsg.ANSWERED_BRIDGING()))
                                }
                                publish()
                            } else if (SystemClock.elapsedRealtime() - w.activeElapsed >= 7_000) {
                                throw CallMediaFailure(CallMsg.BRIDGE_TIMEOUT())
                            }
                        } else {
                            stalled = if (lastBytes == bytes) stalled + 1 else 0
                            if (stalled >= 2) throw CallMediaFailure(CallMsg.CARRIER_INPUT_STALLED())
                        }
                        lastBytes = bytes
                    }
                }
                try {
                    channel.run(
                        session, greeting, counters = w.mediaCounters,
                        onTranscript = { role, text -> appendTranscript(w.transcript, role, text) },
                        onStage = { stage ->
                            if (work === w && w.voiceStage != stage) {
                                w.voiceStage = stage
                                publish()
                            }
                        },
                        sendDtmf = { digits -> onMain { sendCallDtmf(target, digits, owner = w) } },
                        desk = desk::execute,
                        recorder = recorder,
                        onFinalTranscript = { role, text ->
                            if (work === w && w.stopReason.value == null && target.phase == CallPhase.ACTIVE &&
                                liveCalls().singleOrNull() === target && liveTranscriptCallId == target.id &&
                                appendTranscript(liveTranscript, role, text)) {
                                publish()
                            }
                        },
                        playedOutputFrames = {
                            withContext(Dispatchers.IO) {
                                val stats = helper.callAudioStats(w.audioOwner)
                                if (stats?.getBoolean("upPlaybackHeadFresh") == true && stats.getBoolean("upPlaybackRouteReady")) {
                                    (stats.getLong("upPlaybackHeadFrames") - stats.getLong("upPlaybackPrimeFrames"))
                                        .coerceIn(0L, stats.getLong("upPlaybackEpochDataBytes") / 2L)
                                } else 0L
                            }
                        },
                        playedFramesInEpoch = { epoch ->
                            withContext(Dispatchers.IO) {
                                val stats = runCatching { helper.callAudioStats(w.audioOwner) }.getOrNull()
                                if (stats?.getBoolean("upPlaybackHeadFresh") == true && stats.getBoolean("upPlaybackRouteReady") &&
                                    stats.getLong("upPlaybackEpoch", -1L) == epoch) {
                                    (stats.getLong("upPlaybackHeadFrames") - stats.getLong("upPlaybackPrimeFrames"))
                                        .coerceIn(0L, stats.getLong("upPlaybackEpochDataBytes") / 2L)
                                } else null
                            }
                        },
                        awaitFarewellDrain = { fence ->
                            if (!sameActiveMuteTarget(w, target) || target.suppressed || work !== w) false
                            else awaitFarewellPlayback(helper, w, fence)
                        },
                        commitFarewell = {
                            // No suspension: speech can still cancel the waiter up to this point.
                            if (target.suppressed || w.stopReason.value != null || shell !== helper ||
                                !settings.state.value.enabled || !sameActiveMuteTarget(w, target) ||
                                !mute.isConfirmed(target.service.telecomMuted, microphoneMuted())) false
                            else if (runCatching { target.call.disconnect() }.isSuccess) w.stopReason.record(FAREWELL_ENDING)
                            else false
                        },
                    )
                } finally {
                    watchdog.cancel()
                    closingJob?.cancel()
                    ownerTaskPush?.cancel()
                }
            }
        }
    } finally {
        recorder?.finish()
        // Over. Unloading pending questions and notifications. Late responses are not forwarded
        desk.close()
    }
    // A natural ending already issued the owner-bound disconnect with media still running.
    if (w.stopReason.value == FAREWELL_ENDING) return
    // No time limit: normal return of the bridge may only be natural
    if (w.config.maxCallSeconds <= 0) return
    val ending = CallMsg.MAX_DURATION_REACHED()
    if (!w.stopReason.record(ending)) return
    w.mediaStage = MediaStage.RELEASE
    w.session?.close()
    val restored = restoreAudio(w)
    w.aiActive = false
    w.bridging = false
    if (!restored || work !== w || target.suppressed || !sameActiveMuteTarget(w, target)) return
    // Hang-up may not be confirmed: try harder, not plug the phone back into the user's hands the first time without confirming
    var ended = false
    repeat(CallPolicy.HANGUP_ATTEMPTS) {
        if (ended || work !== w || target.suppressed || !sameActiveMuteTarget(w, target)) return@repeat
        ended = runCatching { target.call.disconnect() }.isSuccess &&
            (waitFor(CallPolicy.CONTROL_TIMEOUT_MS) { confirmedEnded(target) } || confirmedEnded(target))
    }
    w.stopReason.refine(ending, if (ended) CallMsg.MAX_DURATION_ENDED()
        else CallMsg.MAX_DURATION_UNCONFIRMED())
}

internal suspend fun CallRuntime.awaitFarewellPlayback(helper: IUltronProShell, w: Work, fence: CallFarewellFence): Boolean {
    suspend fun reached(): Boolean {
        val stats = withContext(Dispatchers.IO) { runCatching { helper.callAudioStats(w.audioOwner) }.getOrNull() }
        return stats?.getBoolean("active") == true && fence.reached(
            playedEpoch = stats.getLong("upPlaybackEpoch", -1L),
            acceptedBytes = stats.getLong("upPlaybackEpochDataBytes", -1L),
            primeFrames = stats.getLong("upPlaybackPrimeFrames", -1L),
            playedFrames = stats.getLong("upPlaybackHeadFrames", -1L),
            fresh = stats.getBoolean("upPlaybackHeadFresh"),
            routed = stats.getBoolean("upPlaybackRouteReady"),
        )
    }
    return withTimeoutOrNull(10_000L) {
        while (!reached()) delay(100L)
        // Keep the collector live through the quiet tail; any new speech cancels this waiter.
        delay(if (fence.explicit) 1_000L else 3_500L)
        reached()
    } == true
}

internal fun CallRuntime.appendTranscript(lines: MutableList<CallTranscriptLine>, role: String, text: String): Boolean {
    val line = CallTranscriptLine(role, text.trim().take(CallHistory.MAX_LINE_LENGTH), System.currentTimeMillis())
    val last = lines.lastOrNull()
    if (line.text.isEmpty() || last != null && last.role == line.role && last.text == line.text) return false
    if (lines.size >= CallHistory.MAX_LINES) lines.removeAt(0)
    lines.add(line)
    return true
}

internal suspend fun CallRuntime.acquireTelecomMute(w: Work, target: Tracked, helper: IUltronProShell): TelecomMuteLease {
    val service = target.service
    val lease = awaitTelecomMuteBaseline(
        isCurrent = { sameActiveMuteTarget(w, target) && !target.suppressed && settings.state.value.enabled &&
            shell === helper && runCatching { helper.asBinder().isBinderAlive }.getOrDefault(false) &&
            settings.state.value.credentialsConfigured && w.config.audioMode == settings.state.value.audioMode },
        nowMs = SystemClock::elapsedRealtime,
        sample = { TelecomMuteBaseline(
            cellularModeReady = runCatching { app.getSystemService(AudioManager::class.java)?.mode == AudioManager.MODE_IN_CALL }.getOrDefault(false),
            telecomMuted = service.telecomMuted,
            hardwareMuted = microphoneMuted(),
            observationRevision = service.muteObservationRevision,
        ) },
    )
    w.muteLease = lease
    if (lease.needsMuteRequest) {
        // Mark before the Binder request: an in-flight mute still needs a compensating
        // unmute if the acknowledgement times out while this exact call remains active.
        lease.markMuteRequested()
        if (!service.requestMute(target.call, true)) {
            throw CallProblem(CallMsg.MUTE_REJECTED())
        }
    }
    val confirmed = awaitMute {
        sameActiveMuteTarget(w, target) && !target.suppressed &&
            lease.isConfirmed(service.telecomMuted, microphoneMuted())
    }
    if (!confirmed) throw CallProblem(CallMsg.MUTE_UNCONFIRMED())
    return lease
}

internal fun CallRuntime.sameActiveMuteTarget(w: Work, target: Tracked): Boolean =
    target.phase == CallPhase.ACTIVE && sameMuteTarget(w, target)

internal fun CallRuntime.sameMuteTarget(w: Work, target: Tracked): Boolean =
    work === w && w.track === target && isCurrentCall(target, target.id) &&
        (target.phase == CallPhase.ACTIVE || target.phase == CallPhase.HOLDING) && target.service.tracks(target.call)

internal fun CallRuntime.microphoneMuted(): Boolean? = runCatching {
    app.getSystemService(AudioManager::class.java)?.isMicrophoneMute
}.getOrNull()

internal suspend fun CallRuntime.awaitMute(ready: () -> Boolean): Boolean = withTimeoutOrNull(MUTE_ACK_MS) {
    while (!ready()) delay(40)
    true
} == true

internal suspend fun CallRuntime.shellAudioFailure(w: Work): CallText? = withContext(Dispatchers.IO) {
    val helper = w.audioHelper ?: return@withContext null
    val stats = runCatching { helper.callAudioStats(w.audioOwner) }.getOrNull() ?: return@withContext null
    if (stats.getBoolean("active")) null else shellAudioStopMessage(stats, null)
}

private const val OPEN_FAILURE_MAX_CHARS = 600

/** Translate the stop reason according to the white list, and then attach the transceiver device type and collection format last seen by the assistant (only take the numerical field), so you can see which route was taken. */
internal fun shellAudioStopMessage(stats: Bundle?, fallback: CallText?): CallText? {
    val text = shellAudioStopDiagnostic(stats?.getString("reason")) ?: fallback ?: return null
    if (stats == null) return text
    return CallMsg.WITH_ROUTE(text, shellAudioRoute(stats.getInt("mode", -1), stats.getInt("rxDevice", -1), stats.getInt("txDevice", -1),
        stats.getInt("deviceRate", -1), stats.getInt("deviceChannels", -1)))
}

internal suspend fun CallRuntime.restoreAudio(w: Work): Boolean {
    // Release and flush hardware media before making the handset microphone available again.
    val shellRestored = restoreShellAudio(w)
    val muteRestored = restoreTelecomMute(w)
    return shellRestored && muteRestored
}

internal suspend fun CallRuntime.restoreTelecomMute(w: Work): Boolean {
    val lease = w.muteLease ?: return true
    val target = w.track
    fun sameCall() = target != null && sameMuteTarget(w, target)
    val plan = lease.beginRelease(sameCall())
    if (plan == TelecomMuteLease.Release.REQUEST_UNMUTE && target != null) {
        // No suspension since sameCall() above. Do not send a global mute command on a
        // different call, even if this service is still bound after the original call ended.
        target.service.requestMute(target.call, false)
    }
    val restored = awaitMute {
        plan.confirmed(sameCall(), target?.service?.telecomMuted, microphoneMuted())
    }
    if (restored) w.muteLease = null
    return restored
}

internal suspend fun CallRuntime.restoreShellAudio(w: Work): Boolean = withContext(Dispatchers.IO) {
    val helper = w.audioHelper
    runCatching { w.capture?.close() }.onFailure { debugMediaException(w, it) }
    runCatching { w.playback?.close() }.onFailure { debugMediaException(w, it) }
    w.capture = null
    w.playback = null
    if (helper == null) return@withContext true
    runCatching {
        helper.stopCallAudio(w.audioOwner)
        val stats = helper.callAudioStats(w.audioOwner) ?: return@runCatching false
        w.mediaCounters.outputShellAccepted(
            bytes = stats.getLong("upBytes", -1L),
            zeroCount = stats.getLong("upWriteZeroCount", -1L),
            zeroMaxMs = stats.getLong("upWriteZeroMaxMs", -1L),
            lastWriteAgeMs = stats.getLong("upLastWriteAgeMs", -1L),
            playbackHeadFrames = stats.getLong("upPlaybackHeadFrames", -1L),
            flushMaxMs = stats.getLong("upFlushMaxMs", -1L),
            captureSilencedMs = if (stats.getBoolean("clientSilencedKnown")) stats.getLong("clientSilencedMaxMs", -1L) else -1L,
            playbackRebuilds = stats.getLong("upPlaybackRebuilds", -1L),
            rebuildDroppedBytes = stats.getLong("upRebuildDroppedBytes", -1L),
        )
        !stats.getBoolean("active") && stats.getBoolean("microphoneRestored")
    }.onFailure { debugMediaException(w, it) }.getOrDefault(false).also {
        if (it) w.audioHelper = null
    }
}

internal fun CallRuntime.debugMediaException(w: Work, error: Throwable) {
    if (!BuildConfig.DEBUG || w.mediaDiagnosticCount >= MAX_MEDIA_DIAGNOSTICS) return
    w.mediaDiagnosticCount++
    val type = error.javaClass.simpleName.take(64).ifBlank { "Exception" }
    if (BuildConfig.DEBUG) Log.d("UltronProCallMedia", "stage=${w.mediaStage.name} exception=$type")
}

/** Never spend the outgoing ringing interval with an unattended cloud session. */
internal fun CallRuntime.validateSessionTarget(w: Work, helper: IUltronProShell) {
    prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
    if (shell !== helper || w.config.audioMode != settings.state.value.audioMode) {
        throw CallProblem(CallMsg.SETUP_CHANGED_NOT_JOINED())
    }
    if (w.direction == CallDirection.INCOMING) {
        validateTarget(w)
    } else {
        requireOutgoingForegroundService(w)
        val target = w.track ?: throw CallProblem(CallMsg.OUTGOING_ENDED_NOT_JOINED())
        val account = target.call.details?.accountHandle
        if (!sameActiveMuteTarget(w, target) || target.suppressed || !carrierCall(target.call) ||
            target.direction != CallDirection.OUTGOING || account == null || account != w.sim?.handle) {
            throw CallProblem(CallMsg.OUTGOING_CHANGED_NOT_JOINED())
        }
    }
}

internal fun CallRuntime.validateTarget(w: Work) {
    if (w.direction == CallDirection.INCOMING) {
        val t = w.track
        if (t == null || !isCurrentCall(t, w.expectedCallId) || t.phase != CallPhase.RINGING ||
            t.direction != CallDirection.INCOMING || t.suppressed || !t.service.tracks(t.call) || !carrierCall(t.call)) {
            throw CallProblem(CallMsg.INCOMING_CHANGED_NOT_ANSWERED())
        }
        if (w.automatic) {
            if (!canAutomaticallyAnswerHere()) throw CallProblem(CallMsg.STANDBY_UNAVAILABLE_SYSTEM_HANDLES())
            val config = settings.state.value
            val initial = t.initialRingPolicy
            if (autoPauseWriting || initial == null ||
                !CallPolicy.callerAllowed(initial, t.number, t.ringObservedWallMs, t.type, confirmedStranger(t)) ||
                !CallPolicy.callerAllowed(config, t.number, type = t.type, isStranger = confirmedStranger(t)) || config.audioMode != w.config.audioMode ||
                SystemClock.elapsedRealtime() - t.ringObservedAt > CallPolicy.AUTO_ANSWER_WINDOW_MS) {
                throw CallProblem(CallMsg.INCOMING_NO_LONGER_ELIGIBLE())
            }
        }
    } else {
        if (liveCalls().isNotEmpty()) throw CallProblem(CallMsg.BUSY_NOT_DIALED_SHORT())
        validateLockedDial(w)
    }
}
