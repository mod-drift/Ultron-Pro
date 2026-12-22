package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.proactive.NoticeHints
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.ListRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The entry point for "remarkable" is that the number of bars on the capsule is taken from here; the number on the capsule, or the line on the active page, is written as a message from ULTRON-PRO in the conversation.
 * Do not adjust the model, do not trigger the click or reply that comes with the notification; the things after writing the conversation (the user replies, the task starts) are the same as other conversations.
 */
object NoticeHintList {
    /** The number of bars that are not visible; the active switch is on 0, and does not build active capacity (see [FeatureFlags.proactiveChanges]). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun unseenCount(context: Context): Flow<Int> = FeatureFlags.get(context).proactiveChanges().flatMapLatest { on ->
        if (on) (context.applicationContext as UltronProApp).proactive.hints.map { it.unseen } else flowOf(0)
    }.distinctUntilChanged()

    /**
     * The user clicked on the reminder: see [ProactiveRuntime.openHintTalk]. Returns the ID of the reminder conversation (set as the current conversation); if there is no openable conversation, it will be null if an error occurs.
     * Only adjust where you can see the reminder (when the active ability is on).
     */
    suspend fun openTalk(context: Context): String? = try {
        (context.applicationContext as UltronProApp).proactive.openHintTalk()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        UltronProLog.w(TAG, "could not open the notice talk: ${e.javaClass.simpleName}")
        null
    }

    private const val TAG = "UltronProNoticeHint"
}

/**
 * The line on the Active Capacity page (the capsule does not show the entrance to the alarm: the switch is not "always shown" or "in the ULTRON-PRO") "remarkable" (N)
 * The following two numbers are the number of items that have been viewed and those that have been processed without viewing; the click to open is the same reminder dialogue, opened in ULTRON-PRO.
 */
@Composable
internal fun NoticeHintEntry(state: NoticeHints.State) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    GroupCard {
        ListRow(
            null, stringResource(R.string.notice_hint_entry, state.unseen),
            stringResource(R.string.notice_hint_feedback, state.seenTotal, state.dismissedUnseenTotal),
            first = true,
            onClick = {
                scope.launch {
                    val id = NoticeHintList.openTalk(context) ?: return@launch
                    runCatching { context.startActivity(TaskService.openAppIntent(context, id)) }
                }
            },
        )
    }
}
