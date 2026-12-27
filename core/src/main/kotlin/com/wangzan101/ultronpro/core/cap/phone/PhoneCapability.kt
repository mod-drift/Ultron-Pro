package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.Paced
import com.wangzan101.ultronpro.core.screen.uistate.DwellStop
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.screen.uistate.PlacePace
import com.wangzan101.ultronpro.core.screen.uistate.dwellStopped
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.screen.uistate.Surface
import com.wangzan101.ultronpro.core.screen.observation.Look
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ArgError
import com.wangzan101.ultronpro.core.tool.PACKAGE_NAME_RE
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.screen.uistate.EffectKind
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.sessions
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Phone: The set of screen tools, open apps, and links on the phone.
 * [pacing] is the rhythm of step-by-step operation within the app (see [AppPacing]): before changing screen actions, pause to limit browsing speed and the number of screens in the app is limited;
 * [appTempo] Give the actual pace of the app by package name ([[AppTempo]]]]] Specify which apps limit browsing speed (screen count, limit);
 * [[idle] gave Shixin a moment of pause on the screen and gently rolled a few times (see [[IdleScroll]).
 */
internal class PhoneCapability(
    val screen: ScreenPort,
    /** Speed Boost Switch deepLinks: Provides tools to open links. */
    val deepLinks: Boolean,
    pacing: AppPacing = AppPacing.Off,
    appTempo: (String) -> AppTempo = { AppTempo.NORMAL },
    appCapped: (String) -> Boolean = { false },
    idle: IdleScroll? = null,
) : Capability {
    val dwell = AppDwell(pacing, appTempo, appCapped, idle)

    override val id = PHONE
    private val tools = PhoneGroup.tools

    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = tools

    override val family = PHONE_FAMILY

    override val surface = Surface(PHONE_FAMILY, screen, declaredTarget = { app ->
        if (!PACKAGE_NAME_RE.matches(app)) throw ArgError("app", "must be an Android package name")
        app
    }, targetNote = "the exact package name of the app")

    /**
     * The phone section follows the tools that open and list the apps; The phone set is kept and not given when collected.
     * App access rules only follow when the user has disabled the app (or the setting does not read): if the list is empty, the mobile tool will not be rejected because of it, and the model does not need this section.
     */
    override fun sections(env: PromptEnv): List<String> {
        if (!env.isOpen(id) || tools.none { it.verb in SECTION_VERBS && it.name in env.offered }) return emptyList()
        val access = screen.appAccess.current()
        return listOfNotNull(
            env.gate(Prompts.capability(PHONE)),
            Prompts.capability(APP_ACCESS).takeIf { access.blocked.isNotEmpty() },
        )
    }

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
        dwell.onIdleScroll = { ctx.sessions[id]?.movedByUltronPro() }
    }

    /** User replied: The number of screens in apps that limit browsing speed will be recalculated (users agree to continue reading). */
    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()

    /** Once external actions within the app are completed, the app no longer sets a screen limit (until the app reaches its own limit for batch contacts and deliveries). */
    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(site, done)

    /**
     * Before changing the screen action, pause according to the app's rhythm: which app is currently in and how many characters on this screen count the most recent screen the model has read.
     * Screen switching actions (tap, swipe, back, button, gesture) in apps that limit browsing speed are stopped once the screen limit is reached, and the page_limit is reported; Typing, clearing, scrolling,
     * Scroll wheels, open other apps, and external actions themselves are not blocked. If you don't perform the next action on the screen (back, press the key, press the direction scroll), you can gently roll a few times while holding it.
     */
    override suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced {
        if (!dwell.paced) return Paced.NONE
        val shown = ctx.sessions[id]?.lastSnapshot
        return try {
            val d = dwell.before(shown?.packageName, shown?.let(::textChars) ?: 0, gate = !outward && verb in BROWSES,
                port = screen.takeIf { verb in IDLE_BEFORE })
            Paced(d.waitMs, d.idleScrolls)
        } catch (e: DwellStop) {
            Paced(stop = dwellStopped(e))
        }
    }

    /** After completing the action: the interface changes drastically or the app changes to a new screen (scrolling down to the remaining content on the same page does not count toward the number of screens). */
    override fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {
        if (!dwell.paced) return
        val effect = result["effect"] as? JsonObject
        val kind = EffectKind.of((effect?.get("kind") as? JsonPrimitive)?.contentOrNull)
        val newScreen = kind == EffectKind.Done || kind == EffectKind.PlaceChanged
        val app = (effect?.get("to") as? JsonPrimitive)?.contentOrNull ?: ctx.sessions[id]?.lastSnapshot?.packageName
        dwell.after(app, newScreen, counts = verb != Verb.Scroll)
    }

    /** Take another look: the current status of the app interface on your phone. */
    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = ctx.sessions[id]?.freshLook(withImage)

    /** After opening the app, watch the splash screen ads for Wanlai in the background (see [SplashAdSkipper.watch]); Replace it when opening the app again. */
    var splashWatch: kotlinx.coroutines.Job? = null

    /** The system command failed several times in a row; Successfully reset the device in one go. */
    var commandFailures = 0

    /** This task has already reminded the system to switch commands back to the dedicated tool: do not execute commands that perform certain tasks afterward. */
    var commandSteered = false

    companion object {
        val KEY = CapabilityKey<PhoneCapability>(PHONE)
        private val SECTION_VERBS = setOf(Verb.LaunchApp, Verb.ListApps)

        /** The section on application access rules (capabilities/app-access.md). */
        private const val APP_ACCESS = "app-access"

        /** Screen switching actions within an app: Limit the number of screens for apps with limited browsing speed. */
        private val BROWSES = setOf(Verb.Tap, Verb.Swipe, Verb.Back, Verb.PressKey, Verb.PhoneGesture)

        /** Actions without clicking the position on the screen: during the previous pause, gently roll a few times without causing the click to go off. */
        private val IDLE_BEFORE = setOf(Verb.Back, Verb.PressKey, Verb.Scroll)

        /** The number of characters shown on one screen (words in the input box and prompts do not count). */
        internal fun textChars(s: ScreenSnapshot): Int =
            s.elements.filter { !it.editable && !it.hint }.sumOf { it.name.codePointCount(0, it.name.length) }

        /** A mobile phone set offers all the tools it might provide. */
        fun tools(): List<AgentTool> = PhoneGroup.tools
    }
}

/** Mobile phone capabilities for this mission. */
internal val ToolContext.phone: PhoneCapability get() = this[PhoneCapability.KEY]!!
