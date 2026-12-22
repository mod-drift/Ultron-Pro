package com.wangzan101.ultronpro.capsule




import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.core.screen.user.CapturedScreen
import com.wangzan101.ultronpro.chat.ui.FollowUpMode
import androidx.compose.ui.graphics.ImageBitmap
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.HoldToTalk
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull

internal val CardShape = RoundedCornerShape(22.dp)
internal val ScreenShape = RoundedCornerShape(14.dp)
internal val BubbleShape = RoundedCornerShape(16.dp, 16.dp, 5.dp, 16.dp)
internal val ScreenWidth = 104.dp
internal val ZoomWidth = 300.dp
internal val Title = TextStyle(fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
internal val Sub = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
internal val Body = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp)
internal val Strong = Body.copy(fontWeight = FontWeight.SemiBold)
internal val Step = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)

/** Fixed statement on the card (button, link, screen reading description). */
object CardCopy {
    val STOP: String get() = tr(R.string.chat_stop)
    val TAKE_OVER: String get() = tr(R.string.action_take_over)
    val RESUME: String get() = tr(R.string.chat_continue)
    val APPROVE_ONCE_ONLY: String get() = tr(R.string.card_approve_once)
    val APPROVE_FOR_TASK: String get() = tr(R.string.confirm_allow_task)
    val DECLINE: String get() = tr(R.string.action_decline)
    val SEE_PROCESS: String get() = tr(R.string.card_see_process)
    val BACK_TO_ULTRONPRO: String get() = tr(R.string.card_back_to_ultronpro)
    val SEND: String get() = tr(R.string.chat_send)
    val NEW_CHAT: String get() = tr(R.string.chat_new)
    val CONTINUE_LAST: String get() = tr(R.string.card_continue_last)
    val COLLAPSE: String get() = tr(R.string.collapse)
    val SCREEN: String get() = tr(R.string.card_screen)
    val SCREEN_LABEL: String get() = tr(R.string.card_screen_label)
    val ZOOMED: String get() = tr(R.string.card_zoomed)
    val ZOOM_HINT: String get() = tr(R.string.card_zoom_hint)
    val HIDE_CAPSULE: String get() = tr(R.string.capsule_hide)

    /** The hint after turning off the capsule: where to reopen it ("Setting the tatter-staff capsule", name and set the same as in the settings). */
    /** The prompt after the capsule is turned off: where to reopen; and when [tile] is opened (the "Application to Add to Shortcut Settings") it says that the disk can be set faster. */
    fun hiddenHint(tile: Boolean = false): String =
        if (tile) tr(R.string.capsule_hidden_hint_tile, tr(R.string.settings_title), tr(R.string.capsule_settings_title), tr(R.string.capsule_tile_label))
        else tr(R.string.capsule_hidden_hint, tr(R.string.settings_title), tr(R.string.capsule_settings_title))
}

/** Buttons on the card; are converted into existing actions of the task service (see [CapsuleController]). [runKey] is the number of that thing when pressed. */
interface CardActions {
    fun collapse()
    fun stop(runKey: String)
    fun takeOver(runKey: String)
    fun resume(runKey: String)
    fun answer(runKey: String, text: String)
    fun approve(runKey: String, requestKey: Int)
    /** Agree, and no more questions will be asked about similar tasks in this task; the default is the same as [approve]. */
    fun approveForTask(runKey: String, requestKey: Int) = approve(runKey, requestKey)
    fun decline(runKey: String, requestKey: Int)
    fun openUltronPro(conversationId: String)
    fun zoom(on: Boolean)
    /** Click the input box at the bottom: Only then does the floating layer change to be able to receive the keyboard. */
    fun openInput()
    fun draft(text: String)
    /** Send the words in the input box (give it to someone to see [CapsuleCards.input]). */
    fun send()
    /** Idle card: [fresh] opens a new conversation if true, and continues the most recent conversation if false. */
    fun freshChat(fresh: Boolean)
    /** The dialogue card has scrolled to the top: load a few more rounds forward. */
    fun loadEarlier()
    /** Enter the left-hand cut button of the box: The card is hidden, the screen of the user at the moment is blocked, and the input box is mounted. */
    fun captureScreen()
    /** Long press the screenshot button: Freeze the current screen and then select the frame. [captureScreen] will still be clicked, and long press will not click again. */
    fun captureRegion() {}
    /** × on the attachment bar: Don’t want this screenshot. */
    fun dropScreen()
    /** The website is "Closed" on the page that is running backstage. */
    fun closeKeptPage() {}
    /** The bottom of the card, "Close the suspended capsule", is replaced by a switch in the setup, which is taken off-site (mission running, notification of routine). */
    fun hideCapsule() {}
    /** The "ULTRON-PRO" on the free card. */
    fun teach() {}
    /** The "speak chat" on the free card: Open ULTRON-PRO straight to the phone page. */
    fun voiceChat() {}
    /** The film is being used to change the "Guidance / Line" in the capsule card. */
    fun setFollowUpMode(mode: FollowUpMode) {}
}

