package com.wangzan101.ultronpro.chat.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

/**
 * Empty dialogue: centered between top and input frames, two lines of greeting (Good morning in the hour and what do you want to get ULTRON-PRO?), three examples below.
 * The example is a thin-line capsule, a small icon with gray lines, and no color on the entire page; the promotion is ranked first, and the ones that are clicked will be given to the case library.
 * When the keyboard pops up, the example is closed, leaving only greetings above the input box. Click the example and fill in the prompt words into the input box.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyState(
    conversation: String?,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    /** The input box has focus at the moment: the example will come back the moment it loses focus, without waiting for the animation of closing the keyboard to finish. */
    fieldFocused: Boolean = false,
    /** The real AI core state, determined by task, voice and confirmation status. */
    coreState: UltronCoreState = UltronCoreState.Idle,
    onPick: (RecommendedTask) -> Unit,
) {
    val c = UltronProTheme.colors
    val context = LocalContext.current
    val hour = remember(conversation) { LocalTime.now().hour }
    // One empty conversation for another set each time
    val seed = remember(conversation) { System.nanoTime() }
    val ideas by produceState(emptyList<Idea>(), seed) {
        value = withContext(Dispatchers.IO) { loadEmptyIdeas(context, kotlin.random.Random(seed)) }
    }
    // Keyboard Animation Target Height: When it starts to close, it changes the 0. Example: come back at this moment, with the keyboard animation
    val keyboardStaying = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0
    val typing = fieldFocused && keyboardStaying
    Column(
        modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        UltronCore(coreState, Modifier.padding(bottom = 18.dp).size(84.dp))
        Text(ChatCopy.greeting(hour), style = EmptyGreeting, color = c.ink, textAlign = TextAlign.Center)
        Text(ChatCopy.EMPTY_PROMPT, style = EmptyGreeting, color = c.ink, textAlign = TextAlign.Center)
        AnimatedVisibility(
            visible = !typing && ideas.isNotEmpty(),
            enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(240, easing = UltronProMotion.Decelerate)) + expandVertically(tween(320, easing = UltronProMotion.Decelerate)),
            exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(160)) + shrinkVertically(tween(320, easing = UltronProMotion.Decelerate)),
        ) {
            Column(
                Modifier.padding(top = 26.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ideas.forEach { idea ->
                    IdeaChip(idea) {
                        idea.promoId?.let { PromoSeen.mark(context, it) }
                        onPick(idea.task)
                    }
                }
            }
        }
    }
}

/** An example: thin line frame capsule, small gray line icon on the left, omit if it cannot fit in one line. */
@Composable
private fun IdeaChip(idea: Idea, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    val shape = RoundedCornerShape(19.dp)
    Row(
        Modifier.widthIn(max = 340.dp).heightIn(min = 38.dp).clip(shape)
            .border(1.dp, c.hair, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 15.dp, top = 8.dp, bottom = 8.dp)
            .testTag("empty-idea"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(idea.icon, null, Modifier.size(16.dp), tint = c.ink3)
        Spacer(Modifier.width(8.dp))
        Text(idea.task.title, style = EmptyIdeaText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- Q&A ----------
