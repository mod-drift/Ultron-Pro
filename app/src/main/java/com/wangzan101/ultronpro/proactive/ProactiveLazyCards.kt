package com.wangzan101.ultronpro.proactive

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.PageBackground
import com.wangzan101.ultronpro.ui.components.TopBar
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import com.wangzan101.ultronpro.ui.theme.UltronProSpace
import com.wangzan101.ultronpro.ui.theme.UltronProTheme

// ---- Page skeleton: long list rendered on demand by line ----

/** Below the top bar with returns is a list rendered on demand (the same blank space as [PageScaffold], except not all rows are drawn at once). */
@Composable
internal fun LazyPage(title: String, onBack: () -> Unit, state: LazyListState, content: LazyListScope.() -> Unit) {
    PageBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(title, UltronProIcons.Back, onBack, stringResource(R.string.back))
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars),
                state = state,
                contentPadding = PaddingValues(start = UltronProSpace.Page, end = UltronProSpace.Page, top = UltronProSpace.S4, bottom = UltronProSpace.S24),
                content = content,
            )
        }
    }
}

/** Items in a card: row ([row], with separator) and description ([note], none). */
internal class CardRows {
    class Entry(val key: String?, val isRow: Boolean, val content: @Composable (first: Boolean) -> Unit)

    val entries = ArrayList<Entry>()

    /** [key]: This line refers to something (like sentence ID). Even if the list changes, it still recognizes the same line; If not, just click by position. [first]: The card before it has no other rows. */
    fun row(key: String? = null, content: @Composable (first: Boolean) -> Unit) {
        entries += Entry(key, true, content)
    }

    fun note(content: @Composable () -> Unit) {
        entries += Entry(null, false) { content() }
    }
}

/** When a card is split into rows for lazy loading, the rounded corners of each row are: first row top rounded, last row bottom rounded. */
private fun cardRowShape(i: Int, n: Int): RoundedCornerShape {
    val r = UltronProRadius.Card
    return RoundedCornerShape(
        topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp,
        bottomStart = if (i == n - 1) r else 0.dp, bottomEnd = if (i == n - 1) r else 0.dp,
    )
}

/**
 * A group card in the lazy loading list (like [GroupCard], broken down into a row of items). [id] cannot be repeated on this page.
 * If the keys in the list are duplicated, they will crash, so if the keys you brought yourself get duplicated (there are two identical IDs in the saved data), you can revert to the position.
 */
internal fun LazyListScope.card(id: String, build: CardRows.() -> Unit) {
    val entries = CardRows().apply(build).entries
    if (entries.isEmpty()) return
    val firstRow = entries.indexOfFirst { it.isRow }
    val seen = HashSet<String>()
    val keys = entries.mapIndexed { i, e -> e.key?.let { "$id/k:$it" }?.takeIf(seen::add) ?: "$id/#$i" }
    itemsIndexed(entries, key = { i, _ -> keys[i] }, contentType = { _, e -> if (e.isRow) 1 else 0 }) { i, e ->
        Box(
            Modifier.fillMaxWidth().padding(bottom = if (i == entries.lastIndex) 12.dp else 0.dp)
                .clip(cardRowShape(i, entries.size)).background(UltronProTheme.colors.surface),
        ) { e.content(i == firstRow) }
    }
}

internal fun LazyListScope.label(id: String, text: @Composable () -> String) {
    item(key = "label:$id", contentType = 2) { GroupLabel(text()) }
}
