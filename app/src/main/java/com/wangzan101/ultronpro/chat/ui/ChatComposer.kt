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
 * Glass capsule input bar: Left +, sent to right (ash when empty); one more stop while running, and supplementary messages are placed above the input bar.
 * Chat in the foreground: What the front desk is doing is drawn under the round in the conversation ([deskTaskCards]); when the card rolls out of the screen, there is a line of prompts above the input field ([DeskPill]), and the input field will not become busy due to background tasks.
 * + Opens the functionality panel ([onPlus], list of which is raised from the bottom of the dialogue page). The attachment to be distributed is in the top row of the input bar ([PendingTray]).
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
    /** The front desk is replying or the thing it dispatched is still running: the same as [ComposerMode.Busy], the right side is stopped when there is no word. */
    working: Boolean = false,
    /** This dialogue explicitly queues the next thing that has not yet started. */
    queued: List<com.wangzan101.ultronpro.task.QueuedFollowUp> = emptyList(),
    onQueueActions: (com.wangzan101.ultronpro.task.QueuedFollowUp) -> Unit = {},
    onCancelQueued: (String) -> Unit = {},
    onEditQueued: (String) -> Unit = {},
    onStartQueued: () -> Unit = {},
    /** The sandbox is "+" when ready; the light is a functional panel. */
    onPlus: (() -> Unit)? = null,
    /** The attachments are enabled but cannot be added at this time. */
    attachBlocked: Boolean = false,
    attachments: List<PendingAttachment> = emptyList(),
    importing: Boolean = false,
    rejected: List<AttachmentFailure> = emptyList(),
    overLimit: Int = 0,
    onRemove: (String) -> Unit = {},
    onDismissRejected: () -> Unit = {},
    /** The main model entrance of this dialog above the input box. */
    /** The list of quotes to be sent above the input box; each item has a small strip, remove the ×, and write comments on the bottom line. */
    quote: QuoteMessage.Quotes? = null,
    onRemoveQuote: (Int) -> Unit = {},
    onNoteQuote: (Int, String) -> Unit = { _, _ -> },
    /** Active in-place message edit session, if any. */
    editing: EditingMessage? = null,
    onCancelEdit: () -> Unit = {},
    /** This dialogue singles out the small label next to the + when the model is used; it is not shown when the default model is used. */
    mainModel: MainModelUi = MainModelUi(),
    onMainModel: () -> Unit = {},
    onResetMainModel: () -> Unit = {},
    editRequest: Int = 0,
    /** The screen of the content behind the input field; when it is null, the input field will not be blurred and will have an opaque background. */
    haze: HazeState? = null,
    reduceMotion: Boolean = false,
    /** Input box focus state change: the empty dialogue example advances and retreats synchronously with it, without waiting for the animation of closing the keyboard to finish. */
    onFieldFocusChanged: (Boolean) -> Unit = {},
    /** Press and hold to speak to open a session from here; when null, the input box can only be typed. */
    voice: VoiceSource? = null,
    /** The finished word; the caller attaches it to the existing word and does not send it automatically. */
    onVoiceText: (String) -> Unit = {},
    /** Untie the words that are finished in the "Listen" card ("Leave Send"): the words that are already on the caller's interface are sent directly. There is no "Leave Send" when they are not given. */
    onVoiceSend: ((String) -> Unit)? = null,
    /** "Not yet" in "no voice input": to select the transtext in the settings. */
    onPickSpeech: () -> Unit = {},
    /** The "download offline voice pack" in "not yet": to the page of the offline voice pack. */
    onOpenVoicePacks: () -> Unit = {},
    /** Handset button: Enter voice call; not displayed when null. */
    /** The mission is to whom to say what to say when running: "Plug in to..." on top of the card. */
    steerTarget: String? = null,
    /** True when pressing to speak: the dialogue content will be blurred. */
    onVoiceHolding: (Boolean) -> Unit = {},
    sendFromIme: Boolean = false,
    draftKey: String? = null,
    /** A few things that are being processed at the front desk and the card is not on the screen at the moment: there is a line of prompts above the input field. */
    deskHidden: List<com.wangzan101.ultronpro.core.frontdesk.DeskTaskView> = emptyList(),
    /** Click that line to prompt: roll back the card for that matter. */
    onTaskOpen: (String) -> Unit = {},
) {
    val c = UltronProTheme.colors
    var fieldFocused by remember { mutableStateOf(false) }
    // Bottom fades from the bottom to transparency, and the input bar is the glass floating above
    val fade = remember(c) { Brush.verticalGradient(0f to c.bg.copy(alpha = 0f), 0.25f to c.bg, 1f to c.bg) }
    val busy = mode == ComposerMode.Busy
    val context = LocalContext.current
    // Keep '+ 'as an attachment on-line; no more time than hint, no panel
    val showAttach = (onPlus != null || attachBlocked) && editing == null
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    // Untie, send, send, send, send, like the sending key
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
    // Enter the word to be used for focus, paste (suspension, split, real keyboard) for long focus periods; enter a hand gesture to hold down the speech in the frame without focus
    val voiceGesture = vh != null && (!fieldFocused || voiceHolding)
    // Keyboard from impact to close (return key, keyboard owns): The input frame follows the focus and can hold down the speech. Only the changes in the keyboard are observed, and the real keyboard (never pops up) is unaffected
    LaunchedEffect(ime, density, vh != null) {
        if (vh == null) return@LaunchedEffect
        var wasUp = false
        // Some input methods are short-lived at 0 heights when animation, cutting the candidate field: loss of focus will remove the typing box and it will last a while
        snapshotFlow { ime.getBottom(density) > 0 }.collectLatest { up ->
            val dropped = wasUp && !up
            wasUp = up
            if (dropped) {
                delay(IME_HIDE_SETTLE_MS)
                if (ime.getBottom(density) <= 0 && fieldFocused) focus.clearFocus()
            }
        }
    }
    // Enter a word change outside the box (fill in, click an example) and put the cursor at the end, and then say or hit it all back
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
            // Solid card: Transparent glass will appear in two colours at the bottom of the line behind the two lines, and the entry column will not be broken by Gaussian
            GlassBar(Modifier.fillMaxWidth().keepsKeyboard()) {
                val canSend = if (editing != null) EditableMessageParts.canSave(editing.originalGoal, text)
                else AttachTray.canSend(text, attachments, importing)
                // Empty (no clicks, no words, no attachments to quotes): + / tip / microphones sent; dots in or two lines changed:
                // First line pure input, second line button, wordless buttons, and undisturbed. The same input box moves only and the switch does not lose focus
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
                        // Service providers untie and turn: enter the box and circle, and then fill in the good word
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
                        // Permanent: Hold down, click a hint (without the engine, click the description page); long-click input box to select the word for the system when the keyboard comes out
                        if (vh != null) {
                            val hint = stringResource(R.string.voice_hold_to_talk)
                            Box(
                                Modifier.size(UltronProSize.IconButton).testTag("composer-mic").holdToTalk(vh) { if (vh.engineUsable) vh.toast = hint else vh.explainUnavailable() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(UltronProIcons.Mic, hint, Modifier.size(UltronProSize.Icon), tint = c.ink)
                            }
                        }
                        // Stop without words while working (mission running, ULTRON-PRO talking or dispatching); stop writing and send to ULTRON-PRO if you send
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
                            // White arrows (main operation) can be black-drop at the time of hair; empty ash-dispatch is the main action, empty-state is also vertebrae and +/ canals are splitting, but the grey arrows are not available. All use token, dark theme automatically reverses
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
 * The arrangement of the three blocks in the input field: [content] is the input box, the button on the left (+, model label), and the button on the right (microphone, send/stop).
 * When [oneLine] is arranged, the input box is sandwiched between the two groups of buttons and vertically centered; otherwise, the input box occupies the first line and the buttons are on the left and right sides of the second line.
 * Proportional interpolation between the two, the height and position slide over together; the three blocks are always the same batch of nodes, and the input box will not lose focus due to line wrapping and reconstruction.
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
        // When there are two lines, the left edge of the text is aligned + the visible left edge of the icon (40dp button, 20dp icon in the center, the font itself is shrunk by about 4dp), leaving 4 above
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

/** It takes this long after the keyboard height is reported to be 0 before it is considered that the user has actually put away the keyboard. */
private const val IME_HIDE_SETTLE_MS = 450L
