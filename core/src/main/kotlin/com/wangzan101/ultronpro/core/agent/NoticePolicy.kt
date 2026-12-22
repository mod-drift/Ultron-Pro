package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.DIAGNOSTIC_VERBS
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.Verb

/** The reference material to look for after a tool results. */
internal sealed interface KnowledgeLookup {
    /** Data of the front-end App. */
    data class App(val pkg: String) : KnowledgeLookup
    /** Website information; [host] has been lowercase and www. has been removed. Each site is only found when entering for the first time. */
    data class Site(val host: String) : KnowledgeLookup
}

/**
 * What follows a tool result: which description to accompany the attached picture, and which reference material to look for wherever you go. Pure function.
 */
internal object NoticePolicy {
    /** Look at the interface on the web page, read the page, open the web page: you have reached that site. */
    private val SITE_RESULT_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Navigate, Verb.ReadPage)

    /** Description of the picture attached to the result; [offScreen] is true, which means that it is an image file read by a tool that does not move the screen, not a screen image. */
    fun imageNote(verb: Verb?, offScreen: Boolean): String = when {
        // Look back at the supplementary distribution here. It's new for the cropping
        verb == Verb.ViewPastScreens -> Feedback["recalled_note"]
        offScreen -> Feedback["file_image_note"]
        verb in DIAGNOSTIC_VERBS -> Feedback["screenshot_note"]
        // Auto-add to the action; only it's the latest, earlier images will be replaced by reversible positions
        else -> Feedback["action_frame_note"]
    }

    /**
     * Reference materials to look for after arriving at [place]: after looking at the interface of an App, look for this App; after looking at the interface, reading pages, and opening the web page, look for this site by domain name.
     * Whether the same site has been found before is recorded by the caller. [ok] is whether the call was successful or not.
     */
    fun knowledgeAfter(verb: Verb?, place: Place?, ok: Boolean): List<KnowledgeLookup> = when {
        place == null -> emptyList()
        // See the interface, the column elements, or open a App: to the App, and find its data. The opening is not in the top 3, and it is filled in here (the same one does not re-injecate).
        place.kind == PlaceKind.App && (verb == Verb.Observe || verb == Verb.ListElements || verb == Verb.LaunchApp) -> listOf(KnowledgeLookup.App(place.name))
        place.kind == PlaceKind.Site && verb in SITE_RESULT_VERBS && ok -> listOf(KnowledgeLookup.Site(place.name.lowercase().removePrefix("www.")))
        else -> emptyList()
    }
}
