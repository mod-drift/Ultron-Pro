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
 *Mobile phone: A set of screen tools, open apps and links on the mobile phone.
 * [pacing] is the rhythm of step-by-step operations in the App (see [AppPacing]): make up for the pause before changing the screen action, and limit the number of screens in the App that limits the browsing speed;
 * [appTempo] gives the actual rhythm of this App according to the package name ([AppTempo]), [appCapped] tells which apps limit the browsing speed (screen count, upper limit);
 * [idle] gives a new way to lightly scroll a few times on a screen (see [IdleScroll]).
 */
internal class PhoneCapability(
    val screen: ScreenPort,
    /** Speed-up switch deepLinks: Provides tools for opening links. */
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
     * The mobile phone group follows the tools for opening and listing apps; the mobile phone group is not given when it is stored.
     * The rules for application access are only followed when the user has disabled the App (or the settings cannot be read): when the list is empty, the mobile tool will not be rejected because of it, and the model does not need this section.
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

    /** The user answered: The number of screens for apps that limit browsing speed will be recalculated (the user agreed and continued to browse). */
    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()

    /** After the external actions in the App are completed, the App will no longer set an upper limit on the number of screens (batch contact and delivery will reach the upper limit of the App itself). */
    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(site, done)

    /**
     * Before changing the screen, stop according to the rhythm in the app: which app you are in at the moment and the number of words on this screen are calculated based on the screen that the model recently read.
     * The actions of changing screens in the app (click, slide, return, key press, gesture) will not be performed when the upper limit of the number of screens is reached in the app that limits the browsing speed, and page_limit will be reported; typing, clearing, scrolling,
     * Turning the scroll wheel, opening other apps and external actions are not blocked. When the next action is not performed according to the position on the screen (return, press the button, scroll according to the direction), you can roll lightly a few times while staying.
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

    /** The action is completed: the interface has changed drastically or the app has been changed to a new screen (scrolling down to read the remaining content on the same page does not count as the number of screens entered). */
    override fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {
        if (!dwell.paced) return
        val effect = result["effect"] as? JsonObject
        val kind = EffectKind.of((effect?.get("kind") as? JsonPrimitive)?.contentOrNull)
        val newScreen = kind == EffectKind.Done || kind == EffectKind.PlaceChanged
        val app = (effect?.get("to") as? JsonPrimitive)?.contentOrNull ?: ctx.sessions[id]?.lastSnapshot?.packageName
        dwell.after(app, newScreen, counts = verb != Verb.Scroll)
    }

    /** Take another look: the interface status of the App on the phone at this moment. */
    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = ctx.sessions[id]?.freshLook(withImage)

    /** After opening the App, watch the late opening screen advertisement in the background (see [SplashAdSkipper.watch]); replace it when opening the App again. */
    var splashWatch: kotlinx.coroutines.Job? = null

    /** The system command fails several times in a row; it is cleared once it succeeds. */
    var commandFailures = 0

    /** This task has reminded the system command to switch back to the special tool: commands to do those types of things in the future will not be executed. */
    var commandSteered = false

    companion object {
        val KEY = CapabilityKey<PhoneCapability>(PHONE)
        private val SECTION_VERBS = setOf(Verb.LaunchApp, Verb.ListApps)

        /** The section that applies access rules (capabilities/app-access.md). */
        private const val APP_ACCESS = "app-access"

        /** The action of changing screens in the App: The number of screens in the App that is restricted by browsing speed is limited. */
        private val BROWSES = setOf(Verb.Tap, Verb.Swipe, Verb.Back, Verb.PressKey, Verb.PhoneGesture)

        /** Actions that do not follow the position on the screen: rolling a few times during the previous stop will not cause it to deviate. */
        private val IDLE_BEFORE = setOf(Verb.Back, Verb.PressKey, Verb.Scroll)

        /** The number of words displayed on one screen (words in the input box and prompts are not counted). */
        internal fun textChars(s: ScreenSnapshot): Int =
            s.elements.filter { !it.editable && !it.hint }.sumOf { it.name.codePointCount(0, it.name.length) }

        /** All tools that may be provided by the mobile set. */
        fun tools(): List<AgentTool> = PhoneGroup.tools
    }
}

/** Mobile phone capabilities for this task. */
internal val ToolContext.phone: PhoneCapability get() = this[PhoneCapability.KEY]!!
