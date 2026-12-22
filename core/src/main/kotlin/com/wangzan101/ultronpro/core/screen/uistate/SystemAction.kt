package com.wangzan101.ultronpro.core.screen.uistate

/**
 * System actions through Android standard interface (intent): set alarm clock, timer, open alarm clock list, open pre-filled new schedule.
 * The clock and calendar App installed on the mobile phone takes over; if there is no App, the time port reports [SystemActionResult.NOT_SUPPORTED], and the model returns to the operation interface.
 */
sealed interface SystemAction {
    /** [days] Days that repeat every week, according to the writing method of java.util.Calendar (1 = Sunday... 7 = Saturday), empty = only rings once. */
    data class SetAlarm(val hour: Int, val minute: Int, val label: String? = null, val days: List<Int> = emptyList(), val vibrate: Boolean? = null) : SystemAction
    data class SetTimer(val seconds: Int, val label: String? = null) : SystemAction
    data object ShowAlarms : SystemAction
    /** The starting and ending time stamps are milliseconds; for [allDay], only the date is viewed. */
    data class AddCalendarEvent(
        val title: String, val beginMs: Long, val endMs: Long? = null, val allDay: Boolean = false,
        val location: String? = null, val description: String? = null,
    ) : SystemAction

    /** After handing it over to the App, no interface (alarm clock, timer) is left; the rest opens the page of that App on the ULTRON-PRO screen. */
    val silent: Boolean get() = this is SetAlarm || this is SetTimer
}

/**
 * The result of system action. [result] The reason for failure is [NOT_SUPPORTED] (no App takes this action), app_in_use_by_user, launch_failed, etc.;
 * [handledBy] is the package name of the App taken over; [nextAlarmBefore] / [nextAlarmAfter] is the next alarm clock (millisecond timestamp, null) reported by the system before and after the action,
 * Cannot read when [alarmReadable] is false; [showing]: After the action, the [handledBy] page is open on the ULTRON-PRO screen (it should have been set quietly, but the App opened the interface).
 */
data class SystemActionResult(
    val result: ActionResult,
    val handledBy: String? = null,
    val nextAlarmBefore: Long? = null,
    val nextAlarmAfter: Long? = null,
    val alarmReadable: Boolean = false,
    val showing: Boolean = false,
    /** After the batch direct writing of schedules is successful, the event addresses returned by the calendar provider one by one. */
    val eventUris: List<String> = emptyList(),
) {
    companion object {
        const val NOT_SUPPORTED = "not_supported"
    }
}
