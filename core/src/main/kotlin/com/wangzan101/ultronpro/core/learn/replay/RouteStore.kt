package com.wangzan101.ultronpro.core.learn.replay

import com.wangzan101.ultronpro.core.miniapp.PageValues

/** Practices that have been learned. */
interface RouteStore {
    fun all(): List<Route>
    fun put(r: Route)
    fun remove(id: String)
    fun clear()
    fun count(): Int

    /** Read out the [id] line, rewrite, write back; [change] returns null without change. Implementations for concurrent use must be locked as a whole, and no other changes can be inserted between read and write. */
    fun update(id: String, change: (Route) -> Route?) {
        all().firstOrNull { it.id == id }?.let(change)?.let(::put)
    }

    /** For the same template (based on original character ratio, page values do not differ in markings, see [sameTemplate]) if a route already exists, replace the old one with a new one (see [replacing]). Concurrent implementations must be locked as a whole. */
    fun putReplacing(r: Route) {
        val old = all().filter { sameTemplate(it, r) }
        put(replacing(r, old))
        old.filter { it.id != r.id }.forEach { remove(it.id) }
    }
}

/** Restore a disabled route: clear the error count and follow it again next time. */
fun Route.restored(): Route = copy(disabled = false, consecutiveMisses = 0, missStep = null, consecutiveBlocked = 0, blockedStep = null)

/** In the operation record, the entry "A route was just decommissioned" (the name [com.wangzan101.ultronpro.core.run.record.RunEvent.State], with details being the route number). */
const val ROUTE_DISABLED_STATE = "route_disabled"

/** Same template: Original character ratio (small app page values with a pair of invisible markers, see [PageValues]). */
fun sameTemplate(a: Route, b: Route): Boolean = PageValues.plain(a.template) == PageValues.plain(b.template)

/** Same path: each step has the same tools, parameters, and targets (the anchor point may differ slightly each time the screen is read, so it doesn't count). */
fun samePath(a: Route, b: Route): Boolean =
    a.steps.size == b.steps.size && a.steps.zip(b.steps).all { (x, y) -> x.tool == y.tool && x.argsJson == y.argsJson && x.target == y.target }

/**
 * When replacing old routes with the same template, what should the new route include: the success count is maximized; If the path remains unchanged, the error count and disabled state will be retained
 * (If the same path doesn't match at any previous step, the new record shouldn't be erased); The new approach is to change the path, and the error count starts from zero. If the new route is not named, the old one will be used.
 */
fun replacing(r: Route, old: List<Route>): Route {
    val successes = maxOf(r.successes, old.maxOfOrNull { it.successes } ?: 0)
    // Name (the title chosen during import) If the new route is not present, the old one is used
    val title = r.title ?: old.firstNotNullOfOrNull { it.title }
    val same = old.firstOrNull { samePath(it, r) } ?: return r.copy(successes = successes, title = title)
    return r.copy(successes = successes, consecutiveMisses = same.consecutiveMisses, missStep = same.missStep,
        consecutiveBlocked = same.consecutiveBlocked, blockedStep = same.blockedStep, disabled = same.disabled, title = title)
}
