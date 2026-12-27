package com.wangzan101.ultronpro.mcp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationSummary
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.conversationTime
import com.wangzan101.ultronpro.chat.ui.originLabel
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PageScaffold

/**
 * "Other AI Conversations": conversations spoken by other AIs (the first sentence it spoke), as well as old CLI conversations (starting with `mcp-`), with new ones first.
 * Line by line, paragraph: title, below which is written who and when; Tap to return to the chat page and open it. The conversation itself is a record; no separate flow is stored here.
 */
@Composable
internal fun ExternalConversationsScreen(
    conversations: List<ConversationSummary>,
    onOpen: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val now = System.currentTimeMillis()
    PageScaffold(stringResource(R.string.mcp_external_title), onBack) {
        GroupCard(Modifier.testTag("external-conversations"), note = stringResource(R.string.mcp_external_foot)) {
            if (conversations.isEmpty()) ListRow(null, stringResource(R.string.mcp_external_empty), first = true)
            conversations.forEachIndexed { i, s ->
                val sub = listOfNotNull(originLabel(s.origin), s.updatedAt.takeIf { it != 0L }?.let { conversationTime(it, now) }).joinToString(" · ")
                ListRow(
                    null, ChatCopy.plainTitle(s.title), sub, first = i == 0, titleMaxLines = 1,
                    onClick = onOpen?.let { open -> { open(s.id) } },
                    modifier = Modifier.testTag("external-conversation-$i"),
                )
            }
        }
    }
}

/** Conversations with other AIs (or CLIs) come first, new ones come first; Archived ones also count. */
internal fun externalConversations(all: List<ConversationSummary>): List<ConversationSummary> =
    all.filter { it.origin != null }.sortedByDescending { it.updatedAt }
