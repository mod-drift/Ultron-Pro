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

/** Pages within the app. The conversation is the root page; the rest enters from it (or from settings) and returns to the page it came from. */
enum class Route { Chat, Settings, Memory, Skills, Plans, Browser, Files, Run, Source, PhoneSetup, Models, Usage, SpeechModel, VoiceModel, ImageModel, Welcome, ModelSetup, About, License, UpdateMirrors, Teach, Calls, Report, Playback, Persona, VoiceCatalog, RealtimeVoice, VoiceServices, CallMode, CallThink, VoiceCall, VideoModel, VoicePacks, MiniApps }

/** Overall style of the page. */
enum class PageStyle {
    /** Minimalist lists: light gray pages, pure white grouping (settings and list pages accessible from settings and sidebar). */
    PlainList,
    /** Pages should be styled accordingly: chat pages, calls, getting started with workflows, and runlogs are not grouped list pages. */
    Own,
}

/**
 * Which style to use for each page is determined only here; `UltronProRoot` is uniformly applied, so the page and call points are no longer wrapped separately.
 * When: When adding a new page, the compilation's request to choose one will be made here, so nothing will be missed.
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

/** Press [style] to apply the corresponding color scheme and component styles to the page. */
@Composable
fun RouteStyle(style: PageStyle, content: @Composable () -> Unit) {
    when (style) {
        PageStyle.PlainList -> com.wangzan101.ultronpro.ui.components.PlainListTheme(content)
        PageStyle.Own -> content()
    }
}

/**
 * Page stack: Always the talk page at the bottom. [push] moves up one page, [back] returns to the previous page (returns false when already on the dialog page, handing over to the system to exit).
 * The back key and the back button on the page follow the same [back], so they always match.
 */
@Stable
class NavStack(initial: List<Route> = listOf(Route.Chat), fromDrawer: Boolean = false) {
    var stack: List<Route> by mutableStateOf(normalize(initial))
        private set

    /** This string of pages is accessed from the sidebar: when returning to the dialog page, you must return to the open sidebar. */
    private var fromDrawer = fromDrawer && stack.size > 1

    /** The page you just entered from the sidebar has returned to the talk page, so the sidebar should be reopened; Turn on the backkey [drawerReopened]. */
    var reopenDrawer: Boolean by mutableStateOf(false)
        private set

    /** Increment each time you jump outside or when the system shares back to the chat page, folding the expanded sidebar as well. */
    var resetSerial: Int by mutableStateOf(0)
        private set

    val current: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    /** One page in; Do not push the stack again while on this page. */
    fun push(route: Route) {
        if (route == Route.Chat) return reset()
        if (current != route) stack = stack + route
    }

    /** Entering a page from the sidebar: After that, when you return all the way to the dialog page, the sidebar is open. */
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

    /** Put [route] at the top: if it's already on the stack, roll it back (close the top page); if not, push it in. */
    fun bringToTop(route: Route) {
        if (route == Route.Chat) return reset()
        val at = stack.indexOf(route)
        stack = if (at < 0) stack + route else stack.take(at + 1)
    }

    /** [route] Leaving the page stack: At the top, it moves back one page; when pressed down, it is removed; Not moving inside the stack. */
    fun leave(route: Route) {
        if (route == Route.Chat || route !in stack) return
        if (current == route) back() else stack = stack - route
    }

    fun drawerReopened() {
        reopenDrawer = false
    }

    /** Only the dialogue page and [route] layers are left (for every step of beginners). */
    fun show(route: Route) {
        fromDrawer = false
        stack = normalize(listOf(route))
    }

    /** Return to the conversation page (when opening a conversation). */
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
 * The interface state of each page during page changes (scroll position, input box, expanded subpages, ......). The rules are consistent with the return stack:
 * If the page is still on the stack (lighter than the current page), leave it and press back to restore it to its original state; Exit the stack (return to a shallower page, switch to another page in the same layer) and then discard it,
 * The next time you come back through the entrance is a new page. [keep] The real page is kept (back and forth between talk pages, personal assistants, and other root pages).
 *
 * When the caller remembers outside the page change animation: when the page frame (sidebar resident / drawer) changes form, [NavSlide] will be recombined, and the state cannot be lost accordingly.
 */
@Stable
class PageStates internal constructor(
    internal val holder: SaveableStateHolder,
    private val depths: HashMap<String, Int>,
    private val keep: (String) -> Boolean,
) {
    /** Entering the [key] page (hierarchy [depth]): Other pages on the same level and deeper have been unpacked, discarding their stored state. */
    internal fun enter(key: String, depth: Int) {
        for (gone in stalePages(depths, key, depth, keep)) {
            depths -= gone
            holder.removeState(gone)
        }
        depths[key] = depth
    }

    internal companion object {
        /** Pages to be discarded when entering [key]/[depth]: hierarchy is not lower than it, not itself, and not a resident page. */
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
 * Sliding slide transition for page transitions: [depth] When darkening, new pages slide in from the right, old pages shift slightly to the left (parallax), and when shallow, they reverse.
 * Same-level substitutions are treated as push-in; When the system turns off animations ([UltronProTheme.reduceMotion]), they are replaced directly.
 * Use the value [targetState] in the content (the old page remains during the animation), and do not read the real-time navigation status.
 *
 * When [states] is given, the interface state on each page is stored as [pageKey] (see rules in [PageStates]), and [pageKey] is considered the same page:
 * However, page data changes won't replay page change animations, nor will two pages with the same name appear simultaneously in the composition tree.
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
