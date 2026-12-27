package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailureReason
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.ui.components.keepsKeyboard
import com.wangzan101.ultronpro.ui.components.pageBackground
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import dev.chrisbanes.haze.HazeState
import com.wangzan101.ultronpro.ui.components.GlassBar
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.voice.HoldToTalk
import com.wangzan101.ultronpro.voice.VoiceSource
import com.wangzan101.ultronpro.i18n.trPlural
import com.wangzan101.ultronpro.voice.ui.VoiceBarCover
import com.wangzan101.ultronpro.voice.ui.VoiceConverting
import com.wangzan101.ultronpro.voice.ui.VoiceFloat
import com.wangzan101.ultronpro.voice.ui.VoicePlaceholder
import com.wangzan101.ultronpro.voice.ui.VoiceSheetHost
import com.wangzan101.ultronpro.voice.ui.holdToTalk
import com.wangzan101.ultronpro.voice.ui.rememberVoiceHold
import com.wangzan101.ultronpro.voice.ui.voiceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Glass capsule input bar: left side with "+", right side to send (grayed out when no content is available); Tasks have an extra stop while running, and supplementary messages are first placed above the input bar.
 * Chat Front Desk: Tasks handled by the front desk are drawn below the round in the conversation ([deskTaskCards]); When the card rolls out of the screen, a line above the input bar prompts ([DeskPill]), so the input bar does not get busy due to background tasks.
 * Press "+" to open the function panel ([onPlus], the dialog page displays a list rising from the bottom). Attachments to be sent are listed in a row above the input bar ([PendingTray]).
 */
