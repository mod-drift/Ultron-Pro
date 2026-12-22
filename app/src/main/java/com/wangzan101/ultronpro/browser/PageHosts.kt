package com.wangzan101.ultronpro.browser

/**
 * Where the web view of the browser page is hung. There is only one web page tag (placed in the process), but there may be several browser pages at the same time: when the App interface has more than one instance
 * (Open another one from notifications, desktop, and other apps, covering the original one), each instance may stop on the browser page, and will leave a container for the web page.
 * A view can only be hung in one container at the same time. If it is hung in the wrong container (hanging it in the covered one), the user will see nothing.
 *
 * Rules: Hang the place where the container was last returned to the foreground ([started]), and the same new one will be taken later. After leaving that area, I moved to the rest of the room and returned to the front desk recently.
 * [close] tells the caller whether it is the last place: the web page will be closed only when the last place is gone (and not the screen is turned). Leaving the browser page elsewhere will not close the web page that others are looking at.
 *
 * [C] is the container for the view, and [A] is the interface where this is located (to replace the view environment when mounted). Only call the main line.
 */
class PageHosts<C : Any, A : Any> {
    /** A browser page. */
    class Host<C : Any, A : Any>(val activity: A) {
        /** This is the container reserved for the web page at this moment; it is null when there is no open web page. */
        var container: C? = null
            internal set
        internal var startedAt = 0L
    }

    private val hosts = mutableListOf<Host<C, A>>()
    private var clock = 0L

    /** This enters the browser page. */
    fun open(host: Host<C, A>) {
        if (host !in hosts) hosts += host
    }

    /** This point has left the browser page (or the interface is gone); returning true means that there is no other browser page. */
    fun close(host: Host<C, A>): Boolean {
        hosts.remove(host)
        host.container = null
        return hosts.isEmpty()
    }

    /** This is back to the front desk (visible). */
    fun started(host: Host<C, A>) {
        host.startedAt = ++clock
    }

    /** The container here is present or missing. */
    fun setContainer(host: Host<C, A>, container: C?) {
        host.container = container
    }

    /** The place where the view should be hung: the one that has recently returned to the foreground among the several places on the browser page where there are containers; if not, it is null. */
    fun target(): Host<C, A>? =
        hosts.withIndex().filter { it.value.container != null }
            .maxWithOrNull(compareBy<IndexedValue<Host<C, A>>>({ it.value.startedAt }, { it.index }))?.value
}
