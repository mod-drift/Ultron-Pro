package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.ScreenFamily
import com.wangzan101.ultronpro.core.screen.uistate.tools.ScreenTool
import com.wangzan101.ultronpro.core.tool.AgentTool

/** The cell phone capability, id, is also prefixed to the name of the phone set of tools. */
const val PHONE = "phone"

/** The snapshotId of mobile phone screen reading starts with it (both the random number and the stable number of the port). You can tell it belongs to the mobile phone by looking at the number. */
const val PHONE_SNAPSHOT_PREFIX = "p"

/** The set of screen tools for mobile phones: the experience route only remembers the methods on the mobile phone. */
internal val PHONE_FAMILY = ScreenFamily(PHONE, snapshotPrefix = PHONE_SNAPSHOT_PREFIX, routable = true, sandboxCallable = true, ownPrompts = setOf("observe", "back", "scroll", "type_text", "clear_text"))

/** Mobile-specific tools. */
internal interface PhoneTool : AgentTool {
    override val capability: String get() = PHONE
    override val sandboxCallable: Boolean get() = true
}

/**
 * A set of mobile phones: a set of screen tools (screen reading, picture viewing, point, slide, input, keystrokes, diagnostic screen), plus listing, opening apps and links,
 * Marks whether to keep or turn off App at the end of the mission, setting alarm clocks, timers, schedules, and rollers through the standard interface of the system.
 */
internal object PhoneGroup {
    val tools: List<AgentTool> = ScreenTool.of(PHONE_FAMILY) + listOf(
        PhoneQuery, PhoneFind, PhoneExtract, PhoneCollect, PhoneWait, PhoneEventTool,
        PhoneDialog, PhoneGesture, SetWheel, PhoneRun, DoEach, PhoneCommand, ListApps, LaunchApp, TakeUserApp, PresentToUser, AppAfterTask, ShareText, ShareAudio, ShareImage, ShareVideo, OpenLink,
        SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents,
    )
}
