package com.wangzan101.ultronpro.ui.components

import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/**
 * Secondary page framework: bottom of page + top bar (top left corner back) + scrollable content below (16 on each side).
 * For pages with long content that need to be loaded lazily, don't use it; place LazyColumn under [TopBar] yourself.
 */
@Composable
fun SubPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    right: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    PageBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(title, UltronProIcons.Back, onBack, stringResource(R.string.back), right = right)
            Column(
                modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                content = content,
            )
        }
    }
}

/** A row of action buttons (small capsules) below the row aligns with the text in the line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RowActions(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/**
 * Search box: shallow fill base, rounded corners 14, height 40, left magnifying glass. When [onSubmit] is given, the keyboard says "Go"; press to hand it over.
 * When [onClear] is given, a clear button is placed on the right side of the text ([clearTag] is its test label).
 */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSubmit: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    clearTag: String? = null,
) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().height(40.dp).keepsKeyboard().background(if (LocalPlainList.current) c.surface else c.fill, UltronProShapes.Button).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(UltronProIcons.Search, null, Modifier.size(18.dp), tint = c.ink3)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, style = UltronProType.Body, color = c.ink3)
            BasicTextField(
                value, onValueChange, modifier.fillMaxWidth(), singleLine = true,
                textStyle = UltronProType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content), cursorBrush = SolidColor(c.accent),
                keyboardOptions = if (onSubmit != null) KeyboardOptions(imeAction = ImeAction.Go) else KeyboardOptions.Default,
                keyboardActions = KeyboardActions(onGo = { onSubmit?.invoke() }),
            )
        }
        if (onClear != null && value.isNotEmpty()) {
            // IconButton keeps the 48dp touch target even though the field itself is only 40dp tall.
            IconButton(onClick = onClear, modifier = if (clearTag != null) Modifier.testTag(clearTag) else Modifier) {
                Icon(UltronProIcons.Close, stringResource(R.string.clear), Modifier.size(18.dp), tint = c.ink3)
            }
        }
    }
}

/**
 * Empty state: one or two centered explanations (no items in the list, not found).
 * Use [LoadingNote] when still reading, use [ErrorNote] when reading fails; All three have the same position and margins, so the page doesn't jump no matter how you switch them.
 */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.noteBox(), style = UltronProType.Body, color = UltronProTheme.colors.ink3, textAlign = TextAlign.Center)
}

/** Loading: Add a description when spinning (default is "Loading..."), and at the same position as [EmptyNote]; after reading, the text will be empty or the content will not jump. */
@Composable
fun LoadingNote(text: String = stringResource(R.string.loading), modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    // Merged semantics: Screen reading and testing treat spinning and explanations as a single node
    Column(
        modifier.noteBox().semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), color = c.accent, trackColor = c.hair, strokeWidth = 2.dp)
        Text(text, style = UltronProType.Body, color = c.ink3, textAlign = TextAlign.Center)
    }
}

/**
 * Read failed: The error icon with a description is added, and a small "Retry" button is added below when [onRetry] is given. and [EmptyNote].
 * Use it when entire pages or blocks of content cannot be read; For failed operations on the page, use [NoticeBanner].
 */
@Composable
fun ErrorNote(
    text: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    retryLabel: String = stringResource(R.string.retry),
) {
    val c = UltronProTheme.colors
    Column(
        modifier.noteBox(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(UltronProIcons.Exclaim, null, Modifier.size(16.dp), tint = c.bad)
            Text(text, Modifier.weight(1f, fill = false), style = UltronProType.Body, color = c.ink2, textAlign = TextAlign.Center)
        }
        if (onRetry != null) UltronProButton(retryLabel, onRetry, size = ButtonSize.Small, kind = ButtonKind.Tonal)
    }
}

private fun Modifier.noteBox(): Modifier = fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp)
