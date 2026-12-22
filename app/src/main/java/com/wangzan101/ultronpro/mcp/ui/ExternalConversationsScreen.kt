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
 * "Other AI Dialogue": other AI conversations (the first one is said), and old CLI conversations (starting with `mcp-`), new ones ahead.
 * One line and one paragraph: title, who wrote below and when; click to return to the chat page to open it. The conversation itself is a record, and there is no separate flow here.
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

/** Conversations that have come from other AIs (or CLI), the new ones come first; archived ones are also counted. */
internal fun externalConversations(all: List<ConversationSummary>): List<ConversationSummary> =
    all.filter { it.origin != null }.sortedByDescending { it.updatedAt }
