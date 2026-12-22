package com.wangzan101.ultronpro.core.screen.user

/** A line of words on the screen: [x]/[y] is its center, the same set of 0–999 coordinates as the click (upper left 0,0). */
data class ScreenLine(val text: String, val x: Int, val y: Int)

/**
 * The user sends the "Current Screen": when double-clicking on the capsule or the screen button in the card, the screen that is on the user's main screen is looking at.
 * It’s not the same thing as a picture picked from an album or file: it says “I’m looking at this now”, with the front-end app, the captured moment and the words on the screen.
 * [packageName]/[appLabel] is the front-end App (cannot be read as null); when [blocked], the page does not allow screenshots (anti-screenshot), there is no screen, and [lines] is also empty;
 * [lines] are the words on the screen (in the accessibility tree, recognized words will be added when the tree is not enough), and [fromOcr] contains recognized words.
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
    /** How to call that App: Use the name if it has a name, but not the package name. */
    val app: String get() = appLabel?.takeIf(String::isNotBlank) ?: packageName ?: UNKNOWN_APP

    companion object {
        const val UNKNOWN_APP = "Some App"
    }
}

/** Get the screen sent by the user in this conversation by number: the description and screenshot may no longer exist (return null if not read). */
interface UserScreenSource {
    suspend fun screen(id: String): UserScreen?

    /** The screenshot (JPEG or PNG); if the page is not allowed to be screenshot, it is null when it cannot be read. */
    suspend fun image(id: String): ByteArray?
}

/** A screen shot that has not yet been sent: screen ([jpeg], null if screenshot is not allowed) and description ([screen], number is determined when saving in the conversation). */
class CapturedScreen(val jpeg: ByteArray?, val screen: UserScreen, val sourcePackages: Set<String> = setOfNotNull(screen.packageName))
