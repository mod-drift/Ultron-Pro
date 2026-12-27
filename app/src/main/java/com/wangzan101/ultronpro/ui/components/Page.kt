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
 * Subpage skeleton: bottom of page + top bar with returns + a scrollable column of content (leave [UltronProSpace.Page] left and right, avoid navigation bar).
 * Directly put [GroupLabel] / [GroupCard] / [FooterNote] in the content.
 * [scrollState] If not given, use the group recorded on this page; once the page leaves the group, it is lost; Page cuts to one page to display and flip back to the page that will remain in place,
 * Entered by the side of the cutting page via [PageScrolls].
 */
@Composable
fun PageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState? = null,
    viewportModifier: Modifier = Modifier,
    /** Buttons on the right side of the top bar (e.g., "Edit"). */
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = scrollState ?: rememberScrollState()
    // When re-entering the group (page cut) with the position in place, the content that appeared one frame later in the first frame layout (lines or cards that only grew after reading data) had not yet taken up space,
    // If the scroll limit is too small, the position it carries will be truncated: wait until the limit is long and no one has touched it during this time, then return it to its original position.
    // The position you bring in should be read in the composition: the coroutine of LaunchedEffect runs after being assigned, so by then the first frame layout may have already been shortened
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

/** After the position is cut short by the first frame, at most you wait this long to get the content one frame later; If you keep going any longer, consider the content to be shorter. */
private const val CLIPPED_RESTORE_MS = 500L

/**
 * By the scroll position recorded on the page, the [PageScaffold] page displayed at one point is used: when switching to another page, the current page leaves the group,
 * It loses its own [rememberScrollState] position, and when it switches back, it returns to the top. Place it on the page cutter
 * (Remain in the group during page turning), each page uses [of] to take the `scrollState`] of its own [PageScaffold];
 * Page reconstruction (restoring after changing interface language or processes being reclaimed) is brought back by [Saver]. Saved positions are listed by enumeration name, and every page turned must be in the same enumeration.
 */
class PageScrolls(saved: Map<String, Any?> = emptyMap()) {
    /** The position of each page saved before reconstruction, and the page at the top when it was first retrieved. */
    private val pending = saved.mapValues { (_, position) -> (position as? Number)?.toInt() ?: 0 }.toMutableMap()
    private val states = HashMap<Enum<*>, ScrollState>()

    /** [page] The scrolling state of this page, created on the first take. */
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
