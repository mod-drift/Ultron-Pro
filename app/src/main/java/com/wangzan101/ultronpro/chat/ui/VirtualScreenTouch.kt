package com.wangzan101.ultronpro.chat.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewTreeObserver
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import com.wangzan101.ultronpro.cap.phone.display.PipInput
import com.wangzan101.ultronpro.cap.phone.display.normalizeTouchCoord
import com.wangzan101.ultronpro.cap.phone.display.scaleTouchToDisplay
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.hypot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_STREAM_POINTERS = 5

/**
 * If a single finger is pressed still beyond this threshold (milliseconds) without raising the hand or crossing `touchSlop`, immediately send a re-send to the virtual screen `ACTION_DOWN`:
 * - On shared focus systems (Android 13 and below, or virtual screens without [`OWN_FOCUS`), touching the home screen triggers once at `+24~44ms`.
 *   SurfaceFlinger -> InputDispatcher focus capture (virtual screen window receives `FocusEvent(hasFocus=false)` and executes
 *   `View.onWindowFocusChanged(false)` Clear `PFLAG_PRESSED` / `PFLAG_PREPRESSED` / Long press to pullback);
 * - `95ms` is later than the cross-screen focus switching window, and aligns with the native scrollable container `ViewConfiguration.getTapTimeout() (100ms)`,
 *   Also, leave ample room for long press in place so that both slow and long presses won't be interrupted by focus switching.
 */
internal const val HOLD_FLUSH_MS = 95L

/**
 * Quick tap (without crossing `touchSlop` and raising your hand before [[[[1]]) to inject the virtual screen with the shortest cross-screen focus hold wait (milliseconds):
 * Ensure that the home screen finger is raised and the virtual screen `Focus leaving` triggered by the home screen and its main thread [`MSG_WINDOW_FOCUS_CHANGED(false)` have been processed first,
 * Then inject clean, uninterrupted `ACTION_DOWN -> ACTION_UP` and click right.
 */
internal const val FOCUS_SETTLE_MIN_MS = 65L

/** Cross-screen focus stabilization wait limit (milliseconds) to prevent slow click response in extreme frame drop scenes. */
internal const val FOCUS_SETTLE_MAX_MS = 110L

/** After receiving `onWindowFocusChanged(true)`, the host window reserves extra allowance (in milliseconds) for the virtual screen target process to consume pairing out-of-focus messages. */
internal const val POST_FOCUS_GAIN_MARGIN_MS = 25L

/** The virtual screen click injects hold the press duration (milliseconds), aligned with the standard click timing of `ShellService` and [`GesturePacing`. */
internal const val TAP_HOLD_MS = 45L

/** Minimum hand raise between two consecutive gestures—press interval (milliseconds), compatible with system `DOUBLE_TAP_MIN_TIME (40ms)` double-tap recognition. */
internal const val MIN_INTER_GESTURE_GAP_MS = 42L

/** The minimum press duration (milliseconds) guaranteed for a static click with `ACTION_DOWN` pre-flashed when raising the hand. */
internal const val MIN_TAP_DURATION_MS = 45L

internal class TouchEventPacket(
    val controlVersion: Long,
    val action: Int,
    val downTime: Long,
    val eventTime: Long,
    val pointerIds: IntArray,
    val normXs: FloatArray,
    val normYs: FloatArray,
    val movedBeyondSlop: Boolean = false,
    val isDeferredTap: Boolean = false,
)

internal data class PointerSample(
    val id: Long,
    val x: Float,
    val y: Float,
    val pressed: Boolean,
    val canceled: Boolean = false,
)

internal class ActiveSlot(
    val slot: Int,
    var normX: Float,
    var normY: Float,
)

