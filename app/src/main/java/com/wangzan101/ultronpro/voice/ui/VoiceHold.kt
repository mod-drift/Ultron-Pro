package com.wangzan101.ultronpro.voice.ui

import android.Manifest
import com.wangzan101.ultronpro.ui.components.UltronProSheet
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.wangzan101.ultronpro.ui.components.appDetailsIntent
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import dev.chrisbanes.haze.HazeState
import com.wangzan101.ultronpro.ui.components.GlassBar
import com.wangzan101.ultronpro.ui.components.GlassBlurSupported
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.floatShadow
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import com.wangzan101.ultronpro.voice.HoldToTalk
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttException
import com.wangzan101.ultronpro.voice.SpeechFailure
import com.wangzan101.ultronpro.voice.VoiceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.ComposerMode
import com.wangzan101.ultronpro.chat.ui.Spinner
import com.wangzan101.ultronpro.settings.ui.models.edit

/**
 * Press and hold to speak in the dialogue input field: gesture on the input box ([holdToTalk]), the entire input field that turns blue when pressed ([VoiceBarCover]),
 * Enter the "hearing" card and "sliding up to send / cancel" tips, unheard of or something like that ([VoiceFloat]),
 * "Not yet" and the description of the recording rights ([VoiceSheetHost]). The state is in [HoldToTalk], which only draws and connects.
 */

/** Press and hold for about this long (milliseconds) to start listening; if not, just click and type. */
private const val HOLD_MS = 300L

/** Counting from the time when the finger is pressed, if it is released less than this time (milliseconds), it will be regarded as an accidental touch and failure to hear clearly. */
private const val MIN_TOTAL_MS = 500L

/** The maximum listening time at one time is this long; the last [COUNTDOWN_MS] card counts down in the lower right corner. */
private const val MAX_MS = 60_000L
private const val COUNTDOWN_MS = 10_000L

/** The "listen" card is not ready: so many fingers are slipped up, and "leave the undefeated" is the "cancellation." */
private val CancelLift = 80.dp

/** The finger is so much to slide up, it's "Leave and Send" in the "Hear" card; the thumb doesn't just go out. */
private val SendLift = 32.dp

/** Where the finger lands when releasing: cancel, send directly, or neither (fill the words into the input box). */
internal enum class VoiceAim { Fill, Send, Cancel }

/**
 * Press the drop point of the finger when you speak.[finger] and [card]("Hearing" card.)It's all a root layout.,[upPx] How much has been moved up from the bottom of the press.
 * When the card has not been arranged (empty), only the upward sliding distance is still looked at: if it exceeds [cancelLiftPx], it is cancelled.
 * The following is a copy of the article: the finger above the card is cancelled (the small capsule "Slide Up" sending / cancelled); the slide on the card is sent directly;
 * The rest (still on the input field, or between the card and the input field) is filled in the input box. Looking only in portrait orientation, the card is almost as wide as the screen.
 */
internal fun voiceAim(finger: Offset, card: Rect, upPx: Float, cancelLiftPx: Float, sendLiftPx: Float): VoiceAim = when {
    card.isEmpty -> if (upPx > cancelLiftPx) VoiceAim.Cancel else VoiceAim.Fill
    finger.y < card.top -> VoiceAim.Cancel
    finger.y <= card.bottom && upPx > sendLiftPx -> VoiceAim.Send
    else -> VoiceAim.Fill
}

/** Bottom elastic layer: Which description. */
internal sealed interface VoiceSheet {
    data object Permission : VoiceSheet
    /** Sound recordings are allowed, and recognition services still say that they have no rights or that they are not recorded in error: the system's overall microphone switch and authority management, or are occupied by other applications. */
    data object MicBlocked : VoiceSheet
    data class Unavailable(val why: SpeechEngineSpec.Why) : VoiceSheet
    /** The recording is missing from the recognition service (another application), not from ULTRON-PRO:, which is the settings page that "go set" opens. */
    data class ServicePermission(val service: com.wangzan101.ultronpro.voice.SpeechServiceTarget) : VoiceSheet
}

/**
 * Pressing words: the dark, still light. The [maxLines] line is ticking the whole line
 * The latest words are always visible. The input box is shared with the suspended capsule.
 */
