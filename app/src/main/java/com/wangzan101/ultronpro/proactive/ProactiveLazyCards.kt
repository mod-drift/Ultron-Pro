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

// ---- The skeleton of the page: a long list is rendered on demand, one line at a time ----

/** Brings an on-demand rendering list below the returned top bar (the same as [PageScaffold], except that all rows are not drawn at once). */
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

/** The items in a card: rows ([row], with separators) and notes ([note], without). */
internal class CardRows {
    class Entry(val key: String?, val isRow: Boolean, val content: @Composable (first: Boolean) -> Unit)

    val entries = ArrayList<Entry>()

    /** [key]: This row refers to something (the id of the sentence, etc.). Even if the list changes, it can recognize it as the same row; if not, just press the position. [first]: There are no other rows in the card before it. */
    fun row(key: String? = null, content: @Composable (first: Boolean) -> Unit) {
        entries += Entry(key, true, content)
    }

    fun note(content: @Composable () -> Unit) {
        entries += Entry(null, false) { content() }
    }
}

/** When a card is split into lazy-loaded rows, the rounded corners of each row: the first row is rounded at the top, and the last row is rounded at the bottom. */
private fun cardRowShape(i: Int, n: Int): RoundedCornerShape {
    val r = UltronProRadius.Card
    return RoundedCornerShape(
        topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp,
        bottomStart = if (i == n - 1) r else 0.dp, bottomEnd = if (i == n - 1) r else 0.dp,
    )
}

/**
 * Lazy loading of a group card in the list (looks like [GroupCard], split into one line and one item). [id] cannot be repeated on this page.
 * The key in the list will collapse if it is too heavy, so if the key you bring becomes too heavy (there are two identical IDs in the stored data), it will return to the corresponding position.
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
