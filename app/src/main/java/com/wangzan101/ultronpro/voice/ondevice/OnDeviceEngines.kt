package com.wangzan101.ultronpro.voice.ondevice

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The loaded local recognition models are placed here: each package (id + version) is only loaded once and will be resident thereafter;
 * Released when idle [idleMs] or system memory is tight ([release]), and will be loaded again next time it is used.
 *
 * Loading runs in [scope] and does not follow the caller: when [prewarm] is pressed to start loading, if the caller cancels or waits for timeout, the loading will still be completed and will be used.
 * The original object that is being recognized during release will not be dismantled, but will be closed after it is finished; the text will be obtained as usual, and [OnDeviceSttException] will be reported when this handle is used later.
 * The identification itself runs in [scope] (see [Held.transcribe]): The original decode cannot be cancelled, the caller must return immediately after the time.
 */
class OnDeviceEngines(
    private val backends: OnDeviceBackends,
    private val scope: CoroutineScope,
    private val idleMs: Long = IDLE_MS,
    private val options: EngineOptions = EngineOptions.default(),
    private val loadDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Loading of a package: [ready] Once completed, the model is available. */
    private inner class Slot(val version: Int) {
        val ready = CompletableDeferred<Held>()
        @Volatile var held: Held? = null
        /** Someone waits for this loading until it times out; those who come later do not wait anymore, but report a timeout directly until it is really loaded. */
        @Volatile var timedOut = false
    }

    private val lock = Any()
    private val slots = HashMap<String, Slot>()

    /** Load in the background in advance (tune it when you press the button to speak) without waiting for the result; errors will be reported until [engine]. */
    fun prewarm(pack: InstalledVoicePack) {
        if (usable(pack)) slot(pack)
    }

    /** This package has loaded models; load them before they are loaded, and wait at most [OnDeviceTimeout.LOAD_TIMEOUT_MS]. */
    suspend fun engine(pack: InstalledVoicePack): OnDeviceSttEngine {
        if (!usable(pack)) throw OnDeviceSttException(OnDeviceSttException.Kind.Unsupported, "no backend for ${pack.entry.backend}/${pack.entry.family} on this device")
        val slot = slot(pack)
        val timeout = { OnDeviceSttException(OnDeviceSttException.Kind.Timeout, "loading ${pack.entry.id} took over ${OnDeviceTimeout.LOAD_TIMEOUT_MS} ms") }
        // The load is not finished: no more waiting for a full ceiling; it's done later and usually done with a picture
        if (slot.timedOut && !slot.ready.isCompleted) throw timeout()
        val held = withTimeoutOrNull(OnDeviceTimeout.LOAD_TIMEOUT_MS) { slot.ready.await() }
            ?: run {
                slot.timedOut = true
                throw timeout()
            }
        held.touch()
        return held
    }

    /** Release all models (when system memory is tight). */
    fun release() {
        val all = synchronized(lock) { slots.values.toList().also { slots.clear() } }
        all.forEach { retire(it, OnDeviceSttException.Kind.OutOfMemory) }
    }

    /** Release a package (called when deleting or changing versions). */
    fun release(packId: String) {
        synchronized(lock) { slots.remove(packId) }?.let { retire(it, OnDeviceSttException.Kind.Missing) }
    }

    private fun usable(pack: InstalledVoicePack): Boolean =
        backends.find(pack.entry.backend)?.let { it.supports(pack.entry.family) && it.abiSupported() } == true

    /** The current version of loading (in progress or completed); if not, start one. The old version is released first and does not occupy memory at the same time as the new version. */
    private fun slot(pack: InstalledVoicePack): Slot {
        var stale: Slot? = null
        var created = false
        val slot = synchronized(lock) {
            slots[pack.entry.id]?.takeIf { it.version == pack.entry.version }
                ?: Slot(pack.entry.version).also { stale = slots.put(pack.entry.id, it); created = true }
        }
        stale?.let { retire(it, OnDeviceSttException.Kind.Missing) }
        if (created) start(pack, slot)
        return slot
    }

    private fun start(pack: InstalledVoicePack, slot: Slot) {
        val backend = backends.find(pack.entry.backend)!!
        scope.launch(loadDispatcher) {
            val outcome = try {
                Result.success(backend.load(pack, options))
            } catch (e: CancellationException) {
                Result.failure(e)
            } catch (e: OnDeviceSttException) {
                Result.failure(e)
            } catch (e: OutOfMemoryError) {
                Result.failure(OnDeviceSttException(OnDeviceSttException.Kind.OutOfMemory, "out of memory loading ${pack.entry.id}", e))
            } catch (e: UnsatisfiedLinkError) {
                Result.failure(OnDeviceSttException(OnDeviceSttException.Kind.Unsupported, "native library unavailable", e))
            } catch (e: Throwable) {
                Result.failure(OnDeviceSttException(OnDeviceSttException.Kind.Corrupt, "failed to load ${pack.entry.id}: ${e.message}", e))
            }
            outcome.fold(
                onSuccess = { engine ->
                    val held = Held(pack.entry.id, slot, engine)
                    slot.held = held
                    // He was released while loading: just turn it off, not keep it
                    if (slot.ready.complete(held)) held.touch() else engine.close()
                },
                onFailure = { error ->
                    // Failed load not left: next time to try again
                    synchronized(lock) { if (slots[pack.entry.id] === slot) slots.remove(pack.entry.id) }
                    slot.ready.completeExceptionally(error)
                },
            )
        }
    }

    /** If it is still loading, wait until it is loaded and then close it; if it is already loaded, wait until the ongoing recognition is completed and then close it. */
    private fun retire(slot: Slot, kind: OnDeviceSttException.Kind) {
        if (slot.ready.completeExceptionally(OnDeviceSttException(kind, "voice pack released"))) return
        slot.held?.retire(kind)
    }

    /** When idle: released before being recognized; the timer will be restarted after the current recognition session ends. */
    private fun idle(held: Held) {
        synchronized(lock) {
            if (slots[held.packId] === held.slot && held.retireIfIdle()) slots.remove(held.packId)
        }
    }

    /** Handle handed to the caller: remember the ongoing recognition, wait for them to end before closing the native model when releasing. */
    private inner class Held(val packId: String, val slot: Slot, private val inner: OnDeviceSttEngine) : OnDeviceSttEngine {
        private var inFlight = 0
        /** The number of times the caller has waited but the native decoding has not ended. */
        private var abandoned = 0
        private var retired: OnDeviceSttException.Kind? = null
        private var idleJob: Job? = null

        /**
         * Native decoding will always occupy the thread (JNI call cannot be canceled), so it is run separately in [scope], and the caller just waits for it:
         * Return immediately if the caller times out or cancels, and the decoding is completed in the background. [inFlight] According to the actual end of decoding,
         * Wait until it is released or idle before closing the native model. When the decoding that was left behind has not ended, the new recognition will directly report a timeout (replace with the next one).
         * No more queuing for the same lock, nor will it occupy more threads again and again.
         */
        override suspend fun transcribe(pcm: ShortArray, language: String?): String {
            synchronized(this) {
                retired?.let { throw released(it) }
                if (abandoned > 0) {
                    throw OnDeviceSttException(OnDeviceSttException.Kind.Timeout, "an earlier recognition with $packId is still running")
                }
                inFlight++
                idleJob?.cancel()
            }
            val call = Call()
            val work = scope.async { decode(pcm, language) }
            work.invokeOnCompletion { finished(call) }
            val text = try {
                work.await()
            } catch (e: CancellationException) {
                synchronized(this) {
                    if (!work.isCompleted) {
                        call.gaveUp = true
                        abandoned++
                    }
                }
                throw e
            }.getOrThrow()
            // The text is also being handed over as usual during the decoded process (deleted, changed version, memory stress): the original object is not until the decode is finished, and the decoded object is not allowed until the end of the period
            // The back end lined the decoded and closed, the text was valid; only subsequent identifications reported released
            return text
        }

        /** One-time identification: whether the caller has left it; only read and write in synchronized(Held). */
        private inner class Call {
            var gaveUp = false
        }

        /** Real decoding; errors are loaded into the result and are not thrown out from [scope]. */
        private suspend fun decode(pcm: ShortArray, language: String?): Result<String> = try {
            Result.success(inner.transcribe(pcm, language))
        } catch (e: CancellationException) {
            Result.failure(e)
        } catch (e: OnDeviceSttException) {
            Result.failure(e)
        } catch (e: OutOfMemoryError) {
            Result.failure(OnDeviceSttException(OnDeviceSttException.Kind.OutOfMemory, "out of memory transcribing with $packId", e))
        } catch (e: Throwable) {
            // The model has been loaded successfully and the decoding was not document damage: the Failed interface says "tick again" and does not allow users to redownload
            Result.failure(OnDeviceSttException(OnDeviceSttException.Kind.Failed, "on-device model $packId failed to transcribe: ${e.message}", e))
        }

        /** Once decoding is truly completed (regardless of whether the caller is waiting): close the native model if it has been released and there is nothing else running, otherwise it will be counted as idle again. */
        private fun finished(call: Call) {
            val closeNow = synchronized(this) {
                inFlight--
                if (call.gaveUp) abandoned--
                if (retired == null) {
                    scheduleIdle()
                    false
                } else {
                    inFlight == 0
                }
            }
            if (closeNow) runCatching { inner.close() }
        }

        fun touch() = synchronized(this) { if (retired == null && inFlight == 0) scheduleIdle() }

        /** Release and turn off when there is no ongoing recognition, and return whether it has been released; checking and releasing is a step and will not run into the initial recognition. */
        fun retireIfIdle(): Boolean {
            synchronized(this) {
                if (retired != null || inFlight > 0) return false
                retired = OnDeviceSttException.Kind.OutOfMemory
                idleJob?.cancel()
            }
            // Call when idle in scope, original close cannot be thrown out
            runCatching { inner.close() }
            return true
        }

        fun retire(kind: OnDeviceSttException.Kind) {
            val closeNow = synchronized(this) {
                if (retired != null) return
                retired = kind
                idleJob?.cancel()
                inFlight == 0
            }
            // Could be called on main line, original. close cannot be thrown out
            if (closeNow) runCatching { inner.close() }
        }

        /**
         * Do nothing: This is a shared model and the caller `engine(pack).use {}` should not throw it away.
         * Released only via [OnDeviceEngines.release], `release(packId)` and idle timer.
         */
        override fun close() = Unit

        private fun scheduleIdle() {
            idleJob?.cancel()
            idleJob = scope.launch {
                delay(idleMs)
                idle(this@Held)
            }
        }

        private fun released(kind: OnDeviceSttException.Kind) = OnDeviceSttException(kind, "on-device model $packId was released")
    }

    companion object {
        const val IDLE_MS = 5 * 60_000L

        /** A shared copy in the App; `UltronProApp.onTrimMemory` is adjusted [release] when the memory is tight. */
        val shared: OnDeviceEngines by lazy {
            OnDeviceEngines(OnDeviceBackends(), CoroutineScope(SupervisorJob() + Dispatchers.Default))
        }
    }
}