/** The screen that has been captured and hung on the input box waiting to be sent: [thumb] is a thumbnail (pages that do not allow screenshots do not have it). */
data class PendingScreen(val shot: CapturedScreen, val thumb: ImageBitmap?)

/**
 * The input box at the bottom of the card looks like this at the moment: [open] is a box that can be typed (the floating layer can accept the keyboard), otherwise it is a line of prompts, which will be opened after clicking;
 * [screen] is the screen that was cut off and hung on it (send it with the next sentence, or just send it).
 */
data class CardInputUi(val open: Boolean = false, val draft: String = "", val screen: PendingScreen? = null,
    /** Who to give this sentence to during the task; return to the guide after the card is put away or sent. */
    val followUpMode: FollowUpMode = FollowUpMode.Steer) {
    /** After writing or hanging a screen: you can send. */
    val canSend: Boolean get() = draft.isNotBlank() || screen != null

    /** When the card is retracted or the capsule is retracted: the input box is retracted and the screenshot is not retained. The unsent words are retained and can be expanded and modified next time. */
    fun collapsed(): CardInputUi = CardInputUi(draft = draft)

    /** The spoken word is followed by the unsent word (the same connection method as the dialogue page input box). */
    fun withSpoken(text: String): CardInputUi = copy(draft = HoldToTalk.join(draft, text))
}

/**
 * Click the card to open the capsule, it does not have a status, it only says one thing (see [CapsuleCards.of] to choose which one).
 * On the left side of the task card ([CardView.Detail]) is a small virtual screen [preview] (only available when that thing has a screen), and on the right side are the steps, things you want to do, and buttons according to the status;
 * The conversation card ([CardView.Chat]) is the back-and-forth [thread] of that conversation (it is null when it is still being read, and it is empty in the middle).
 * Dialog cards have a fixed [height] height (visible cards, without shadow edges; when not given, press the screen height [CardDocking.SHARE]) and do not change with the content; task cards
 * According to the height of the content, up to [height], leave no space below - the middle section of the task card takes the height of the small screen (according to the aspect ratio of the screen) and the text on the right. There are the most steps and small pictures in the work
 * The same height (when there is no picture yet, it is calculated according to the aspect ratio of the main screen, and the card will not jump when the picture comes). The card will not be taller no matter how many steps it takes: the latest step is at the bottom, and the old one is scrolled up; if other content cannot fit, scroll inside.
 * The buttons and input boxes you want to click are fixed below. When the height changes (card changes, content changes), it snaps into place: the floating layer window follows the size of the content, only changes once, and does not change the window frame by frame; the upper part does not move (see [CardDocking]).
 * The expansion and collapse animations are applied outside ([OverlayMotion]).
 * [onHandle] Report the position of the title bar in the window (pixels): press it to drag the card.
 * [zoomed] will change the entire picture to an enlarged picture, click to return. [elapsed] Change the start time to elapsed time (updated every second).
 */
@Composable
fun CapsuleCard(
    card: CardView,
    preview: Bitmap?,
    zoomed: Boolean,
    actions: CardActions,
    elapsed: @Composable (Long?) -> String?,
    modifier: Modifier = Modifier,
    input: CardInputUi = CardInputUi(),
    thread: ChatThread? = null,
    height: Dp = Dp.Unspecified,
    onHandle: (Rect) -> Unit = {},
    /** This dialogue clearly shows the number of items queued and not yet started; a line is displayed on the card, click on it to go to the dialogue page management. */
    queuedCount: Int = 0,
    onQueued: (() -> Unit)? = null,
) {
    val field = CapsuleCards.input(card)
    // When the task is still in progress (working, ULTRON-PRO asking you, etc.), stop is placed on the right side of the input box like the dialog page, without occupying another button
    val stopKey = CapsuleCards.stopKey(card)
    val h = if (height == Dp.Unspecified) (LocalConfiguration.current.screenHeightDp * CardDocking.SHARE).dp else height
    val report by rememberUpdatedState(onHandle)
    val handle = Modifier.testTag("capsule-header").onGloballyPositioned { c ->
        val b = c.boundsInWindow()
        report(Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()))
    }
    val inputRow: @Composable () -> Unit = {
        field?.let { InputRow(it, input, actions, stop = stopKey?.let { k -> { actions.stop(k) } }) }
    }
    Box(modifier.padding(CapsuleShadowRoom)) {
        when {
            zoomed && preview != null -> Zoomed(preview, actions)
            card is CardView.Detail -> Detail(card, preview, actions, elapsed, h, handle, inputRow, queuedCount, onQueued)
            card is CardView.Chat -> ChatCard(card, thread, actions, elapsed, h, handle, inputRow, queuedCount, onQueued)
            card is CardView.Kept -> KeptCard(card, preview, actions, h, handle)
        }
    }
}

