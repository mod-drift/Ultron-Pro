package com.wangzan101.ultronpro.cap.phone.display

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Virtual screens created only when needed: When a task opens an app for the first time, or when using system commands or event tools for the first time, it is created by [get], and thereafter remains the same piece; Pure dialogue missions are never built from start to finish.
 * [width], [[height] are the dimensions of the screen to be built. Before the screen is built, the screen reader uses them to report the dimensions.
 * Generics are only used to allow unit tests to be replaced with dummy objects, which in the product are [LazyAgentDisplay].
 */
class LazyDisplay<T : Any>(width: Int, height: Int, private val sizeOf: ((T) -> Pair<Int, Int>)? = null, private val create: suspend () -> T) {
    private val initialWidth = width
    private val initialHeight = height
    val width: Int get() = made?.let { sizeOf?.invoke(it)?.first } ?: initialWidth
    val height: Int get() = made?.let { sizeOf?.invoke(it)?.second } ?: initialHeight
    private val lock = Mutex()
    @Volatile private var made: T? = null

    /** Already built screens; Before it was created, it was null. I won't build it. */
    val current: T? get() = made

    /** Screen capture, created on first call; If the construction fails, throw it out; next time you adjust and try again. */
    suspend fun get(): T = made ?: lock.withLock { made ?: create().also { made = it } }
}

typealias LazyAgentDisplay = LazyDisplay<AgentDisplay>