/**
 * Focus-Safe Deferred Down + Touch-Slop Deadzone Clamping:
 * 1. **Press Pending Down**: When your finger lands on the home screen, do not immediately send `ACTION_DOWN` to the virtual screen, avoiding the main screen grabbing focus on shared focus systems
 *    Virtual screen window `onWindowFocusChanged(false)` Clear: Click/Long press to press;
 * 2. **Sliding/Multi-finger Zero Delay Unlocking**: Once the press crosses [touchSlop] or drops a second finger, immediately reissue the initial point `ACTION_DOWN` and keep up with the live signal
 *    `ACTION_MOVE` / [`ACTION_POINTER_DOWN`], maintaining 120Hz with zero delay for manual swipe and two-finger zoom;
 * 3. **Hold in place to trigger at a timer**: When the static press is fully pressed [HOLD_FLUSH_MS], [[flushPendingDown] reshoots `ACTION_DOWN`, at which point the cross-screen focus is stable.
 *    Native press feedback and 500ms long press for stable triggering;
 * 4. **Quick Click Atom Lock**: When raising a hand within [[HOLD_FLUSH_MS] without crossing the dead zone, ignore the capacitor stripping drift of the raise hand frame, output the `isDeferredTap` packet,
 *    After the cross-screen focus stabilizes, the backend coroutine injects a perfectly fitting coordinate `ACTION_DOWN` + [`ACTION_UP`.
 */
