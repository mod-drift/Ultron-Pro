package com.wangzan101.ultronpro.chat.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/** The time of a line of small, light-colored characters in the center between two rounds after a while (see [timeMarkAt]). */
@Composable
internal fun TimeMarkLine(ms: Long, key: String) {
    val context = LocalContext.current
    Text(
        chatTime(context, ms),
        Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp).testTag(key),
        style = UltronProType.Hint, color = UltronProTheme.colors.ink3, textAlign = TextAlign.Center, maxLines = 1,
    )
}

/** Time in the conversation: Today’s is only the time, yesterday’s is “yesterday 21:30”, and the date is earlier. */
internal fun chatTime(context: Context, ms: Long): String =
    if (!DateUtils.isToday(ms) && DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS)) {
        context.getString(R.string.chat_time_yesterday, DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_TIME))
    } else {
        callTime(context, ms)
    }
