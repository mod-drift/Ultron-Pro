package com.wangzan101.ultronpro.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProTheme

/** Page in App. The dialog is the root page, everything else goes in from it (or from settings), and when you return, you go back to the page you came in from. */
enum class Route { Chat, Settings, Memory, Skills, Plans, Browser, Files, Run, Source, PhoneSetup, Models, Usage, SpeechModel, VoiceModel, ImageModel, Welcome, ModelSetup, About, License, UpdateMirrors, Teach, Calls, Report, Playback, Persona, VoiceCatalog, RealtimeVoice, VoiceServices, CallMode, CallThink, VoiceCall, VideoModel, VoicePacks, MiniApps }

/** The overall style of the page. */
enum class PageStyle {
    /** Simple list: light gray page, pure white grouping (settings and list pages entered from settings and sidebar). */
    PlainList,
    /** Customize the page style: dialogue pages, calls, getting started processes, running records and other pages that are not grouped lists. */
    Own,
}

/**
 * Which style to use for each page can only be determined here. `UltronProRoot` will be applied uniformly according to it. The page and the call site will no longer have their own layers.
 *Written as exhaustive when: When adding a new page, the compiler will ask you to choose one here, so it will not be missed.
 */
val Route.style: PageStyle
    get() = when (this) {
        Route.Settings, Route.Models, Route.Usage, Route.SpeechModel, Route.VoiceModel, Route.ImageModel, Route.VideoModel,
        Route.VoicePacks, Route.VoiceServices, Route.VoiceCatalog, Route.RealtimeVoice, Route.CallMode, Route.CallThink,
        Route.Persona, Route.About, Route.License, Route.UpdateMirrors, Route.Browser, Route.Files, Route.Memory, Route.Skills,
        Route.Plans, Route.MiniApps, Route.PhoneSetup, Route.Teach, Route.Calls,
        -> PageStyle.PlainList
        Route.Chat, Route.Welcome, Route.ModelSetup, Route.VoiceCall, Route.Run, Route.Source,
        Route.Report, Route.Playback,
        -> PageStyle.Own
    }

/** Press [style] to apply the corresponding color matching and component style to the page. */
@Composable
fun RouteStyle(style: PageStyle, content: @Composable () -> Unit) {
    when (style) {
        PageStyle.PlainList -> com.wangzan101.ultronpro.ui.components.PlainListTheme(content)
        PageStyle.Own -> content()
    }
}

/**
 * Page stack: The bottom is always the conversation page. [push] goes to the next page, [back] goes back to the previous page (returns false when the dialog page is already in, and leaves it to the system to exit).
 * The return key and the return button on the page use the same [back], so they are always consistent.
 */
@Stable
class NavStack(initial: List<Route> = listOf(Route.Chat), fromDrawer: Boolean = false) {
    var stack: List<Route> by mutableStateOf(normalize(initial))
        private set

    /** This list of pages is entered from the sidebar: when returning to the conversation page, you must return to the open sidebar. */
    private var fromDrawer = fromDrawer && stack.size > 1

    /** The page just entered from the sidebar has returned to the conversation page. The sidebar should be reopened; after opening, call [drawerReopened]. */
    var reopenDrawer: Boolean by mutableStateOf(false)
        private set

    /** Incremented every time external jump or system sharing returns to the conversation page, so that the expanded sidebar will be collapsed together. */
    var resetSerial: Int by mutableStateOf(0)
        private set

    val current: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    /** Advance one page; do not push the stack again when already on this page. */
    fun push(route: Route) {
        if (route == Route.Chat) return reset()
        if (current != route) stack = stack + route
    }

    /** Enter one page from the sidebar: When you return all the way to the conversation page, the sidebar is open. */
    fun pushFromDrawer(route: Route) {
        fromDrawer = true
        push(route)
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        stack = stack.dropLast(1)
        if (!canGoBack && fromDrawer) {
            fromDrawer = false
            reopenDrawer = true
        }
        return true
    }

    /** Put [route] on the top: if it is already on the stack, return it (the page above is closed), if it is not there, push it in. */
    fun bringToTop(route: Route) {
        if (route == Route.Chat) return reset()
        val at = stack.indexOf(route)
        stack = if (at < 0) stack + route else stack.take(at + 1)
    }

    /** [route] Leave the page stack: when it is at the top, it is to go back one page; when it is at the bottom, it is removed; it does not stay in the stack. */
    fun leave(route: Route) {
        if (route == Route.Chat || route !in stack) return
        if (current == route) back() else stack = stack - route
    }

    fun drawerReopened() {
        reopenDrawer = false
    }

    /** Only the dialogue page and [route] are left (used for every step of getting started for the first time). */
    fun show(route: Route) {
        fromDrawer = false
        stack = normalize(listOf(route))
    }

    /** Return to the conversation page (when a conversation is opened). */
    fun reset() {
        fromDrawer = false
        reopenDrawer = false
        stack = listOf(Route.Chat)
        resetSerial++
    }