internal class StreamTouchTracker(
    private val touchSlop: Float,
    private val controlVersion: Long,
) {
    private val active = LinkedHashMap<Long, ActiveSlot>()
    private var downTime: Long = 0L
    private var primaryId: Long = 0L
    private var startX: Float = 0f
    private var startY: Float = 0f
    private var slopUnlocked: Boolean = false
    private var downFlushed: Boolean = false

    val hasActivePointers: Boolean
        get() = active.isNotEmpty()

    val isDownFlushed: Boolean
        get() = downFlushed

    private fun allocSlot(): Int? {
        val used = active.values.mapTo(HashSet()) { it.slot }
        return (0 until MAX_STREAM_POINTERS).firstOrNull { it !in used }
    }

    private fun snapshotArrays(): Triple<IntArray, FloatArray, FloatArray> {
        val ordered = active.values.sortedBy { it.slot }
        val n = ordered.size
        val ids = IntArray(n) { ordered[it].slot }
        val xs = FloatArray(n) { ordered[it].normX }
        val ys = FloatArray(n) { ordered[it].normY }
        return Triple(ids, xs, ys)
    }

    private fun indexOfSlot(slot: Int): Int =
        active.values.sortedBy { it.slot }.indexOfFirst { it.slot == slot }

    fun onDown(
        id: Long,
        x: Float,
        y: Float,
        width: Int,
        height: Int,
        downTimeMs: Long,
    ) {
        active.clear()
        downTime = downTimeMs
        primaryId = id
        startX = x
        startY = y
        slopUnlocked = false
        downFlushed = false
        active[id] = ActiveSlot(
            slot = 0,
            normX = normalizeTouchCoord(x, width),
            normY = normalizeTouchCoord(y, height),
        )
    }

    /**
     * When the static press reaches [[HOLD_FLUSH_MS], flash the temporarily saved `ACTION_DOWN`, and align the gesture `downTime` to the flash time,
     * Synchronize subsequent long press timing (500ms) with raise event baseline times.
     */
    fun flushPendingDown(flushTimeMs: Long): TouchEventPacket? {
        if (active.isEmpty() || downFlushed) return null
        downFlushed = true
        downTime = maxOf(downTime, flushTimeMs)
        val (ids, xs, ys) = snapshotArrays()
        return TouchEventPacket(
            controlVersion = controlVersion,
            action = MotionEvent.ACTION_DOWN,
            downTime = downTime,
            eventTime = downTime,
            pointerIds = ids,
            normXs = xs,
            normYs = ys,
            movedBeyondSlop = slopUnlocked,
        )
    }

    fun onPointerEvent(
        changes: List<PointerSample>,
        width: Int,
        height: Int,
        eventTimeMs: Long,
    ): List<TouchEventPacket> {
        if (active.isEmpty()) return emptyList()
        if (changes.any { it.canceled }) {
            return listOfNotNull(cancelRemaining(eventTimeMs))
        }
        val out = ArrayList<TouchEventPacket>(4)

        // 0) Determine whether to unlock the dead zone: multi-finger press to unlock immediately; A single finger only unlocks during continuous press (pressed == true) over touchSlop, ignoring capacitor peeling drift at the moment of finger lift
        if (!slopUnlocked) {
            if (changes.any { it.pressed && it.id !in active }) {
                slopUnlocked = true
            } else {
                val primary = changes.firstOrNull { it.id == primaryId }
                if (primary != null && primary.pressed && hypot(primary.x - startX, primary.y - startY) > touchSlop) {
                    slopUnlocked = true
                }
            }
        }

        // 0.5) Once deadzone is unlocked during the press but the ACTION_DOWN has not yet been released, first reissue the ACTION_DOWN at the initial press point, then follow the subsequent movement or multi-finger press
        if (!downFlushed && slopUnlocked) {
            downFlushed = true
            val (dIds, dXs, dYs) = snapshotArrays()
            out += TouchEventPacket(
                controlVersion = controlVersion,
                action = MotionEvent.ACTION_DOWN,
                downTime = downTime,
                eventTime = downTime,
                pointerIds = dIds,
                normXs = dXs,
                normYs = dYs,
                movedBeyondSlop = true,
            )
        }

        // 1) After deadzone unlocked, synchronize the latest coordinates of the on-site contact; When unlocked, the initial coordinates at the time of press remain strictly unchanged
        var anyPressedPositionChanged = false
        if (slopUnlocked) {
            for (c in changes) {
                val existing = active[c.id] ?: continue
                val nx = normalizeTouchCoord(c.x, width)
                val ny = normalizeTouchCoord(c.y, height)
                if (nx != existing.normX || ny != existing.normY) {
                    existing.normX = nx
                    existing.normY = ny
                    if (c.pressed) {
                        anyPressedPositionChanged = true
                    }
                }
            }
        }

        // 2) Newly pressed finger -> ACTION_POINTER_DOWN
        var emittedPointerDown = false
        for (c in changes) {
            if (c.pressed && c.id !in active) {
                val slot = allocSlot() ?: continue
                active[c.id] = ActiveSlot(
                    slot = slot,
                    normX = normalizeTouchCoord(c.x, width),
                    normY = normalizeTouchCoord(c.y, height),
                )
                val idx = indexOfSlot(slot)
                if (idx >= 0 && active.size > 1) {
                    val (ids, xs, ys) = snapshotArrays()
                    val act = MotionEvent.ACTION_POINTER_DOWN or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    out += TouchEventPacket(controlVersion, act, downTime, maxOf(eventTimeMs, downTime), ids, xs, ys, slopUnlocked)
                    emittedPointerDown = true
                }
            }
        }

        // 3) Move event -> ACTION_MOVE (no release within dead zone; The last one point lifts the frame without repeating redundant MOVE intervals at 0ms intervals)
        val presentPressedIds = changes.filter { it.pressed }.mapTo(HashSet()) { it.id }
        if (downFlushed && slopUnlocked && anyPressedPositionChanged && !emittedPointerDown && presentPressedIds.isNotEmpty() && active.isNotEmpty()) {
            val (ids, xs, ys) = snapshotArrays()
            out += TouchEventPacket(
                controlVersion = controlVersion,
                action = MotionEvent.ACTION_MOVE,
                downTime = downTime,
                eventTime = maxOf(eventTimeMs, downTime),
                pointerIds = ids,
                normXs = xs,
                normYs = ys,
                movedBeyondSlop = true,
            )
        }

        // 4) Raised or disappearing fingers -> ACTION_POINTER_UP / ACTION_UP (if DOWN has not been sent and the dead zone has not been crossed, it is sent as an atomic delayed click packet)
        val releasedIds = active.keys.filter { it !in presentPressedIds }
        for (rid in releasedIds) {
            val slotObj = active[rid] ?: continue
            if (active.size > 1) {
                val idx = indexOfSlot(slotObj.slot)
                val (ids, xs, ys) = snapshotArrays()
                active.remove(rid)
                if (idx >= 0 && downFlushed) {
                    val act = MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    out += TouchEventPacket(controlVersion, act, downTime, maxOf(eventTimeMs, downTime), ids, xs, ys, slopUnlocked)
                }
            } else {
                val (ids, xs, ys) = snapshotArrays()
                active.remove(rid)
                if (!downFlushed) {
                    out += TouchEventPacket(
                        controlVersion = controlVersion,
                        action = MotionEvent.ACTION_UP,
                        downTime = downTime,
                        eventTime = maxOf(eventTimeMs, downTime),
                        pointerIds = ids,
                        normXs = xs,
                        normYs = ys,
                        movedBeyondSlop = false,
                        isDeferredTap = true,
                    )
                } else {
                    out += TouchEventPacket(
                        controlVersion = controlVersion,
                        action = MotionEvent.ACTION_UP,
                        downTime = downTime,
                        eventTime = maxOf(eventTimeMs, downTime),
                        pointerIds = ids,
                        normXs = xs,
                        normYs = ys,
                        movedBeyondSlop = slopUnlocked,
                    )
                }
            }
        }

        return out
    }

    fun cancelRemaining(cancelTimeMs: Long): TouchEventPacket? {
        if (active.isEmpty()) return null
        val shouldSendCancel = downFlushed
        val (ids, xs, ys) = snapshotArrays()
        active.clear()
        downFlushed = false
        if (!shouldSendCancel) return null
        return TouchEventPacket(
            controlVersion = controlVersion,
            action = MotionEvent.ACTION_CANCEL,
            downTime = downTime,
            eventTime = maxOf(cancelTimeMs, downTime),
            pointerIds = ids,
            normXs = xs,
            normYs = ys,
            movedBeyondSlop = slopUnlocked,
        )
    }
}

