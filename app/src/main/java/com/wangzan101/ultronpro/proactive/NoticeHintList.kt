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
 * "Worth reminding" entry: the number of capsules is taken from here; Click the number on the capsule or the line on the active ability page, and write those messages as a ULTRON-PRO message in the conversation ([openTalk]).
 * No model adjustment, no triggering notifications for clicks or replies built-in; What happens after entering a conversation (when the user replies and the task starts) is the same as in other conversations.
 */
object NoticeHintList {
    /** The number of videos I haven't seen yet; When the active ability switch is off, it is 0 and does not create active abilities (see [FeatureFlags.proactiveChanges]). No time, just changes with the changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun unseenCount(context: Context): Flow<Int> = FeatureFlags.get(context).proactiveChanges().flatMapLatest { on ->
        if (on) (context.applicationContext as UltronProApp).proactive.hints.map { it.unseen } else flowOf(0)
    }.distinctUntilChanged()

    /**
     * The user clicked the reminder: see [ProactiveRuntime.openHintTalk]. Returns the ID of the reminder conversation (set to current conversation); No openable ones, error set to null.
     * Only adjust where you can see the prompt (at that time, the active ability is active).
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
 * The line on the active capability page (the entry point when the capsule does not display the reminder: switch is not "Always Shown" or the person is inside ULTRON-PRO): "Worth reminding (N)",
 * The following two numbers are the numbers of items that have been viewed and those processed without looking; Opening it opens the same reminder dialogue in ULTRON-PRO.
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
