package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.i18n.tr

/** The sentence I wrote when I was waiting for the cell phone seat: tell me the conversation I was using on my cell phone; if I couldn’t get the title, I said “another task”. */
internal fun seatWaitCopy(title: String?): String =
    if (title.isNullOrBlank()) tr(R.string.task_waiting_seat_other) else tr(R.string.task_waiting_seat, title)

/** Which conversation is opened when you click on the prompt for this task: the conversation occupying the phone while waiting for the phone to sit, and the rest are its own conversations [own]. */
internal fun TaskState.jumpTarget(own: String): String = (this as? TaskState.Held)?.reason?.ref ?: own