@Composable
internal fun HeardText(stable: String, tail: String, style: androidx.compose.ui.text.TextStyle, maxLines: Int, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val (shownStable, shownTail) = remember(stable, tail, width, style, maxLines) {
            VoiceCopy.fitHeard(stable, tail) { st, tl ->
                measurer.measure(
                    androidx.compose.ui.text.AnnotatedString(st + tl), style,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = width.coerceAtLeast(1)),
                ).lineCount <= maxLines
            }
        }
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.ink)) { append(shownStable) }
                withStyle(SpanStyle(color = c.ink2)) { append(shownTail) }
            },
            Modifier.fillMaxWidth(), style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The one that failed to identify the user: the link is "document damage" ([OnDeviceSttException.Kind.Corrupt]) which says "speak packages are damaged, please download them again"
 * Timeout, insufficient memory, error decoded ([OnDeviceSttException.Kind.Failed]), cancellation, release of models, inability to read lists, etc., are not useful for re-downloading, but simply say "offline recognition failed, please try again".
 */
internal fun onDeviceFailureText(error: VoiceModelError.OnDeviceFailed): Int {
    val corrupt = generateSequence<Throwable>(error) { it.cause }.take(8)
        .any { it is OnDeviceSttException && it.kind == OnDeviceSttException.Kind.Corrupt }
    return if (corrupt) R.string.voice_pack_corrupt_error else R.string.voice_on_device_failed
}

/** Press and hold the text you want on the interface when speaking; do not touch the interface, just test directly. */
internal object VoiceCopy {
    /** At the end of a sentence: disconnect after these punctuation points. */
    private val sentenceEnd = setOf('。', '！', '？', '；', '!', '?', ';', '.', '…', '\n')

    /**
     * Too many words were pressed and too many words were put in the cards: the whole sentence that had been completed was removed from the front (the end of the [stable], the question mark, etc.), and the words "..." were added to the front
     * Leave the last few sentences and the one you are still saying [tail]; if you can’t put down the sentence you are still saying, leave the end of it. [fits] Measure whether a word (fixed, still changing) can fit.
     * Only the display is changed, the text handed over remains unchanged.
     */
    fun fitHeard(stable: String, tail: String, fits: (String, String) -> Boolean): Pair<String, String> {
        if (fits(stable, tail)) return stable to tail
        val cuts = stable.indices.filter { stable[it] in sentenceEnd && it + 1 < stable.length }.map { it + 1 }
        for (cut in cuts) {
            val rest = ELLIPSIS + stable.substring(cut).trimStart()
            if (fits(rest, tail)) return rest to tail
        }
        if (fits(ELLIPSIS, tail)) return ELLIPSIS to tail
        // And the one you're talking about is you can't put it down: the last one you can put down
        var lo = 0
        var hi = tail.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (fits(ELLIPSIS, tail.takeLast(mid))) lo = mid else hi = mid - 1
        }
        return ELLIPSIS to tail.takeLast(lo)
    }

    private const val ELLIPSIS = "…"

    /** The small label on the top of the card: which text to use. */
    fun engine(spec: SpeechEngineSpec): String = when (spec) {
        is SpeechEngineSpec.Doubao -> tr(R.string.speech_doubao_model)
        is SpeechEngineSpec.FunAsr -> tr(R.string.speech_funasr_model)
        is SpeechEngineSpec.Bailian -> spec.model
        is SpeechEngineSpec.System -> tr(if (spec.onDevice) R.string.voice_engine_phone_offline else R.string.voice_engine_phone)
        is SpeechEngineSpec.Provider -> spec.model
        is SpeechEngineSpec.Vendor -> spec.model
        is SpeechEngineSpec.OnDevice -> tr(R.string.voice_engine_on_device)
        is SpeechEngineSpec.Unavailable -> ""
    }

    /** The sentence above the input field when it fails; permissions and engines cannot be used. Normally go to the description pop-up layer. Here is only one sentence to give the bottom line. */
    fun failure(why: SpeechFailure): String = when (why) {
        SpeechFailure.Busy -> tr(R.string.voice_busy)
        SpeechFailure.Network -> tr(R.string.voice_network)
        SpeechFailure.MicUnavailable, SpeechFailure.AudioError -> tr(R.string.voice_mic_unavailable)
        is SpeechFailure.Provider -> when (why.error) {
            // The voice bag is not loaded: the same sentence as "needs to download" when you cannot open a meeting
            is VoiceModelError.PackMissing -> unavailable(SpeechEngineSpec.Why.VoicePackMissing)
            // The machine failed to recognize: say what to do, not to reveal the reason for the English (only if the document is broken will it be downloaded again)
            is VoiceModelError.OnDeviceFailed -> tr(onDeviceFailureText(why.error))
            // The service provider's error follows the description of the error in the model (scale, Key, no model found...)
            else -> tr(R.string.voice_provider_failed, why.error.message.orEmpty())
        }
        SpeechFailure.NoPermission -> tr(R.string.voice_permission_title)
        is SpeechFailure.ServiceNoPermission -> tr(R.string.voice_service_permission_title)
        is SpeechFailure.Unavailable -> tr(R.string.voice_unavailable_title)
    }

    val NO_MATCH get() = tr(R.string.voice_no_match)

    fun unavailable(why: SpeechEngineSpec.Why): String = when (why) {
        SpeechEngineSpec.Why.DoubaoNotConfigured -> tr(R.string.speech_doubao_missing)
        SpeechEngineSpec.Why.BailianNotConfigured -> tr(R.string.speech_bailian_missing)
        SpeechEngineSpec.Why.NoSystemNoModel -> tr(R.string.voice_unavailable_no_engine)
        SpeechEngineSpec.Why.SystemGone -> tr(R.string.voice_unavailable_system_gone)
        SpeechEngineSpec.Why.SystemNoResponse -> tr(R.string.voice_unavailable_system_silent)
        SpeechEngineSpec.Why.SystemFailed -> tr(R.string.voice_unavailable_system_failed)
        SpeechEngineSpec.Why.ProviderGone -> tr(R.string.voice_unavailable_provider_gone)
        SpeechEngineSpec.Why.Off -> tr(R.string.voice_unavailable_off)
        SpeechEngineSpec.Why.VoicePackMissing -> tr(R.string.voice_unavailable_pack_missing)
        SpeechEngineSpec.Why.OnDeviceUnsupported -> tr(R.string.voice_unavailable_on_device_unsupported)
    }

    /** Whether to download offline speech packages in the "not yet": no identification, no self-portrait recognition, no voice bags of choice. */
    fun offersVoicePacks(why: SpeechEngineSpec.Why): Boolean = when (why) {
        SpeechEngineSpec.Why.NoSystemNoModel, SpeechEngineSpec.Why.SystemNoResponse, SpeechEngineSpec.Why.VoicePackMissing -> true
        else -> false
    }

    /** Countdown to the last ten seconds; null if still early. */
    fun countdown(elapsedMs: Long): String? {
        val left = MAX_MS - elapsedMs
        if (left > COUNTDOWN_MS) return null
        return tr(R.string.voice_left, ((left + 999) / 1000).toInt().coerceAtLeast(0))
    }
}