@Composable
internal fun Composer(
    modifier: Modifier,
    text: String,
    onText: (String) -> Unit,
    mode: ComposerMode,
    hasHistory: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    /** The front desk is replying or sending something still running: just like [ComposerMode.Busy], when there is no message, the right side is stopped. */
    working: Boolean = false,
    /** This dialogue is clearly queued and the next item hasn't started yet. */
    queued: List<com.wangzan101.ultronpro.task.QueuedFollowUp> = emptyList(),
    onQueueActions: (com.wangzan101.ultronpro.task.QueuedFollowUp) -> Unit = {},
    onCancelQueued: (String) -> Unit = {},
    onEditQueued: (String) -> Unit = {},
    onStartQueued: () -> Unit = {},
    /** When the sandbox is ready, there is a "+"; Open it to the function panel. */
    onPlus: (() -> Unit)? = null,
    /** Attachments are enabled but cannot be added at this moment: "+" is still there, just click to give a prompt. */
    attachBlocked: Boolean = false,
    attachments: List<PendingAttachment> = emptyList(),
    importing: Boolean = false,
    rejected: List<AttachmentFailure> = emptyList(),
    overLimit: Int = 0,
    onRemove: (String) -> Unit = {},
    onDismissRejected: () -> Unit = {},
    /** The main model entry for this dialog above the input box. */
    /** The list of pending references above the input box; Each line is a small one, × remove it, and write a comment on the bottom line. */
    quote: QuoteMessage.Quotes? = null,
    onRemoveQuote: (Int) -> Unit = {},
    onNoteQuote: (Int, String) -> Unit = { _, _ -> },
    /** Active in-place message edit session, if any. */
    editing: EditingMessage? = null,
    onCancelEdit: () -> Unit = {},
    /** This dialog selects the small label next to the "+" when selecting the model separately; Not displayed when using the default model. */
    mainModel: MainModelUi = MainModelUi(),
    onMainModel: () -> Unit = {},
    onResetMainModel: () -> Unit = {},
    editRequest: Int = 0,
    /** The screen of the content layer behind the input bar; When null, the input field is not blurred and uses an opaque background. */
    haze: HazeState? = null,
    reduceMotion: Boolean = false,
    /** Input box focus on state changes: An example of an empty dialogue synchronizes with it, without waiting for the keyboard animation to finish. */
    onFieldFocusChanged: (Boolean) -> Unit = {},
    /** Hold down and speak to start a conversation here; When null, the input box can only be typed. */
    voice: VoiceSource? = null,
    /** The words that have been spoken; The caller appends it after an existing word and does not send it automatically. */
    onVoiceText: (String) -> Unit = {},
    /** Release the word spoken on the "Listen" card ("Release Send Off"): The caller immediately sends it after the existing word. When not given, there is no "release send." */
    onVoiceSend: ((String) -> Unit)? = null,
    /** In 'Voice input not yet available', select 'Go to Select': go to Settings and select 'Convert to Text'. */
    onPickSpeech: () -> Unit = {},
    /** In 'Still can't do voice input', go to the 'Download offline voice pack' page. */
    onOpenVoicePacks: () -> Unit = {},
    /** Earpiece button: Enter voice calls; Not displayed when null. */
    /** Who to give the quest to say while running: the top of the card says, "Interject to '...'". */
    steerTarget: String? = null,
    /** Set to true when speaking: the dialogue will blur along with it. */
    onVoiceHolding: (Boolean) -> Unit = {},
    sendFromIme: Boolean = false,
    draftKey: String? = null,
    /** For the items currently being processed at the front desk or whose cards are not on the screen, if available, a line will appear above the input bar. */
    deskHidden: List<com.wangzan101.ultronpro.core.frontdesk.DeskTaskView> = emptyList(),
    /** Click the prompt: Go back to the card for that matter. */
    onTaskOpen: (String) -> Unit = {},
) {
    val c = UltronProTheme.colors
    var fieldFocused by remember { mutableStateOf(false) }
    // The bottom fades from the page background to transparent, and the input bar is a glass floating above
    val fade = remember(c) { Brush.verticalGradient(0f to c.bg.copy(alpha = 0f), 0.25f to c.bg, 1f to c.bg) }
    val busy = mode == ComposerMode.Busy
    val context = LocalContext.current
    // Keep the "+" button when the attachment function is enabled; At this moment, no overtime, only a prompt will appear, without expanding the panel
    val showAttach = (onPlus != null || attachBlocked) && editing == null
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    // "Release Send" is sent directly, just like the send key
    val vh = androidx.compose.runtime.key(draftKey) { rememberVoiceHold(voice, onVoiceText, onVoiceSend?.let { send -> { text -> send(text) } }) }
    val vState = voiceState(vh)
    val voiceHolding = vh?.holding == true
    LaunchedEffect(voiceHolding) { onVoiceHolding(voiceHolding) }
    LaunchedEffect(editRequest) {
        if (editRequest > 0) {
            field.requestFocus()
            keyboard?.show()
        }
    }
    // Input box focus duration press allows the system to select and paste words (the same applies to floating, split, and physical keyboards); When not focused, the input box is covered with a layer of gestures that hold the speaking button
    val voiceGesture = vh != null && (!fieldFocused || voiceHolding)
    // From the keyboard to the back key (the keyboard's own collapse): the input box loses focus but can still hold and speak. Only the keyboard changes; the physical keyboard (which never pops up) is unaffected
    LaunchedEffect(ime, density, vh != null) {
        if (vh == null) return@LaunchedEffect
        var wasUp = false
        // Some input methods briefly report height 0 when animating or switching candidate bars: if the focus is about to go off, the typing box will be closed, and the closing will take a while to count
        snapshotFlow { ime.getBottom(density) > 0 }.collectLatest { up ->
            val dropped = wasUp && !up
            wasUp = up
            if (dropped) {
                delay(IME_HIDE_SETTLE_MS)
                if (ime.getBottom(density) <= 0 && fieldFocused) focus.clearFocus()
            }
        }
    }
    // When the words outside the input box change (after speaking, enter them and click the example), place the cursor at the end, and continue to say or type again is always at the end
    var fieldValue by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val shownValue = if (fieldValue.text == text) fieldValue else TextFieldValue(text, TextRange(text.length))
    Box(
        modifier.fillMaxWidth()
            .pageBackground(c.bg, fade)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = ComposerInset, end = ComposerInset, top = 10.dp, bottom = 6.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            DeskPill(deskHidden, reduceMotion, haze, onTaskOpen)
            FollowUpTray(
                queued, active = mode != ComposerMode.Idle,
                onEdit = onEditQueued, onCancel = onCancelQueued, onStartNow = onStartQueued, onActions = onQueueActions,
            )
            editing?.let { EditMessageBanner(it, onCancelEdit, Modifier.padding(bottom = 6.dp)) }
            quote?.let { q -> QuoteList(q, onRemoveQuote, onNoteQuote, Modifier.padding(bottom = 6.dp)) }
            if (attachments.isNotEmpty()) PendingTray(attachments, onRemove, Modifier.padding(bottom = 2.dp))
            if (importing || rejected.isNotEmpty() || overLimit > 0) {
                Column(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (importing) Text(AttachCopy.IMPORTING, style = UltronProType.Caption, color = c.ink3)
                    if (rejected.isNotEmpty() || overLimit > 0) {
                        val attachmentLimitLabel = trPlural(R.plurals.settings_attachment_file_limit_mb_n,
                            (com.wangzan101.ultronpro.cap.sandbox.Attachments.MAX_BYTES shr 20).toInt())
                        val why = listOfNotNull(
                            rejected.takeIf { it.isNotEmpty() }?.map { failure ->
                                when (failure.reason) {
                                    AttachmentFailureReason.TOO_LARGE -> stringResource(R.string.chat_attach_too_large, failure.name, attachmentLimitLabel)
                                    AttachmentFailureReason.LOW_DEVICE_SPACE -> stringResource(R.string.chat_attach_low_device_space, failure.name)
                                    AttachmentFailureReason.WORKSPACE_LIMIT -> stringResource(R.string.chat_attach_workspace_limit, failure.name)
                                    AttachmentFailureReason.IO_ERROR -> stringResource(R.string.chat_attach_io_error, failure.name)
                                }
                            }?.joinToString("\n"),
                            overLimit.takeIf { it > 0 }?.let(AttachCopy::overLimit),
                        ).joinToString("\n")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(why, Modifier.weight(1f), style = UltronProType.Caption, color = c.warn)
                            TextLink(stringResource(R.string.ok_got_it), onDismissRejected)
                        }
                    }
                }
            }
            if (vh != null) {
                val title = if (busy && !steerTarget.isNullOrBlank()) stringResource(R.string.voice_steer_to, steerTarget)
                else stringResource(R.string.voice_listening)
                VoiceFloat(vh, vState, title, haze, reduceMotion)
            }
            Box(Modifier.fillMaxWidth()) {
            // Solid back card: When the semi-transparent glass backing the two rows of the backing does not match, two colors will appear; the input field should not follow Gaussian blur
            GlassBar(Modifier.fillMaxWidth().keepsKeyboard()) {
                val canSend = if (editing != null) EditableMessageParts.canSave(editing.originalGoal, text)
                else AttachTray.canSend(text, attachments, importing)
                // When empty (no click, no text, no attachments to cite), one line: + / Prompt / Microphone / Send; Click in or there will be two lines of text:
                // The first line is pure input, the second line is buttons, and no matter how many words there are, the button arrangement remains unchanged. The same input box only moves position; switching does not lose focus
                val chipShown = mainModel.available && mainModel.label != null && (mainModel.override != null || mainModel.fallback)
                val oneLine = !fieldFocused && text.isEmpty() && attachments.isEmpty() && quote == null && editing == null && !chipShown
                ComposerLayout(oneLine, reduceMotion, Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth()) {
                        val converting = vState is HoldToTalk.State.Converting
                        if (text.isEmpty() && !converting) {
                            if (vh != null) VoicePlaceholder(mode)
                            else Text(ChatCopy.placeholder(mode, hasHistory), style = UltronProType.Body, color = c.ink3, maxLines = 1)
                        }
                        BasicTextField(
                            shownValue,
                            { v -> fieldValue = v; if (v.text != text) onText(v.text) },
                            Modifier.fillMaxWidth().testTag("composer-field").focusRequester(field)
                                .alpha(if (converting) 0f else 1f)
                                .onFocusChanged { fieldFocused = it.isFocused; onFieldFocusChanged(it.isFocused) },
                            textStyle = UltronProType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                            cursorBrush = SolidColor(c.accent),
                            maxLines = 5,
                            keyboardOptions = if (sendFromIme) KeyboardOptions(imeAction = ImeAction.Send) else KeyboardOptions.Default,
                            keyboardActions = if (sendFromIme) KeyboardActions(onSend = {
                                val ready = if (editing != null) EditableMessageParts.canSave(editing.originalGoal, text)
                                else AttachTray.canSend(text, attachments, importing)
                                if (ready) onSend()
                            }) else KeyboardActions.Default,
                        )
                        // After the service provider releases, circle the 'Convert' input box and fill in the converted characters
                        if (converting) VoiceConverting(Modifier.align(Alignment.CenterStart))
                        if (voiceGesture && vh != null) {
                            Box(Modifier.matchParentSize().holdToTalk(vh) { field.requestFocus(); keyboard?.show() })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showAttach) {
                            val label = AttachCopy.ADD
                            val blockedHint = stringResource(R.string.attach_blocked_running)
                            Box(
                                Modifier.size(UltronProSize.IconButton).clip(CircleShape)
                                    .clickable(enabled = !importing, onClickLabel = label, onClick = {
                                        if (attachBlocked) {
                                            Toast.makeText(context, blockedHint, Toast.LENGTH_SHORT).show()
                                        } else onPlus?.invoke()
                                    }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(UltronProIcons.Plus, label, Modifier.size(20.dp), tint = c.ink)
                            }
                        }
                        MainModelChip(mainModel, onClick = onMainModel, onReset = onResetMainModel, Modifier.padding(start = 2.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Microphone remains: Press and hold to listen, tap to prompt hold (if the engine is unavailable, the manual page will pop up directly); After the keyboard appears, long press the input box to leave the system to select words
                        if (vh != null) {
                            val hint = stringResource(R.string.voice_hold_to_talk)
                            Box(
                                Modifier.size(UltronProSize.IconButton).testTag("composer-mic").holdToTalk(vh) { if (vh.engineUsable) vh.toast = hint else vh.explainUnavailable() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(UltronProIcons.Mic, hint, Modifier.size(UltronProSize.Icon), tint = c.ink)
                            }
                        }
                        // Stop when you have no words when you are working (tasks are running, ULTRON-PRO is replying or dispatching tasks); Write and stop, give way to sending, and send to ULTRON-PRO
                        if ((busy || working) && !canSend) {
                            Box(
                                Modifier.size(UltronProSize.IconButton).clip(CircleShape)
                                    .clickable(onClickLabel = stringResource(R.string.chat_stop), onClick = onStop),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(UltronProIcons.Stop, stringResource(R.string.chat_stop), Modifier.size(26.dp), tint = c.ink)
                            }
                        }
                        if (!(busy || working) || canSend) {
                            // When activated, black background with white arrow (main operation); Empty input with gray background and gray arrows—sending is the main action, and the empty state also has a rounded background and +/microphone pull levels, but the gray arrow indicates it is not yet available. All tokens are used, and dark themes are automatically reversed
                            Box(
                                Modifier.size(UltronProSize.IconButton)
                                    .clip(CircleShape)
                                    .background(if (canSend) c.ink else c.neutralSoft)
                                    .clickable(enabled = canSend, onClickLabel = stringResource(R.string.chat_send)) { onSend() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(UltronProIcons.Up, stringResource(R.string.chat_send), Modifier.size(20.dp), tint = if (canSend) c.bg else c.ink3)
                            }
                        }
                    }
                }
            }
            if (vh != null) VoiceBarCover(vh, vState, reduceMotion, Modifier.matchParentSize())
            }
            if (vh != null) VoiceSheetHost(vh, onPickSpeech, onOpenVoicePacks)
        }
    }
}

/**
 * The arrangement of the three tiles in the input bar is: [content] are the input box, the left button (+, model label), and the right button (microphone, send/stop).
 * [oneLine] is arranged in a row, with the input box sandwiched between two sets of buttons and centered vertically; Otherwise, the input box occupies the first row, and the button is at the left and right ends of the second line.
 * Interpolate proportionally between the two, sliding the height and position together; All three blocks are the same batch of nodes, and input boxes do not lose focus due to line break reconstruction.
 */
@Composable
private fun ComposerLayout(oneLine: Boolean, reduceMotion: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (oneLine) 0f else 1f,
        if (reduceMotion) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(220),
        label = "composer-lines",
    )
    androidx.compose.ui.layout.Layout(content, modifier) { ms, cs ->
        val w = cs.maxWidth
        val lead = ms[1].measure(cs.copy(minWidth = 0, minHeight = 0))
        val trail = ms[2].measure(cs.copy(minWidth = 0, minHeight = 0))
        val row = maxOf(lead.height, trail.height, UltronProSize.IconButton.roundToPx())
        // For two lines, align the left edge of the text + the visible left edge of the icon (the 40dp button centers the 20dp icon, and the glyph itself shrinks about 4dp), leaving 4 on top
        val twoStart = 14.dp.roundToPx()
        val twoEnd = 8.dp.roundToPx()
        val twoTop = 4.dp.roundToPx()
        val oneStart = lead.width + 4.dp.roundToPx()
        val oneEnd = trail.width + 4.dp.roundToPx()
        fun mix(a: Int, b: Int) = (a + (b - a) * t).toInt()
        val start = mix(oneStart, twoStart)
        val fieldW = (w - start - mix(oneEnd, twoEnd)).coerceAtLeast(0)
        val field = ms[0].measure(androidx.compose.ui.unit.Constraints(minWidth = fieldW, maxWidth = fieldW))
        val oneH = maxOf(row, field.height)
        val twoH = twoTop + field.height + row
        val h = mix(oneH, twoH)
        layout(w, h) {
            field.placeRelative(start, mix((oneH - field.height) / 2, twoTop))
            val rowTop = mix((oneH - row) / 2, twoTop + field.height)
            lead.placeRelative(0, rowTop + (row - lead.height) / 2)
            trail.placeRelative(w - trail.width, rowTop + (row - trail.height) / 2)
        }
    }
}

/** After the keyboard height is set to 0, it takes so long to assume the user has actually put away the keyboard. */
private const val IME_HIDE_SETTLE_MS = 450L
