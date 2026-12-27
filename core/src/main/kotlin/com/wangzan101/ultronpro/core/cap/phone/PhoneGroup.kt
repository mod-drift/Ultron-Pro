package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.ScreenFamily
import com.wangzan101.ultronpro.core.screen.uistate.tools.ScreenTool
import com.wangzan101.ultronpro.core.tool.AgentTool

/** The ID of the phone's capability is also the prefix of the phone's tool name. */
const val PHONE = "phone"

/** The snapshotId for phone screen readers starts with this (both random and stable port numbers). Just by looking at the number, you can tell it's from the phone. */
const val PHONE_SNAPSHOT_PREFIX = "p"

/** The set of screen tools on the phone: the experience route only memorizes what to do on the phone. */
internal val PHONE_FAMILY = ScreenFamily(PHONE, snapshotPrefix = PHONE_SNAPSHOT_PREFIX, routable = true, sandboxCallable = true, ownPrompts = setOf("observe", "back", "scroll", "type_text", "clear_text"))

/** A tool exclusive to mobile phones. */
internal interface PhoneTool : AgentTool {
    override val capability: String get() = PHONE
    override val sandboxCallable: Boolean get() = true
}

/**
 * Phone set: the set of screen tools (screen reading, image viewing, tapping, swiping, input, keys, diagnostic screen), plus listing, opening apps, and links,
 * Mark whether the app should be left on or closed when a task is finished, and set alarms, timers, schedules, and scroll wheels via the system's standard interface. In the order they are sent to the model.
 */
internal object PhoneGroup {
    val tools: List<AgentTool> = ScreenTool.of(PHONE_FAMILY) + listOf(
        PhoneQuery, PhoneFind, PhoneExtract, PhoneCollect, PhoneWait, PhoneEventTool,
        PhoneDialog, PhoneGesture, SetWheel, PhoneRun, DoEach, PhoneCommand, ListApps, LaunchApp, TakeUserApp, PresentToUser, AppAfterTask, ShareText, ShareAudio, ShareImage, ShareVideo, OpenLink,
        SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents,
    )
}