/**
 * The interface status of speaking when the input field is pressed once: whether the finger is still pressed ([holding]), the engine label on the card, the pop-up layer and the light prompt.
 * Opening a session, transferring events, and finishing are all left to [hold].
 */
@Stable
internal class VoiceHold(private val voice: VoiceSource, private val scope: CoroutineScope) {
    // Too short. Press your finger for less than half a second: HOLD_MS at first. The status machine counts the rest
    val hold = HoldToTalk(clock = SystemClock::elapsedRealtime, maxMs = MAX_MS, minMs = MIN_TOTAL_MS - HOLD_MS)

    /** The engine is currently unavailable (the identification service is not responding/no service provider is configured). The gesture enters the voice process as usual (begin to play the explanation page). This only determines whether clicking on the microphone prompts or directly plays the explanation. */
    internal val engineUsable: Boolean get() = voice.spec() !is SpeechEngineSpec.Unavailable

    /** Engines are not available when you click the microphone: the "not yet able to enter" brochure (cause + to choose the engine path), is not available or is dead. */
    fun explainUnavailable() {
        toast = null
        (voice.spec() as? SpeechEngineSpec.Unavailable)?.let { sheet = VoiceSheet.Unavailable(it.why) }
    }

    /** The finger has not been removed after long pressing to start. */
    var holding by mutableStateOf(false)
        private set
    var engine by mutableStateOf("")
        private set
    var sheet by mutableStateOf<VoiceSheet?>(null)
    var toast by mutableStateOf<String?>(null)

    /** Returns true if there is recording permission; if there is no recording permission, ask for it (or play the explanation) and return false, and it will not start this time. Installed by the interface (requires Activity). */
    internal var ensureMic: () -> Boolean = { true }
    internal var haptic: () -> Unit = {}
    private var collector: Job? = null

