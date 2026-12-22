package com.wangzan101.ultronpro.ui.components

import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProSpace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The skeleton of the subpage: the bottom of the page + the top bar with return + a column of scrollable content (leave [UltronProSpace.Page] on the left and right, avoiding the navigation bar).
 * Put [GroupLabel] / [GroupCard] / [FooterNote] directly in the content.
 * [scrollState] When not given, use the page recorded in your own combination. This page will be lost as soon as it leaves the combination; it will be displayed when switching pages at one place, and it will stop at the original position when turning back.
 * Entered by [PageScrolls] from the side of page cutting.
 */
@Composable
fun PageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState? = null,
    viewportModifier: Modifier = Modifier,
    /** The button to the right of the top bar (e.g. " Edit " ). */
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = scrollState ?: rememberScrollState()
    // When you re-enter the group with your position (received by cutting pages), the content in the front frame is not in place (lines, cards that grow after reading the data) and the content is not in place
    // The rolling ceiling is small and the position with it is short: when the ceiling is back, nobody moves during this period, it is put back in the same position.
    // The place brought in was to read in the combination: LaunchedEffect's coordinated process was not sent, and the frame layout might have cut it short
    val wanted = remember(scroll) { scroll.value }
    val placed = remember(scroll) { CompletableDeferred<Unit>() }
    if (scrollState != null) LaunchedEffect(scroll) {
        placed.await()
        val clippedTo = scroll.value
        if (wanted > clippedTo && clippedTo == scroll.maxValue) {
            withTimeoutOrNull(CLIPPED_RESTORE_MS) { snapshotFlow { scroll.maxValue }.first { it >= wanted } }
            if (scroll.value == clippedTo && scroll.maxValue >= wanted) scroll.scrollTo(wanted)
        }
    }
    PageBackground(modifier) {
        Column(Modifier.fillMaxSize()) {
            TopBar(title, UltronProIcons.Back, onBack, stringResource(R.string.back), right = actions)
            Column(
                Modifier.weight(1f).fillMaxWidth().then(viewportModifier)
                    .onPlaced { placed.complete(Unit) }
                    .verticalScroll(scroll)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = UltronProSpace.Page),
            ) {
                Spacer(Modifier.height(UltronProSpace.S4))
                content()
                Spacer(Modifier.height(UltronProSpace.S24))
            }
        }
    }
}

/** After the position is truncated by the first frame, you can wait up to this long for the content of one frame later to come out; any longer, it will be considered that the content has indeed become shorter. */
private const val CLIPPED_RESTORE_MS = 500L

/**
 * The scroll position recorded by page is used for the [PageScaffold] page displayed when the page is cut at one place: the current page leaves the group when switching to another page.
 * The position recorded by [rememberScrollState] will be lost, and it will return to the top when it is switched back. The position is placed at the point where the page is cut.
 * (It is always in the combination during page turning), each page uses [of] to get its own `scrollState` handed to [PageScaffold];
 * Bring it back through [Saver] when the page is reconstructed (changing the interface language, restoring the process after being recycled). The saved positions are named by enumerations, and the pages turned at one place must be in the same enumeration.
 */
class PageScrolls(saved: Map<String, Any?> = emptyMap()) {
    /** The location where each page is saved before reconstruction, with the page on top when it is first fetched. */
    private val pending = saved.mapValues { (_, position) -> (position as? Number)?.toInt() ?: 0 }.toMutableMap()
    private val states = HashMap<Enum<*>, ScrollState>()

    /** [page] The scrolling state of this page, created when it is retrieved for the first time. */
    fun of(page: Enum<*>): ScrollState = states.getOrPut(page) {
        ScrollState(0).also { it.dispatchRawDelta((pending.remove(page.name) ?: 0).toFloat()) }
    }

    companion object {
        val Saver: Saver<PageScrolls, Any> = mapSaver(
            save = { scrolls -> scrolls.states.mapKeys { (page, _) -> page.name }.mapValues { (_, state) -> state.value } },
            restore = { PageScrolls(it) },
        )
    }
}
