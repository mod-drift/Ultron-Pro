package com.wangzan101.ultronpro.core.screen.uistate

/**
 * Recognize the "Return" control from interactive elements on one screen to inject a downgrade for back when it fails.
 *
 * Recognition order (the earlier the more reliable): Name accurately hits the return word → Name contains the return word → The nameless icon control in the upper left corner.
 * If not, return null, letting the caller decide whether to click hard—not to click blindly here.
 */
object BackAffordance {
    private val EXACT = setOf(
        "Return", "retreat", "Rollback", "Back key", "Navigate up",
        "back", "navigate up", "previous",
        "←", "↩", "‹", "＜",
    )
    // No "back": its substring will accidentally hit feedback/backup/background
    private val CONTAINS = listOf("Return", "retreat", "Rollback", "Navigate up", "previous", "navigate up")
    private val ICON_ROLES = setOf("ImageButton", "AppCompatImageButton", "ImageView", "Image")
    // Returns the last paragraph of the control's resource id (removing the package name and /id/ prefix)
    private val RESOURCE_SEGMENTS = setOf("back", "navigate_up", "arrow_back", "btn_back", "toolbar_back", "action_bar_up")

    fun find(elements: List<UiElement>, screenWidth: Int, screenHeight: Int): UiElement? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val clickable = elements.filter { it.clickable }
        clickable.firstOrNull { isExact(it.name) }?.let { return it }
        clickable.firstOrNull { isBackResource(it.resourceId) }?.let { return it }
        clickable.firstOrNull { isBackLike(it.name) }?.let { return it }
        return clickable.firstOrNull { it.name.isBlank() && isTopLeftIcon(it, screenWidth, screenHeight) }
    }

    private fun isExact(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.isNotEmpty() && n in EXACT
    }

    private fun isBackLike(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.isNotEmpty() && CONTAINS.any { n.contains(it) }
    }

    private fun isBackResource(id: String?): Boolean {
        if (id == null) return false
        return id.substringAfterLast('/').lowercase() in RESOURCE_SEGMENTS
    }

    private fun isTopLeftIcon(e: UiElement, screenWidth: Int, screenHeight: Int): Boolean =
        e.role in ICON_ROLES &&
            e.centerX <= screenWidth * TOP_LEFT_X &&
            e.centerY <= screenHeight * TOP_LEFT_Y

    private const val TOP_LEFT_X = 0.2
    private const val TOP_LEFT_Y = 0.15
}