    /**
     * The card is in the root layout, and is printed in the form
     * If you press and hold again at this time, the card will not move and will not be reported again.
     */
    internal var cardAt = Rect.Zero
    /** Caller only "Leave Send" when it can be sent directly; the finger is also filled in the input box when it cannot be used. */
    internal var canSend = false

    /**
     * Long press the time: first check whether it can be used and whether there is permission, then start listening.
     * You can also press it again if the previous section is still being transferred after being released (the service provider is stuck, or the built-in recognition is at the end): the previous section is no longer needed and can be canceled by [HoldToTalk.press].
     */
    fun begin() {
        if (holding) return
        toast = null
        hold.reset()
        val spec = voice.spec()
        if (spec is SpeechEngineSpec.Unavailable) {
            sheet = VoiceSheet.Unavailable(spec.why)
            return
        }
        if (!ensureMic()) return
        haptic()
        val session = voice.start()
        engine = VoiceCopy.engine(spec)
        hold.press(session)
        holding = true
        collector?.cancel()
        collector = scope.launch { session.events.collect { hold.onEvent(it) } }
    }

    /** The finger moved to [finger] in the root layout, which is up from where it was pressed. [upPx]: Calculate the landing point and tell the state machine. */
    fun move(finger: Offset, upPx: Float, cancelLiftPx: Float, sendLiftPx: Float) {
        if (!holding) return
        val aim = voiceAim(finger, cardAt, upPx, cancelLiftPx, sendLiftPx)
        hold.aim(cancel = aim == VoiceAim.Cancel, send = aim == VoiceAim.Send && canSend)
    }

    /** Finger leaves: handed over to the state machine (cancel, send directly, too short, end). */
    fun end() {
        if (!holding) return
        holding = false
        hold.release()
    }

    /** Gestures are interrupted, leaving the page, switching screens, and the App goes to the background: This section is no longer needed. */
    fun abort() {
        holding = false
        hold.dispose()
        collector?.cancel()
        collector = null
    }
}

private val IdleState = MutableStateFlow<HoldToTalk.State>(HoldToTalk.State.Idle)

/**
 * Enter the [VoiceHold] that you want in the column; no [voice] or when you choose "no" in the settings, null (the input box can only be typed).
 * The completed text is given to [onText]; the release is given to [onSend] when it is "dismissed" and sent directly. No [onSend] is "dismissed" when it is not available.
 */
@Composable
internal fun rememberVoiceHold(voice: VoiceSource?, onText: (String) -> Unit, onSend: ((String) -> Unit)? = null): VoiceHold? {
    val off = remember(voice) {
        val spec = voice?.spec()
        voice == null || (spec is SpeechEngineSpec.Unavailable && spec.why == SpeechEngineSpec.Why.Off)
    }
    val scope = rememberCoroutineScope()
    val vh = remember(voice, off) { if (off || voice == null) null else VoiceHold(voice, scope) } ?: return null
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        MicDenial.InputBar.record(context, denied = !granted)
    }
    vh.haptic = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    vh.canSend = onSend != null
    vh.ensureMic = {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) true
        else {
            // First hold-down requires permission; when rejected and the system is out of frame, change to a description + go to the system settings
            if (MicDenial.InputBar.blocked(context)) vh.sheet = VoiceSheet.Permission else launcher.launch(Manifest.permission.RECORD_AUDIO)
            false
        }
    }
    val state by vh.hold.state.collectAsState()
    LaunchedEffect(state) {
        when (val s = state) {
            is HoldToTalk.State.Done -> {
                if (s.send && onSend != null) onSend(s.text) else onText(s.text)
                vh.hold.reset()
            }
            is HoldToTalk.State.Problem -> {
                when (val why = s.why) {
                    null -> vh.toast = VoiceCopy.NO_MATCH
                    is SpeechFailure.Unavailable -> vh.sheet = VoiceSheet.Unavailable(why.why)
                    // The recording permissions have not been given: the old bomb system frame or "set" has been given
                    // Play another description (systemic microphone switch, privileges management). Other cases where microphones fail to rise may be occupied as indicated in the previous paragraph
                    // It turns out the ID service has no recording rights: it says it, and it takes the user to its settings page (the access page for ULTRON-PRO means the wrong place)
                    is SpeechFailure.ServiceNoPermission -> vh.sheet = VoiceSheet.ServicePermission(why.service)
                    SpeechFailure.NoPermission -> if (vh.ensureMic()) vh.sheet = VoiceSheet.MicBlocked
                    SpeechFailure.AudioError -> vh.sheet = VoiceSheet.MicBlocked
                    else -> vh.toast = VoiceCopy.failure(why)
                }
                vh.hold.reset()
            }
            else -> Unit
        }
    }
    // Pushing through the interface: time, to 60
    val listening = state is HoldToTalk.State.Listening
    LaunchedEffect(listening) {
        while (listening) {
            delay(100)
            vh.hold.tick()
        }
    }
    LaunchedEffect(vh.toast) {
        val t = vh.toast ?: return@LaunchedEffect
        delay(if (t == VoiceCopy.NO_MATCH) 2_000 else 3_500)
        vh.toast = null
    }
    // Get out of the page, turn, App to the backstage: drop the part that's talking about
    LifecycleStartEffect(vh) { onStopOrDispose { vh.abort() } }
    return vh
}