private suspend fun consumeTouchChannel(
    channel: ReceiveChannel<TouchEventPacket>,
    input: PipInput,
    lastHostFocusGainUptimeMs: () -> Long,
) {
    var pending: TouchEventPacket? = null
    var streaming = false
    var gestureActive = false
    var activeVersion = 0L
    var activeDownTime = 0L
    var lastInjectedUpTime = 0L
    var fallbackMoved = false
    val fallbackPoints = ArrayList<Pair<Float, Float>>(32)

    suspend fun inject(packet: TouchEventPacket, action: Int, eventTime: Long): Boolean = input.injectTouch(
        packet.controlVersion, action, activeDownTime, eventTime, packet.pointerIds, packet.normXs, packet.normYs,
    )

    fun addFallbackPoint(packet: TouchEventPacket) {
        fallbackPoints += packet.normXs[0] to packet.normYs[0]
        fallbackMoved = fallbackMoved || packet.movedBeyondSlop
    }

    try {
        while (true) {
            var packet = pending ?: channel.receiveCatching().getOrNull() ?: break
            pending = null
            val action = packet.action and MotionEvent.ACTION_MASK
            // Only merge MOVE gestures of the same gesture, preserving the order of press, raise, and multi-finger changes.
            if (action == MotionEvent.ACTION_MOVE) {
                while (true) {
                    val next = channel.tryReceive().getOrNull() ?: break
                    if (next.action != MotionEvent.ACTION_MOVE || next.controlVersion != packet.controlVersion ||
                        next.downTime != packet.downTime) {
                        pending = next
                        break
                    }
                    packet = next
                }
            }
            if (packet.controlVersion != input.controlVersion) continue

            if (packet.isDeferredTap) {
                // Leave a gap between home screen focus and continuous taps. Count again when waiting for focus to change.
                repeat(2) {
                    val focusGain = lastHostFocusGainUptimeMs()
                    val focusTarget = if (focusGain >= packet.downTime) {
                        (focusGain + POST_FOCUS_GAIN_MARGIN_MS).coerceAtMost(packet.downTime + FOCUS_SETTLE_MAX_MS)
                    } else 0L
                    val gapTarget = if (lastInjectedUpTime > 0L) lastInjectedUpTime + MIN_INTER_GESTURE_GAP_MS else 0L
                    val target = maxOf(packet.downTime + FOCUS_SETTLE_MIN_MS, focusTarget, gapTarget)
                    val wait = (target - SystemClock.uptimeMillis()).coerceAtMost(FOCUS_SETTLE_MAX_MS)
                    if (wait > 0L) delay(wait)
                }
                activeVersion = packet.controlVersion
                activeDownTime = SystemClock.uptimeMillis()
                gestureActive = true
                if (inject(packet, MotionEvent.ACTION_DOWN, activeDownTime)) {
                    delay(TAP_HOLD_MS)
                    val upTime = maxOf(SystemClock.uptimeMillis(), activeDownTime + TAP_HOLD_MS)
                    if (inject(packet, MotionEvent.ACTION_UP, upTime)) lastInjectedUpTime = upTime
                } else {
                    input.tap(packet.controlVersion, packet.normXs[0], packet.normYs[0])
                }
                gestureActive = false
                continue
            }

            if (action != MotionEvent.ACTION_DOWN && (!gestureActive || activeVersion != packet.controlVersion)) continue
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    activeVersion = packet.controlVersion
                    activeDownTime = if (lastInjectedUpTime > 0L && packet.downTime <= lastInjectedUpTime) {
                        maxOf(SystemClock.uptimeMillis(), lastInjectedUpTime)
                    } else packet.downTime
                    gestureActive = true
                    streaming = inject(packet, packet.action, activeDownTime)
                    fallbackPoints.clear()
                    fallbackMoved = false
                    if (!streaming) addFallbackPoint(packet)
                }
                MotionEvent.ACTION_UP -> {
                    if (streaming) {
                        var upTime = maxOf(packet.eventTime, activeDownTime)
                        if (!packet.movedBeyondSlop) {
                            upTime = maxOf(upTime, activeDownTime + MIN_TAP_DURATION_MS)
                            val wait = (upTime - SystemClock.uptimeMillis()).coerceAtMost(MIN_TAP_DURATION_MS)
                            if (wait > 0L) {
                                delay(wait)
                                upTime = maxOf(upTime, SystemClock.uptimeMillis())
                            }
                        }
                        if (inject(packet, packet.action, upTime)) lastInjectedUpTime = upTime
                    } else {
                        addFallbackPoint(packet)
                        if (fallbackMoved) {
                            val duration = (packet.eventTime - packet.downTime).coerceIn(80L, 600L)
                            input.swipe(packet.controlVersion, fallbackPoints, duration)
                        } else {
                            val (x, y) = fallbackPoints.first()
                            input.tap(packet.controlVersion, x, y)
                        }
                    }
                    gestureActive = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (streaming) {
                        input.cancelTouch(activeVersion, activeDownTime)
                        lastInjectedUpTime = SystemClock.uptimeMillis()
                    }
                    gestureActive = false
                }
                else -> {
                    if (streaming) inject(packet, packet.action, maxOf(packet.eventTime, activeDownTime))
                    else if (action == MotionEvent.ACTION_MOVE) addFallbackPoint(packet)
                }
            }
        }
    } finally {
        if (gestureActive) withContext(NonCancellable) { input.cancelTouch(activeVersion, activeDownTime) }
    }
}

