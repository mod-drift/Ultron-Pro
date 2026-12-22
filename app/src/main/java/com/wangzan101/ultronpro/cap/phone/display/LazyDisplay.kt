package com.wangzan101.ultronpro.cap.phone.display

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The virtual screen is built only when it is used: it is built by [get] when the task opens the App for the first time, or uses the system command or event tool for the first time, and it is always the same after that; pure dialogue tasks are not built from beginning to end.
 * [width] and [height] are the size of the screen to be built. Use them to report the size when reading the screen before it is built.
 * Generics are only used to allow unit testing to be replaced with fake objects. In the product, it is [LazyAgentDisplay].
 */
class LazyDisplay<T : Any>(width: Int, height: Int, private val sizeOf: ((T) -> Pair<Int, Int>)? = null, private val create: suspend () -> T) {
    private val initialWidth = width
    private val initialHeight = height
    val width: Int get() = made?.let { sizeOf?.invoke(it)?.first } ?: initialWidth
    val height: Int get() = made?.let { sizeOf?.invoke(it)?.second } ?: initialHeight
    private val lock = Mutex()
    @Volatile private var made: T? = null

    /** Screens have been built; they are not built yet for null. They will not be built. */
    val current: T? get() = made

    /** Screen capture, built when called for the first time; failure to build will be thrown, and will be retried next time. */
    suspend fun get(): T = made ?: lock.withLock { made ?: create().also { made = it } }
}

typealias LazyAgentDisplay = LazyDisplay<AgentDisplay>
