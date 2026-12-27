package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.DIAGNOSTIC_VERBS
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.Verb

/** After a tool result, you need to search for references according to it. */
internal sealed interface KnowledgeLookup {
    /** Information about the frontend app. */
    data class App(val pkg: String) : KnowledgeLookup
    /** Website materials; [host] lowercased, remove www., each site is only found on the first entry. */
    data class Site(val host: String) : KnowledgeLookup
}

/**
 * What to follow after a tool's result: which caption to accompany the image, and which reference to look for when you arrive. Pure function.
 */
internal object NoticePolicy {
    /** On a webpage, browse the interface, read the page, open the webpage: which site you have arrived. */
    private val SITE_RESULT_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Navigate, Verb.ReadPage)

    /** Explanation of the illustrations attached to the results; [offScreen] If set to true, it means the image file is read by a tool that does not move the screen, not the screen image. */
    fun imageNote(verb: Verb?, offScreen: Boolean): String = when {
        // Looking back at the reposted image here, for cropping it is a new image
        verb == Verb.ViewPastScreens -> Feedback["recalled_note"]
        offScreen -> Feedback["file_image_note"]
        verb in DIAGNOSTIC_VERBS -> Feedback["screenshot_note"]
        // Automatically attached screen after a successful action; Only the latest ones will be replaced with replayable placeholders for earlier footage
        else -> Feedback["action_frame_note"]
    }

    /**
     * After reaching [place], look for references: look for an app interface and then find that app's interface; When viewing the webpage, reading pages, or opening a webpage, you can search for the site by domain name.
     * Whether the same site has been found by the caller. [ok] This time the call failed.
     */
    fun knowledgeAfter(verb: Verb?, place: Place?, ok: Boolean): List<KnowledgeLookup> = when {
        place == null -> emptyList()
        // Look at the interface, column elements, or open an app: when you arrive at that app, find its information. If you opened it and wasn't in the top 3 at the start, add it here (the same batch won't be reinjected).
        place.kind == PlaceKind.App && (verb == Verb.Observe || verb == Verb.ListElements || verb == Verb.LaunchApp) -> listOf(KnowledgeLookup.App(place.name))
        place.kind == PlaceKind.Site && verb in SITE_RESULT_VERBS && ok -> listOf(KnowledgeLookup.Site(place.name.lowercase().removePrefix("www.")))
        else -> emptyList()
    }
}
