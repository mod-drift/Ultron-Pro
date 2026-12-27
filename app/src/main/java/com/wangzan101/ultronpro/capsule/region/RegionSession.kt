package com.wangzan101.ultronpro.capsule.region

import kotlinx.coroutines.Job

/**
 * An ongoing frame selection: running its coroutine and the freeze frame window spread out on the screen. The freeze frame is opened directly on the floating host and does not belong to the several window tubes of the capsule.
 * Therefore, when the capsule is put away or removed (the screen is locked, the screen is turned off, the full-screen App, ULTRON-PRO comes to the front desk, the capsule is closed, the service is changed), it must be closed together by [end]:
 * Cancel the coroutine and select your own ending (restore the hidden floating layer, reset the screenshot mark), and then turn off the freeze frame.
 */
internal class RegionSession {
    private var job: Job? = null
    private var close: (() -> Unit)? = null

    /** Start by box selection: note down the coroutine running it. */
    fun begin(job: Job) {
        this.job = job
        close = null
    }

    /** The Freeze Frame window opens: note how to close it. */
    fun attach(close: () -> Unit) {
        this.close = close
    }

    /** This time the selection ended by itself (completed, canceled, or canceled by [end]). */
    fun finished(job: Job) {
        if (this.job !== job) return
        this.job = null
        close = null
    }

    /** To retract or dismantle the capsule: Cancel the ongoing frame selection and turn off the freeze frame. Do nothing if there is no box selected. */
    fun end() {
        val j = job
        val c = close
        job = null
        close = null
        j?.cancel()
        c?.invoke()
    }
}
