package com.wangzan101.ultronpro.core.screen.user

/** A line of text on the screen: [x]/[y] is its center, and tapping the same set of 0–999 coordinates (top left 0,0). */
data class ScreenLine(val text: String, val x: Int, val y: Int)

/**
 * The "screen at this moment" sent by the user: the screen the user is currently viewing when double-clicking the screenshot button on the capsule or card.
 * It's not the same as picking pictures from albums or files: it says, "I'm looking at this now," with a front-end app, the moment captured, and text on the screen.
 * [packageName]/[[appLabel] are foreground apps (if unreadable, they are null); [blocked] The page does not allow screenshots (screenshot protection), there is no image, and [lines] is also empty;
 * [lines] is the character on the screen (from the accessibility tree; when the tree is insufficient, it adds recognized characters), and [fromOcr] contains recognized characters.
 */
data class UserScreen(
    val id: String,
    val takenAt: Long,
    val packageName: String?,
    val appLabel: String?,
    val blocked: Boolean = false,
    val lines: List<ScreenLine> = emptyList(),
    val fromOcr: Boolean = false,
) {
    /** How to call that app: If you have a name, use the name; if not, use the package name. */
    val app: String get() = appLabel?.takeIf(String::isNotBlank) ?: packageName ?: UNKNOWN_APP

    companion object {
        const val UNKNOWN_APP = "An app"
    }
}

/** Retrieve the screen sent by the user in this conversation by number: both the description and screenshot may no longer exist (unreadable, returns null). */
interface UserScreenSource {
    suspend fun screen(id: String): UserScreen?

    /** Screenshots (JPEG or PNG); Pages that do not allow screenshots are null if they cannot be read. */
    suspend fun image(id: String): ByteArray?
}

/** A screenshot that has not yet been sent: the screen ([jpeg], null when screenshots are not allowed) and the caption ([screen], numbering is determined when saving the screenshot to the conversation). */
class CapturedScreen(val jpeg: ByteArray?, val screen: UserScreen, val sourcePackages: Set<String> = setOfNotNull(screen.packageName))
