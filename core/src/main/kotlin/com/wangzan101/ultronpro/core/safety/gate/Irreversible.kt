package com.wangzan101.ultronpro.core.safety.gate

/** Type of irreversible operation (shared by confirmation card, judgment result, and declaration). */
@Suppress("EnumEntryName")
enum class IrrevAction { send, pay, delete, order, submit, other }

/**
 * Tool-declared "unreversible by what": elements or coordinates of Tap clicked; file controls of FileControl points (same as clicks, but not from the chart);
 * Enter: Enter after typing; Key: Swipe: slide to delete; Interact: key combinations, dragging, and drop-down selections on the web page.
 */
enum class GateTarget { Tap, FileControl, Enter, Key, Swipe, Interact }