/**
 * The animation of things in the floating layer appearing and collapsing (cards expand and collapse, and then return to the side after being collapsed): the floating layer window is the final size and position in one click, and the things inside are only determined by the layer
 * Scale and transparency grow from [origin] (give the orientation according to the current size, such as the card from the capsule), and call [onOpened] when it really starts to come out;
 * When [open] becomes false, retract there, fade out, and finish adjusting [onClosed].
 * Only the layer is moved, the layout is not changed, and the window is not changed frame by frame. When the animation is turned off, it is directly in place, and when it is put away, [onClosed] is adjusted immediately.
 * Unable to wait for endless frames when expanding or collapsing: the overlay will time out when it cannot receive the next frame (see [runOverlayOpen], [runOverlayClose]), and do not leave the card half open.
 */
@Composable
fun OverlayMotion(
    open: Boolean, origin: (Size) -> TransformOrigin, onClosed: () -> Unit, onOpened: () -> Unit = {},
    /** This time it is directly in place and does not have any effect: the one coming out of the semicircle on the edge should follow the hand, wait for it to fade in, and it will look like it is stuck when zoomed in. */
    instant: Boolean = false,
    content: @Composable () -> Unit,
) {
    val still = UltronProTheme.reduceMotion || instant
    val shown = remember { Animatable(if (still) 1f else 0f) }
    val closed by rememberUpdatedState(onClosed)
    val opened by rememberUpdatedState(onOpened)
    val from by rememberUpdatedState(origin)
    LaunchedEffect(open, still) {
        if (open) {
            if (still) {
                shown.snapTo(1f)
                opened()
            } else {
                var openedCalled = false
                var finished = false
                runOverlayOpen(still) {
                    // The frame that just came out is to be layouted, window resized, slowest: it starts when it's finished, and the first few frames of the animation are not eaten by it
                    if (shown.value == 0f) repeat(SETTLE_FRAMES) { withFrameNanos { } }
                    openedCalled = true
                    opened()
                    shown.animateTo(1f, tween(CARD_IN_MS, easing = UltronProMotion.Decelerate))
                    finished = true
                }
                // The frame stops (the next frame cannot be collected) and it cannot be completed: value is returned, the card is not on half-open scale, and the window is not stuck to opening (#323)
                if (!finished) shown.snapTo(1f)
                if (!openedCalled) opened()
            }
        } else {
            runOverlayClose(still) {
                shown.animateTo(0f, tween(CARD_OUT_MS, easing = FastOutLinearInEasing))
                // Let the completely invisible frame be drawn first, then change the contents, move the window, and leave no frame of transparent cards
                withFrameNanos { }
            }
            // Animated frames are stopped and the meso frames cannot remain on the screen forever; end-to-end backs are responsible for changing content and taking back the window state.
            if (!still) shown.snapTo(0f)
            closed()
        }
    }
    Box(
        Modifier.graphicsLayer {
            val v = shown.value
            val scale = CARD_FROM_SCALE + (1f - CARD_FROM_SCALE) * v
            scaleX = scale
            scaleY = scale
            // Transparency goes faster than scaling: once you get out, you see it, and it's all over
            alpha = (v * 2f).coerceAtMost(1f)
            transformOrigin = from(size)
        },
    ) { content() }
}

/**
 * Wait for the animation and the last frame to be closed, but it must also end when the floating layer cannot get the subsequent frames. The waiting time follows the system’s animation speed;
 * The maximum slow-motion magnification is calculated as ten times to prevent the window state from stopping at closing indefinitely.
 */
internal suspend fun runOverlayClose(reduceMotion: Boolean, animate: suspend () -> Unit) {
    if (reduceMotion) return
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor
        ?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(10f) ?: 1f
    withTimeoutOrNull((CARD_OUT_MS * scale).toLong() + CLOSE_GRACE_MS) { animate() }
}

/**
 * Wait for the expansion animation to finish, but the overlay must be in position when it cannot get the subsequent frames: the same shape as the collapse ([runOverlayClose]), after the frame stops timeout, the caller
 * Directly return the value and add the expansion callback. The waiting time follows the animation speed of the system; the maximum slow-motion magnification is calculated as ten times to avoid being stuck in the middle of the infinite zoom time.
 */
internal suspend fun runOverlayOpen(reduceMotion: Boolean, animate: suspend () -> Unit) {
    if (reduceMotion) return
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor
        ?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(10f) ?: 1f
    withTimeoutOrNull((CARD_IN_MS * scale).toLong() + OPEN_GRACE_MS) { animate() }
}

private const val CARD_IN_MS = 240
private const val CARD_OUT_MS = 180
private const val CLOSE_GRACE_MS = 500L
private const val OPEN_GRACE_MS = 500L
private const val CARD_FROM_SCALE = 0.6f
private const val SETTLE_FRAMES = 2

/** The current zoom level of the card: loaded with the setting stream by [CapsuleController] (the zoom itself is replaced by [LocalDensity], see [Density.zoomed]). */
val LocalCapsuleCardScale = staticCompositionLocalOf { CapsuleCardScale.DEFAULT }

/** Card scaling: dp and sp are proportionally enlarged (which component plays a role is subject to the actual measurement of CapsuleCardScaleDensityTest). */
internal fun Density.zoomed(factor: Float): Density = Density(density * factor, fontScale * factor)

@Composable
internal fun cardWidth() = LocalCapsuleCardScale.current.width(LocalConfiguration.current.screenWidthDp)