/**
 * Virtual screen real-time streaming multi-finger touch modifier (for expanded state [AgentPip]):
 * - Real-time pass-through `DOWN` / [`POINTER_DOWN` / `MOVE` / `POINTER_UP` / [`UP` to [PipInput.injectTouch]];
 * - Resolve cross-screen focus preemption on shared focus systems by combining [StreamTouchTracker] with host window focus listening, and execute touch deadzone clamping,
 *   Ensure a light tap triggers steadily, while retaining zero-delay swiping, in-place long press, and two-finger zoom;
 * - Single coroutine backend preservedly sends and automatically merges backlog `MOVE`, without blocking the main UI thread;
 * - Prompt `ACTION_CANCEL` when gesture interrupts, coroutine cancellations, or component uninstallation are triggered to prevent virtual screen residual presses;
 * - If the underlying assistant has not yet been upgraded and does not support streaming injection, it will automatically and insensibly downgrade to [PipInput.tap] / [[PipInput.swipe].
 */
@Composable
internal fun Modifier.virtualScreenTouch(input: PipInput): Modifier {
    val hostView = LocalView.current
    val lastHostFocusGainUptimeMs = remember { AtomicLong(0L) }
    DisposableEffect(hostView) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                lastHostFocusGainUptimeMs.set(SystemClock.uptimeMillis())
            }
        }
        hostView.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose {
            hostView.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        }
    }

    return this.pointerInput(input) {
        coroutineScope {
            val channel = Channel<TouchEventPacket>(Channel.UNLIMITED)
            val worker = launch(Dispatchers.IO) {
                consumeTouchChannel(
                    channel = channel,
                    input = input,
                    lastHostFocusGainUptimeMs = lastHostFocusGainUptimeMs::get,
                )
            }

            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    if (size.width <= 0 || size.height <= 0) return@awaitEachGesture

                    val tracker = StreamTouchTracker(viewConfiguration.touchSlop, input.controlVersion)
                    val holdStartedAt = SystemClock.uptimeMillis()
                    tracker.onDown(
                        id = down.id.value,
                        x = down.position.x,
                        y = down.position.y,
                        width = size.width,
                        height = size.height,
                        downTimeMs = down.uptimeMillis,
                    )

                    var finishedCleanly = false
                    try {
                        while (tracker.hasActivePointers) {
                            val event = if (!tracker.isDownFlushed) {
                                val elapsed = (SystemClock.uptimeMillis() - holdStartedAt).coerceAtLeast(0L)
                                val remainMs = (HOLD_FLUSH_MS - elapsed).coerceAtLeast(1L)
                                withTimeoutOrNull(remainMs) { awaitPointerEvent() }
                            } else {
                                awaitPointerEvent()
                            }

                            if (event == null) {
                                tracker.flushPendingDown(SystemClock.uptimeMillis())?.let { channel.trySend(it) }
                                continue
                            }

                            if (size.width <= 0 || size.height <= 0) break
                            val changes = event.changes
                            val samples = changes.map { c ->
                                PointerSample(
                                    id = c.id.value,
                                    x = c.position.x,
                                    y = c.position.y,
                                    pressed = c.pressed,
                                    canceled = c.isConsumed,
                                )
                            }
                            changes.forEach { if (!it.isConsumed) it.consume() }
                            val eventTime = changes.maxOfOrNull { it.uptimeMillis } ?: SystemClock.uptimeMillis()

                            val packets = tracker.onPointerEvent(
                                changes = samples,
                                width = size.width,
                                height = size.height,
                                eventTimeMs = eventTime,
                            )

                            for (pkt in packets) {
                                channel.trySend(pkt)
                                val maskedAction = pkt.action and MotionEvent.ACTION_MASK
                                if (maskedAction == MotionEvent.ACTION_UP || maskedAction == MotionEvent.ACTION_CANCEL) {
                                    finishedCleanly = true
                                }
                            }
                            if (samples.any { it.canceled }) {
                                finishedCleanly = true
                                break
                            }
                        }
                    } finally {
                        if (!finishedCleanly && tracker.hasActivePointers) {
                            tracker.cancelRemaining(SystemClock.uptimeMillis())?.let { channel.trySend(it) }
                        }
                    }
                }
            } finally {
                channel.close()
                worker.cancel()
            }
        }
    }
}
