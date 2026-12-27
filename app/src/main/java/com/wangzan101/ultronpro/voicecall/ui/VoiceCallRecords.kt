package com.wangzan101.ultronpro.voicecall.ui

import androidx.compose.foundation.layout.Column
import com.wangzan101.ultronpro.ui.components.UltronProSheet
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationCall
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.callTime
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/**
 * The call record of this conversation, the new one is at the top: the connection time, and the duration in the bottom line (the ones that are still connected are "in call", and those that are not talking are marked).
 * Click one to go to the beginning of the call in the chat without opening a new replay page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CallRecordsSheet(calls: List<ConversationCall>, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val c = UltronProTheme.colors
    val context = LocalContext.current
    UltronProSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("voicecall-records-sheet")) {
            Text(stringResource(R.string.voicecall_records), Modifier.padding(horizontal = 16.dp), style = UltronProType.BodyStrong, color = c.ink)
            Text(
                stringResource(if (calls.isEmpty()) R.string.voicecall_records_empty else R.string.voicecall_records_hint),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = UltronProType.Caption, color = c.ink3,
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                itemsIndexed(calls.asReversed(), key = { _, it -> it.id }) { i, call ->
                    val live = call.endMs == null && call.id == current
                    val detail = when {
                        live -> stringResource(R.string.voicecall_log_live)
                        call.endMs != null && !call.spoke -> "${ChatCopy.clock(call.durationMs ?: 0L)} · ${stringResource(R.string.voicecall_records_silent)}"
                        else -> call.durationMs?.let(ChatCopy::clock)
                    }
                    ListRow(
                        UltronProIcons.Wave, callTime(context, call.startMs), subtitle = detail, first = i == 0,
                        onClick = { onPick(call.id) },
                        modifier = Modifier.testTag("voicecall-record"),
                    )
                }
            }
        }
    }
}
