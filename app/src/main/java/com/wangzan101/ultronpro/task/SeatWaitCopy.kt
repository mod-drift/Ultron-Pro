package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.i18n.tr

/** The line that you wrote when you were in the cell phone seat: "Tell me about the conversation you were using the phone; say "another mission" without a title." */
internal fun seatWaitCopy(title: String?): String =
    if (title.isNullOrBlank()) tr(R.string.task_waiting_seat_other) else tr(R.string.task_waiting_seat, title)

/** Which dialogue is opened when you click on the prompt for this task: when waiting for the phone to sit, it is the dialogue occupying the phone, and the rest are its own dialogues [own]. */
internal fun TaskState.jumpTarget(own: String): String = (this as? TaskState.Held)?.reason?.ref ?: own
