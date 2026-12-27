package com.wangzan101.ultronpro.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.MarkdownText
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import com.wangzan101.ultronpro.ui.theme.UltronProShapes

/**
 * Unified pop-ups within the app: retains the caller's content, actions, and test identifiers, but only unifies the container, body hierarchy, and operation area.
 * The operation is still provided by the caller; Here, only the consistent light background, rounded corners, and layout are provided; confirmation logic is not included in the component.
 */
@Composable
fun UltronProDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit = {},
    dismissButton: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    val c = UltronProTheme.colors
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        title = title?.let { content ->
            {
                CompositionLocalProvider(
                    LocalContentColor provides c.ink,
                    LocalTextStyle provides UltronProType.Title,
                ) { content() }
            }
        },
        text = text?.let { content ->
            {
                CompositionLocalProvider(
                    LocalContentColor provides c.ink2,
                    LocalTextStyle provides UltronProType.Body,
                ) { content() }
            }
        },
        confirmButton = {
            if (actions != null) {
                actions()
            } else {
                // No accent colors needed in the operation area: both buttons share the same light gray background, confirm to use the main text color for boldness, and cancel the secondary color; The caller's own color (such as deleted red) remains unchanged
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (dismissButton != null) {
                        DialogAction(Modifier.weight(1f), c.fill, c.ink2, androidx.compose.ui.text.font.FontWeight.Normal) { dismissButton() }
                    }
                    DialogAction(Modifier.weight(1f), c.fill, c.ink, androidx.compose.ui.text.font.FontWeight.SemiBold) { confirmButton() }
                }
            }
        },
        shape = UltronProShapes.Sheet,
        containerColor = c.surface,
        titleContentColor = c.ink,
        textContentColor = c.ink2,
        tonalElevation = 0.dp,
        properties = properties,
    )
}

@Composable
private fun DialogAction(
    modifier: Modifier, background: Color, ink: Color,
    weight: androidx.compose.ui.text.font.FontWeight, content: @Composable () -> Unit,
) {
    val shape = UltronProShapes.Button
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    // The whole block is a button: treat the block size as the smallest size and hand it over to the button inside, so it can be fully expanded. Anywhere on the block counts
    Box(
        modifier.heightIn(min = 44.dp).background(background, shape).clip(shape),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        // TextButton: Takes primary as the text color; Here, switch to neutral colors
        androidx.compose.material3.MaterialTheme(colorScheme = scheme.copy(primary = ink)) {
            CompositionLocalProvider(LocalTextStyle provides UltronProType.Body.copy(fontWeight = weight)) { content() }
        }
    }
}

/** The body and response of notification pop-ups use the same Markdown formatting, so the original tags are not handed directly to the user. */
@Composable
fun UltronProNoticeDialog(
    message: String,
    onDismiss: () -> Unit,
    title: String? = null,
    confirmText: String = stringResource(R.string.ok_got_it),
) {
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = title?.let { { Text(it) } },
        text = { MarkdownText(message, UltronProType.Body.copy(color = UltronProTheme.colors.ink2)) },
        confirmButton = { TextButton(onDismiss) { Text(confirmText) } },
    )
}