    companion object {
        private const val DRAWER_MARK = "fromDrawer"

        private fun normalize(list: List<Route>): List<Route> =
            listOf(Route.Chat) + list.filter { it != Route.Chat }

        val Saver: Saver<NavStack, ArrayList<String>> = Saver(
            save = { ArrayList(it.stack.map(Route::name) + listOfNotNull(DRAWER_MARK.takeIf { _ -> it.fromDrawer })) },
            restore = { names ->
                NavStack(names.mapNotNull { n -> Route.entries.firstOrNull { it.name == n } }, fromDrawer = DRAWER_MARK in names)
            },
        )
    }
}

@Composable
fun rememberNavStack(first: Route = Route.Chat): NavStack =
    rememberSaveable(saver = NavStack.Saver) { NavStack(listOf(first)) }

/**
 * The interface status of each page when changing pages (scroll position, input box, expanded subpages...). The rules are the same as the return stack:
 * Keep the page when it is still pressed on the stack (shallower than the current page), press return to restore it; exit the stack (return to a shallower page, change the same layer to another page) and discard it.
 * The next time you come back from the entrance is a new page. Pages where [keep] is true are always retained (root pages such as conversation pages and personal assistants can be switched back and forth).
 *
 * Remember by the caller outside the page change animation: [NavSlide] will be reorganized when the page frame (sidebar resident/drawer) changes form, and the state cannot be lost.
 */
@Stable
class PageStates internal constructor(
    internal val holder: SaveableStateHolder,
    private val depths: HashMap<String, Int>,
    private val keep: (String) -> Boolean,
) {
    /** Enter [key] this page (level [depth]): other pages at the same level and deeper have been popped out of the stack, discarding their stored status. */
    internal fun enter(key: String, depth: Int) {
        for (gone in stalePages(depths, key, depth, keep)) {
            depths -= gone
            holder.removeState(gone)
        }
        depths[key] = depth
    }

    internal companion object {
        /** The page that should be discarded when entering [key]/[depth]: the level is not shallower than it, it is not itself, and it is not a resident page. */
        fun stalePages(known: Map<String, Int>, key: String, depth: Int, keep: (String) -> Boolean): List<String> =
            known.filter { (k, d) -> k != key && d >= depth && !keep(k) }.keys.toList()

        val DepthsSaver: Saver<HashMap<String, Int>, ArrayList<String>> = Saver(
            save = { m -> ArrayList(m.map { (k, d) -> "$d:$k" }) },
            restore = { list -> HashMap(list.associate { it.substringAfter(':') to it.substringBefore(':').toInt() }) },
        )
    }
}

@Composable
fun rememberPageStates(keep: (String) -> Boolean = { false }): PageStates {
    val holder = rememberSaveableStateHolder()
    val depths = rememberSaveable(saver = PageStates.DepthsSaver) { HashMap() }
    return remember(holder, depths) { PageStates(holder, depths, keep) }
}

/**
 * Sliding push transition for page switching: [depth] The new page slides in from the right when it becomes darker, and the old page moves slightly to the left (parallax), and the opposite direction occurs when it becomes lighter.
 *Same-level replacement is handled by push; when the system turns off animation ([UltronProTheme.reduceMotion]), it is replaced directly.
 * Use the value of [targetState] in the content (the old page is still there during the animation), do not read the real-time status of the navigation.
 *
 * When [states] is given, the interface state of each page is stored according to [pageKey] (see [PageStates] for rules), and the same [pageKey] is regarded as the same page:
 * Only if the page data changes, the page change effect will not be repeated, and two pages with the same name will not be in the combination tree at the same time.
 */
@Composable
fun <T> NavSlide(
    targetState: T,
    depth: (T) -> Int,
    modifier: Modifier = Modifier,
    states: PageStates? = null,
    pageKey: (T) -> String = { it.toString() },
    content: @Composable AnimatedContentScope.(T) -> Unit,
) {
    val reduce = UltronProTheme.reduceMotion
    if (states != null) {
        val key = pageKey(targetState)
        val level = depth(targetState)
        SideEffect { states.enter(key, level) }
    }
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        transitionSpec = {
            if (reduce) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                val slide = tween<IntOffset>(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)
                val forward = depth(targetState) >= depth(initialState)
                val spec = if (forward) {
                    (slideInHorizontally(slide) { it } + fadeIn(tween(140, easing = UltronProMotion.Decelerate))) togetherWith
                        (slideOutHorizontally(slide) { -it / UltronProMotion.NAV_PARALLAX } + fadeOut(tween(200, easing = UltronProMotion.Decelerate)))
                } else {
                    (slideInHorizontally(slide) { -it / UltronProMotion.NAV_PARALLAX } + fadeIn(tween(180, easing = UltronProMotion.Decelerate))) togetherWith
                        (slideOutHorizontally(slide) { it } + fadeOut(tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)))
                }
                spec.apply { targetContentZIndex = if (forward) 1f else -1f }
            }
        },
        label = "nav-slide",
        contentKey = { if (states != null) pageKey(it) else it },
    ) { page ->
        if (states != null) states.holder.SaveableStateProvider(pageKey(page)) { content(page) }
        else content(page)
    }
}
