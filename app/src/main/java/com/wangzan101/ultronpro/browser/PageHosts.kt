package com.wangzan101.ultronpro.browser

/**
 * Where the browser page view is hung. There is only one webpage tag (placed in the process), but the browser page may have several at the same time: when the app's interface has more than one instance
 * (From notifications, desktop, or other apps, you open another one and overlay the original one), each instance may remain on the browser page, leaving a container for the webpage.
 * A view can only be hung in one container at a time; if it's placed in the wrong container (the covered one), the user will see a blank space.
 *
 * Rule: Hang the container in several places where it most recently returned to the front desk ([started]), and take the new one after that. After leaving that spot, I switched to the next one who recently returned to the front desk.
 * [close] Tell the caller whether the page is the last place: only after the last stop (and not the screen rotation) will the webpage be closed; leaving the browser page elsewhere does not close the webpage the other person is currently viewing.
 *
 * [C] is the container hosting the view, and [A] is the interface where this location is located (when attached, the view's environment is changed to it). Only called on the main thread.
 */
class PageHosts<C : Any, A : Any> {
    /** A browser page. */
    class Host<C : Any, A : Any>(val activity: A) {
        /** This is the container reserved for the webpage at this moment; Null when no webpage is open. */
        var container: C? = null
            internal set
        internal var startedAt = 0L
    }

    private val hosts = mutableListOf<Host<C, A>>()
    private var clock = 0L

    /** This leads to the browser page. */
    fun open(host: Host<C, A>) {
        if (host !in hosts) hosts += host
    }

    /** This part leaves the browser page (or the interface is missing); Returning true means there are no other browser pages left. */
    fun close(host: Host<C, A>): Boolean {
        hosts.remove(host)
        host.container = null
        return hosts.isEmpty()
    }

    /** This place returned to the front desk (now visible). */
    fun started(host: Host<C, A>) {
        host.startedAt = ++clock
    }

    /** The container here may or may not be there. */
    fun setContainer(host: Host<C, A>, container: C?) {
        host.container = container
    }

    /** The place where the view should hang: still on the browser page, in several containers that recently returned to the foreground; Not null. */
    fun target(): Host<C, A>? =
        hosts.withIndex().filter { it.value.container != null }
            .maxWithOrNull(compareBy<IndexedValue<Host<C, A>>>({ it.value.startedAt }, { it.index }))?.value
}
