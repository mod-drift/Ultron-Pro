package com.wangzan101.ultronpro.core.screen.map

/** Screen access. Reading and writing failed as "no picture " , calling only on the count without affecting the task (design D8). */
interface ScreenMapStore {
    fun load(app: String): ScreenGraph?
    fun save(app: String, graph: ScreenGraph)
    fun apps(): List<String>
}
