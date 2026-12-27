package com.wangzan101.ultronpro.core.screen.visual

/** The grid and threshold used for rough comparison between the two frames before and after the action (as evidence for judging the effect of the action). */
object FrameTuning {
    /** Number of columns and rows in the screen grid. */
    const val GRID_COLS = 24
    const val GRID_ROWS = 48
    /** If the brightness difference by one bar exceeds this much, that is considered a change in the frame. */
    const val CELL_DELTA = 16
    /** At least this many frames (about 1%) change across the screen to be noticeable. */
    const val FRAME_VISIBLE = 0.01
    /** At least this many tiles in the target area have changed before the changes are visible. */
    const val REGION_VISIBLE = 0.15
    /** So many frames on the whole screen have changed, which counts as a large-area change. */
    const val FRAME_LARGE = 0.25
}
