package com.wangzan101.ultronpro.core.safety.gate

/** Types of irreversible operations (confirmation cards, determination results, declaration sharing). */
@Suppress("EnumEntryName")
enum class IrrevAction { send, pay, delete, order, submit, other }

/**
 * The tool's declared "What is considered irreversible": Tap the element or coordinate; FileControl (same as clicking, but not points derived from images);
 * Enter after typing; Key button; Swipe (swipe delete); Key combinations, drag, and dropdown selections on the Interact webpage.
 */
enum class GateTarget { Tap, FileControl, Enter, Key, Swipe, Interact }
