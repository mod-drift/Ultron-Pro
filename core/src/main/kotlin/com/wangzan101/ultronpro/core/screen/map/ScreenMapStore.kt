package com.wangzan101.ultronpro.core.screen.map

/** Access port of the screen image. Read/write failure means "no graph," and the caller only counts and does not affect the task (design D8). */
interface ScreenMapStore {
    fun load(app: String): ScreenGraph?
    fun save(app: String, graph: ScreenGraph)
    fun apps(): List<String>
}