/** [vh] The current state; without [vh] it is always normal. */
@Composable
internal fun voiceState(vh: VoiceHold?): HoldToTalk.State = (vh?.hold?.state ?: IdleState).collectAsState().value

/**
 * Gestures covering the unfocused input box: Click to continue typing ([onTap] focuses on playing the keyboard), press and hold for about 0.3 seconds to start listening,
 * Pushing up the "hearing" card is directly sent, skiing through the card is cancelled (see [voiceAim]), and release to the status machine.
 */
@Composable
internal fun Modifier.holdToTalk(vh: VoiceHold, onTap: () -> Unit): Modifier {
    val density = LocalDensity.current
    val cancelLift = with(density) { CancelLift.toPx() }
    val sendLift = with(density) { SendLift.toPx() }
    // The sign is in the root layout: the finger coordinates are relative to it, the card is in the root layout
    val origin = remember { arrayOf(Offset.Zero) }
    return onGloballyPositioned { origin[0] = it.positionInRoot() }.pointerInput(vh, cancelLift, sendLift) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            // true: click; false: if the finger moves or disappears, it is not counted as ours; null: start listening when the finger is full - if the engine is not available, the description page will be played by begin, and the function entrance will not disappear
            val tapped = withTimeoutOrNull<Boolean>(HOLD_MS) {
                var result: Boolean? = null
                while (result == null) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    result = when {
                        ch == null -> false
                        !ch.pressed -> { ch.consume(); true }
                        (ch.position - down.position).getDistance() > viewConfiguration.touchSlop -> false
                        else -> null
                    }
                }
                result
            }
            when (tapped) {
                true -> { onTap(); return@awaitEachGesture }
                false -> return@awaitEachGesture
                null -> Unit
            }
            vh.begin()
            if (!vh.holding) {
                // No: the frame of the instruction page / has been inserted. If you have pressed, you keep the instructions page — this is the path where the user finds the voice entry and is taken to set it;
                // If you let go in less than half a second, you still click back: close the description page, treat it as a click, no gestures
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!ch.pressed) {
                        ch.consume()
                        if (ch.uptimeMillis - down.uptimeMillis < MIN_TOTAL_MS) { vh.sheet = null; onTap() }
                        return@awaitEachGesture
                    }
                    ch.consume()
                }
            }
            var ended = false
            try {
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    if (ch == null || !ch.pressed) {
                        ch?.consume()
                        ended = true
                        vh.end()
                        // Too short (mostly to press): the status machine is canceled as if it was not heard, here is the spot to press -- the button to open /, no gestures
                        if (ch != null && ch.uptimeMillis - down.uptimeMillis < MIN_TOTAL_MS) onTap()
                        break
                    }
                    ch.consume()
                    vh.move(origin[0] + ch.position, down.position.y - ch.position.y, cancelLift, sendLift)
                }
            } finally {
                if (!ended) vh.abort()
            }
        }
    }
}

/** Press the whole input bar to blueen (red on top slide to cancel, green on slide into card to send directly), intermediate wave shape and "Leak Fill"; covered in glass input bar. */
@Composable
internal fun VoiceBarCover(vh: VoiceHold, state: HoldToTalk.State, reduceMotion: Boolean, modifier: Modifier = Modifier) {
    val s = state as? HoldToTalk.State.Listening
    if (!vh.holding || s == null) return
    val c = UltronProTheme.colors
    val label = when {
        s.cancelArmed -> stringResource(R.string.voice_release_cancel)
        s.sendArmed -> stringResource(R.string.voice_release_send)
        s.live -> stringResource(R.string.voice_release_fill)
        else -> stringResource(R.string.voice_release_convert)
    }
    Row(
        modifier.clip(CircleShape).background(aimTone(s, c.accent)).testTag("voice-bar"),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VoiceWave(s.level, flat = s.cancelArmed, reduceMotion = reduceMotion, color = c.onAccent)
        Text(label, style = BarLabel, color = c.onAccent, maxLines = 1)
    }
}

