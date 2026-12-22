package com.wangzan101.ultronpro.device

/**
 * Where to read the lock screen credentials page: first use the accessible window list of the home screen; when there is no SystemUI window in it (the entire list is empty when the screen is locked in some systems, #307),
 * Back to the old screen list, the root of the active window. Backline only "Where to read" and only SystemUI content
 * According to the button, it is still only directed to SystemUI.
 */
internal object KeyguardRoots {
    enum class Source(val tag: String) { Display("display"), Legacy("legacy"), ActiveRoot("active_root"), None("none") }

    data class Pick<W>(val source: Source, val roots: List<W>)

    fun <W> pick(display: List<W>, legacy: () -> List<W>, activeRoot: () -> W?, systemUi: (W) -> Boolean): Pick<W> {
        display.filter(systemUi).takeIf { it.isNotEmpty() }?.let { return Pick(Source.Display, it) }
        legacy().filter(systemUi).takeIf { it.isNotEmpty() }?.let { return Pick(Source.Legacy, it) }
        activeRoot()?.takeIf(systemUi)?.let { return Pick(Source.ActiveRoot, listOf(it)) }
        return Pick(Source.None, emptyList())
    }
}
