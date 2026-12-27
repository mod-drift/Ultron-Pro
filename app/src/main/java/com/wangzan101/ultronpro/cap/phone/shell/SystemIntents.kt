package com.wangzan101.ultronpro.cap.phone.shell

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import com.wangzan101.ultronpro.core.screen.uistate.SystemAction

/**
 * The system operates standard Android intents: setting alarms, timers, opening the alarm list (AlarmClock), and opening a pre-filled new schedule (inserted page of CalendarContract).
 * First, write it as [Spec] unrelated to Android (single test direct comparison), then switch to [Intent]. The built-in assistant only allows these types ([allowed]) and does not initiate arbitrary intents on behalf of ULTRON-PRO.
 */
object SystemIntents {
    /** Schedule insertion page matches by type: directly specify the type, without relying on the calendar provider to check (it needs calendar visibility). */
    const val EVENTS_TYPE = "vnd.android.cursor.dir/event"
    const val EVENTS_URI = "content://${CalendarContract.AUTHORITY}/events"

    /** ULTRON-PRO compatibility self-check page: The built-in assistant recognizes this component and opens it directly on the ULTRON-PRO screen as a shell, without pressing [allowed]. */
    const val OWN_PAGE_CLASS = "com.wangzan101.ultronpro.selfcheck.SelfCheckTargetActivity"

    /** Main interface of ULTRON-PRO: The capability layer opens it by component name, without referencing classes in the interface layer. */
    const val MAIN_PAGE_CLASS = "com.wangzan101.ultronpro.ui.MainActivity"

    /** A page that can accept this intent; [system] is a built-in system app. */
    data class Handler(val packageName: String, val className: String, val system: Boolean)

    /**
     * Give it to whom: only one is it; If the user has set the default ([defaultPackage], the system parses packages according to default, not a selector), using the default one;
     * Otherwise, first pick the system built-in one, then press the order. Directly specify that page: Quietly set actions shouldn't leave a "Which one" checkbox on the ULTRON-PRO screen.
     * Not null (not supported, model rolls back to the interface).
     */
    fun choose(handlers: List<Handler>, defaultPackage: String?): Handler? =
        handlers.singleOrNull()
            ?: handlers.firstOrNull { it.packageName == defaultPackage }
            ?: handlers.firstOrNull { it.system }
            ?: handlers.firstOrNull()

    /** Contents of an intent: actions, data and types, additional values (only Int, Long, Boolean, String, integer list). */
    data class Spec(val action: String, val data: String? = null, val type: String? = null, val extras: Map<String, Any> = emptyMap())

    fun spec(a: SystemAction): Spec = when (a) {
        is SystemAction.SetAlarm -> Spec(AlarmClock.ACTION_SET_ALARM, extras = buildMap {
            put(AlarmClock.EXTRA_HOUR, a.hour)
            put(AlarmClock.EXTRA_MINUTES, a.minute)
            // Interface without clock: Set it directly
            put(AlarmClock.EXTRA_SKIP_UI, true)
            a.label?.let { put(AlarmClock.EXTRA_MESSAGE, it) }
            if (a.days.isNotEmpty()) put(AlarmClock.EXTRA_DAYS, ArrayList(a.days))
            a.vibrate?.let { put(AlarmClock.EXTRA_VIBRATE, it) }
        })
        is SystemAction.SetTimer -> Spec(AlarmClock.ACTION_SET_TIMER, extras = buildMap {
            put(AlarmClock.EXTRA_LENGTH, a.seconds)
            put(AlarmClock.EXTRA_SKIP_UI, true)
            a.label?.let { put(AlarmClock.EXTRA_MESSAGE, it) }
        })
        SystemAction.ShowAlarms -> Spec(AlarmClock.ACTION_SHOW_ALARMS)
        is SystemAction.AddCalendarEvent -> Spec(Intent.ACTION_INSERT, EVENTS_URI, EVENTS_TYPE, buildMap {
            put(CalendarContract.Events.TITLE, a.title)
            put(CalendarContract.EXTRA_EVENT_BEGIN_TIME, a.beginMs)
            a.endMs?.let { put(CalendarContract.EXTRA_EVENT_END_TIME, it) }
            if (a.allDay) put(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
            a.location?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
            a.description?.let { put(CalendarContract.Events.DESCRIPTION, it) }
        })
    }

    /** The built-in assistant only starts these types for ULTRON-PRO: actions are in the table, and only the schedule can be inserted. */
    fun allowed(action: String?, data: String?): Boolean = when (action) {
        AlarmClock.ACTION_SET_ALARM, AlarmClock.ACTION_SET_TIMER, AlarmClock.ACTION_SHOW_ALARMS -> data == null
        Intent.ACTION_INSERT -> data == EVENTS_URI
        else -> false
    }

    fun toIntent(s: Spec): Intent {
        val i = Intent(s.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        when {
            s.data != null && s.type != null -> i.setDataAndType(Uri.parse(s.data), s.type)
            s.data != null -> i.data = Uri.parse(s.data)
            s.type != null -> i.type = s.type
        }
        for ((k, v) in s.extras) when (v) {
            is Int -> i.putExtra(k, v)
            is Long -> i.putExtra(k, v)
            is Boolean -> i.putExtra(k, v)
            is String -> i.putExtra(k, v)
            is ArrayList<*> -> i.putIntegerArrayListExtra(k, ArrayList(v.filterIsInstance<Int>()))
            else -> error("unsupported extra $k")
        }
        return i
    }
}