/** Wave: 14 root strips, follow the volume, and turn off the animation only with the volume, not with the floor. The input bar and the chat panel of the suspended capsule share. */
@Composable
internal fun VoiceWave(level: Float, flat: Boolean, reduceMotion: Boolean, color: Color) {
    val loud by animateFloatAsState(if (flat) 0f else level.coerceIn(0f, 1f), if (reduceMotion) snap() else tween(120), label = "wave-level")
    val phase = if (reduceMotion || flat) 0f else rememberInfiniteTransition(label = "wave").animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart), label = "wave-phase",
    ).value
    Row(Modifier.height(22.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(WAVE_BARS) { k ->
            val peak = 8f + kotlin.math.abs(kotlin.math.sin(k * 1.7f)) * 14f
            val swing = if (reduceMotion) 1f else 0.55f + 0.45f * kotlin.math.sin(phase + k * 0.9f)
            val h = if (flat) 4f else 5f + (peak - 5f) * (0.25f + 0.75f * loud) * swing
            Box(Modifier.width(3.dp).height(h.dp).background(color, UltronProShapes.Micro))
        }
    }
}

private const val WAVE_BARS = 14

/**
 * The layer that floats above the input field does not occupy the layout (place it in front of the input field, calculate the height as 0, and draw upward):
 * The "Slide Up" button, "Send / Cancel" tip, "Hearing" card, and a little tip like that.
 * [title] is the top of the card (normally "hearing" and "interrupted" when the mission runs).
 */
@Composable
internal fun VoiceFloat(vh: VoiceHold, state: HoldToTalk.State, title: String, haze: HazeState?, reduceMotion: Boolean) {
    val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
    val listening = state as? HoldToTalk.State.Listening
    // The cartoons that were collected were also written about the last moment
    val last = remember { arrayOfNulls<HoldToTalk.State.Listening>(1) }
    if (listening != null) last[0] = listening
    Box(
        Modifier.fillMaxWidth().layout { m, cons ->
            val p = m.measure(cons.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            layout(cons.maxWidth, 0) { p.place(0, -p.height - gap) }
        },
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val armed = listening?.cancelArmed == true
            AnimatedVisibility(vh.holding && listening != null, enter = fadeIn(tween(if (reduceMotion) 0 else 200)), exit = fadeOut(tween(if (reduceMotion) 0 else 150))) {
                CancelHint(armed, Modifier.padding(bottom = 14.dp))
            }
            AnimatedVisibility(
                listening != null,
                enter = if (reduceMotion) fadeIn(snap()) else
                    fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 12 } + scaleIn(tween(200), initialScale = 0.98f),
                exit = fadeOut(tween(if (reduceMotion) 0 else 150)),
            ) {
                last[0]?.let { ListenCard(it, title, vh.engine, haze) { at -> vh.cardAt = at } }
            }
            val toast = vh.toast
            if (toast != null && listening == null) VoiceToast(toast)
        }
    }
}

