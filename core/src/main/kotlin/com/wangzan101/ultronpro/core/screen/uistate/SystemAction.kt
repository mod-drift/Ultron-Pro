package com.wangzan101.ultronpro.core.screen.uistate

/**
 * System actions performed via the Android standard interface (intent): set alarms and timers, open the alarm list, and open a pre-filled new schedule.
 * Clock and calendar apps installed on the phone take over; When no app is connected, the port reports [SystemActionResult.NOT_SUPPORTED], and the model reverts to the operation interface.
 */
sealed interface SystemAction {
    /** [days] Weekly repeat days, written according to java.util.Calendar (1 = Sunday ... 7 = Saturday), Empty = rings only once. */
    data class SetAlarm(val hour: Int, val minute: Int, val label: String? = null, val days: List<Int> = emptyList(), val vibrate: Boolean? = null) : SystemAction
    data class SetTimer(val seconds: Int, val label: String? = null) : SystemAction
    data object ShowAlarms : SystemAction
    /** Start and end are millisecond timestamps; [allDay] only look at the date. */
    data class AddCalendarEvent(
        val title: String, val beginMs: Long, val endMs: Long? = null, val allDay: Boolean = false,
        val location: String? = null, val description: String? = null,
    ) : SystemAction

    /** After handing it over to the app, no interface (alarm clock, timer) is left; The rest open the app page on the ULTRON-PRO screen. */
    val silent: Boolean get() = this is SetAlarm || this is SetTimer
}

/**
 * The result of the system's actions. [result] The reason for failure is [NOT_SUPPORTED] (no app to follow this action), app_in_use_by_user, launch_failed, etc.;
 * [handledBy] The package name of the app that took over; [nextAlarmBefore] / [[nextAlarmAfter] is the next alarm (millisecond timestamp, not null) reported by the system before or after the action,
 * [alarmReadable] cannot be read when set to false; [showing]: After the action, the ULTRON-PRO screen opens a page with [handledBy] (it should have been quietly set up, but the app opened the interface).
 */
data class SystemActionResult(
    val result: ActionResult,
    val handledBy: String? = null,
    val nextAlarmBefore: Long? = null,
    val nextAlarmAfter: Long? = null,
    val alarmReadable: Boolean = false,
    val showing: Boolean = false,
    /** After batch direct writing of schedules is successful, the calendar provider returns event addresses one by one. */
    val eventUris: List<String> = emptyList(),
) {
    companion object {
        const val NOT_SUPPORTED = "not_supported"
    }
}