/** The little capsule "Slide Up" sent / canceled: Slide up the card is sent, slide through the card here is cancelled; slide here red "Leave Undo." */
@Composable
private fun CancelHint(armed: Boolean, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val shape = UltronProShapes.Card
    Row(
        modifier.floatShadow(c, shape).background(if (armed) c.bad else c.surface, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp).testTag("voice-cancel-hint"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val fg = if (armed) c.onAccent else c.ink2
        Icon(UltronProIcons.Up, null, Modifier.size(15.dp), tint = fg)
        Text(stringResource(if (armed) R.string.voice_release_cancel else R.string.voice_slide_send_cancel), style = HintText, color = fg)
    }
}

/**
 * (a) A "hearing" card: a red dot (on record), to whom, which transword, when; intermediate, real-time words (a few words may change at the end);
 * The bottom says what will happen after you release it, and the last ten seconds will count down. When you slide up to cancel, the word is crossed out and the border turns red; when you slide into the card to send it directly, the border turns green.
 * After arranging the layout, hand your position in the root layout to [onPlaced] (if your finger falls on the card, it will be sent directly).
 */
@Composable
private fun ListenCard(
    s: HoldToTalk.State.Listening, title: String, engine: String, haze: HazeState?, onPlaced: (Rect) -> Unit,
) {
    val c = UltronProTheme.colors
    val shape = RoundedCornerShape(UltronProRadius.Bubble)
    GlassBar(
        Modifier.fillMaxWidth().testTag("voice-listen").onGloballyPositioned { onPlaced(it.boundsInRoot()) }
            .then(if (s.cancelArmed || s.sendArmed) Modifier.border(1.5.dp, aimTone(s, c.accent), shape) else Modifier),
        haze, shape,
    ) {
        Column(Modifier.weight(1f).padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecDot(s)
                Text(title, Modifier.weight(1f, fill = false), style = HeadText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (engine.isNotEmpty()) {
                    Text(
                        engine, Modifier.background(c.fill, UltronProShapes.Tile).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = ChipText, color = c.ink2, maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(ChatCopy.clock(s.elapsedMs), style = TimeText, color = c.ink3)
            }
            val heard = s.stable + s.tail
            val style = if (s.cancelArmed) ListenText.copy(textDecoration = TextDecoration.LineThrough) else ListenText
            val modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 54.dp).alpha(if (s.cancelArmed) 0.4f else 1f)
            if (heard.isEmpty()) {
                Text(
                    stringResource(if (s.live) R.string.voice_say_now else R.string.voice_recording), modifier,
                    style = style, color = c.ink3, maxLines = 6, overflow = TextOverflow.Ellipsis,
                )
            } else {
                HeardText(s.stable, s.tail, style, maxLines = 6, modifier)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(
                    stringResource(if (s.live) R.string.voice_foot_live else R.string.voice_foot_convert),
                    Modifier.weight(1f), style = FootText, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (!s.unlimited) VoiceCopy.countdown(s.elapsedMs)?.let { Text(it, style = FootText, color = c.warn) }
            }
        }
    }
}

/** The point on the top of the card: blue circles outward when recording; turns red when canceling, green when sent directly, but does not move. */
@Composable
private fun RecDot(s: HoldToTalk.State.Listening) {
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    val armed = s.cancelArmed || s.sendArmed
    val halo = if (armed || reduce) 0f else rememberInfiniteTransition(label = "rec").animateFloat(
        0f, 1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "rec-halo",
    ).value
    val dot = aimTone(s, c.accent)
    val soft = c.accentSoft
    Box(
        Modifier.size(8.dp).drawBehind {
            if (halo > 0f) drawCircle(soft, radius = size.minDimension / 2 + 5.dp.toPx() * halo)
            drawCircle(dot)
        },
    )
}

/** The color of the drop point: cancel red, send green directly, and the rest [idle]. The input field, card border and points on the card share the same style, and cancel a style. */
@Composable
private fun aimTone(s: HoldToTalk.State.Listening, idle: Color): Color {
    val c = UltronProTheme.colors
    return when {
        s.cancelArmed -> c.bad
        s.sendArmed -> c.ok
        else -> idle
    }
}

/** A light reminder above the input field (didn’t hear clearly, recognition service is busy...) will disappear after a while. */
@Composable
private fun VoiceToast(text: String) {
    val c = UltronProTheme.colors
    Text(
        text,
        Modifier.background(c.ink.copy(alpha = 0.88f), UltronProShapes.Card).padding(horizontal = 16.dp, vertical = 9.dp).testTag("voice-toast"),
        style = ToastText, color = c.bg, maxLines = 2,
    )
}

/** The service provider is loose and turning: the input box is being rotated and the "transtext..." is being added. */
@Composable
internal fun VoiceConverting(modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    Row(modifier.testTag("voice-converting"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Spinner(Modifier.size(13.dp), spinning = !UltronProTheme.reduceMotion, track = c.accentSoft, head = c.accent)
        Text(stringResource(R.string.voice_converting), style = UltronProType.Body, color = c.ink2, maxLines = 1)
    }
}

/** Able to press and hold the gray text when speaking: left aligned, consistent with the cursor position (the first identity in this line is the text box). */
@Composable
internal fun VoicePlaceholder(mode: ComposerMode, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    Row(modifier.fillMaxWidth()) {
        Text(ChatCopy.voicePlaceholder(mode), style = UltronProType.Body, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** When pressing to speak, the dialogue content becomes blurred and faded, focusing on the card; Android 12 and below only fades. */
@Composable
internal fun Modifier.voiceDim(on: Boolean, reduceMotion: Boolean): Modifier {
    val p by animateFloatAsState(if (on) 1f else 0f, if (reduceMotion) snap() else tween(250), label = "voice-dim")
    if (p == 0f) return this
    return graphicsLayer {
        alpha = 1f - 0.55f * p
        if (GlassBlurSupported) {
            val r = 1.5.dp.toPx() * p
            renderEffect = if (r >= 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
        }
    }
}

/** "Not yet able to enter voice" ( "to select" to select text) and the description of the audio permission ( "to set" the permission page for ULTRON-PRO in the system). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceSheetHost(
    vh: VoiceHold,
    onPickSpeech: () -> Unit,
    onOpenVoicePacks: () -> Unit = {},
    /** The device has no offline voice packs (no downloading offline voice packs); null is looking at the voice bag environment in App. The test is changed. */
    voicePacksAvailable: (() -> Boolean)? = null,
) {
    val sheet = vh.sheet ?: return
    val c = UltronProTheme.colors
    val context = LocalContext.current
    val packsHere = remember(sheet) {
        (sheet as? VoiceSheet.Unavailable)?.let { VoiceCopy.offersVoicePacks(it.why) } == true &&
            (voicePacksAvailable?.invoke() ?: VoiceModelEnvironment.get(context).hasRunnableVoicePacks())
    }
    // The voice pack is missing: the main button is downloading; the other engine is missing, and one more is below
    val packFirst = packsHere && (sheet as VoiceSheet.Unavailable).why == SpeechEngineSpec.Why.VoicePackMissing
    val title: String
    val body: String
    val action: String
    val go: () -> Unit
    when (sheet) {
        is VoiceSheet.Unavailable -> {
            title = stringResource(R.string.voice_unavailable_title)
            body = VoiceCopy.unavailable(sheet.why)
            action = stringResource(if (packFirst) R.string.voice_go_voice_packs else R.string.voice_go_pick)
            go = if (packFirst) onOpenVoicePacks else onPickSpeech
        }
        is VoiceSheet.ServicePermission -> {
            val service = sheet.service
            title = stringResource(R.string.voice_service_permission_title)
            body = stringResource(R.string.voice_service_permission_body, service.label)
            action = stringResource(R.string.voice_permission_open)
            // ULTRON-PRO cannot apply for permission for other applications, but only bring the user to its settings page. When you return, you do not re-record it: try again next time you hold down.
            // When this page is not open (some systems do not allow details of certain applications) tell users where to look for it
            go = {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", service.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: RuntimeException) {
                    vh.toast = tr(R.string.voice_service_settings_failed, service.label)
                }
            }
        }
        VoiceSheet.Permission, VoiceSheet.MicBlocked -> {
            val blocked = sheet == VoiceSheet.MicBlocked
            title = stringResource(if (blocked) R.string.voice_mic_blocked_title else R.string.voice_permission_title)
            body = stringResource(if (blocked) R.string.voice_mic_blocked_body else R.string.voice_permission_body)
            action = stringResource(R.string.voice_permission_open)
            go = {
                context.startActivity(appDetailsIntent(context))
            }
        }
    }
    UltronProSheet(
        onDismissRequest = { vh.sheet = null },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 18.dp).testTag("voice-sheet")) {
            Text(title, style = UltronProType.Title, color = c.ink)
            Text(body, Modifier.padding(top = 8.dp), style = SheetBody, color = c.ink2)
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UltronProButton(stringResource(R.string.ok_got_it), { vh.sheet = null }, Modifier.weight(1f), kind = ButtonKind.Tonal, size = ButtonSize.Medium)
                UltronProButton(action, { vh.sheet = null; go() }, Modifier.weight(1f), size = ButtonSize.Medium)
            }
            if (packsHere && !packFirst) {
                UltronProButton(
                    stringResource(R.string.voice_go_voice_packs),
                    { vh.sheet = null; onOpenVoicePacks() },
                    Modifier.fillMaxWidth().padding(top = 10.dp).testTag("voice-sheet-voice-packs"),
                    kind = ButtonKind.Tonal,
                    size = ButtonSize.Medium,
                )
            }
        }
    }
}

private val BarLabel = UltronProType.Value.copy(fontWeight = FontWeight.Medium)
private val HintText = UltronProType.Label
private val HeadText = UltronProType.Hint
private val ChipText = UltronProType.Micro
private val TimeText = UltronProType.Hint.copy(fontFeatureSettings = "tnum")
private val ListenText = UltronProType.Title
private val FootText = UltronProType.Hint
private val ToastText = UltronProType.Caption
private val SheetBody = UltronProType.Body
