package com.wangzan101.ultronpro.core.screen.uistate

/**
 * Is the accessibility tree on this screen sufficient? TreeQuality written to the reading result when insufficient.
 * [Partial]: One section of the tree is missing (most controls have no names, or many words on screen are missing from the tree); [Unusable]: Almost nothing can be read in the tree;
 * [Protected]: Anti-screenshot page, the screen is not visible (continue to be treated as protected).
 */
internal enum class TreeQuality(val wire: String) {
    Adequate("adequate"), Partial("partial"), Unusable("unusable"), Protected("protected"),
}

/** A single judgment. [quality] is null: just looking at the tree is unreliable; read the text on the screen before determining (if you can't read the text, it remains null); [reason] is the reason for insufficient use; when attaching images, it is imageReason. */
internal data class TreeCheck(val quality: TreeQuality?, val reason: String? = null) {
    /** Tree missing or unusable: the model relies on graphics or text on the screen to fill in the details. */
    val poor: Boolean get() = quality == TreeQuality.Partial || quality == TreeQuality.Unusable
}

/**
 * First, use a cheap tree judgment; if the judgment is inaccurate, compare by reading on-screen text (OCR). Trees are 'clearly sufficient' to avoid reading: there are enough named elements, most controls have names,
 * There is no large area in the app window without a single word (canvas, map, images, or webpages where content cannot be read). For the rest, all characters are read without certainty, and it's better to read them one more time.
 */
internal object TreeAdequacy {
    /** If the element has a name less than this number, it's hard to be sure: a simple page with only a few words looks the same as a tree missing a large chunk. */
    private const val ENOUGH_NAMED = 6
    /** When the number of named elements reaches this level, tree text is clearly sufficient: even if the clickable control name is incomplete, it is not marked as "missing a piece," and OCR is not converted accordingly. */
    private const val RICH_NAMED = 20
    /** A node with no word in the subtree occupying such a large screen (0–1) is a blind spot. */
    private const val BLIND_AREA = 0.2
    /** So many named elements are placed inside, just placed on the base plate below (background image, container), not considered blind spots. */
    private const val NAMED_INSIDE = 3
    /** OCR adds so many lines of text that aren't in the tree, even if the tree is missing a chunk. */
    private const val MISSING_LINES = 3
    private const val APPLICATION = "application"

    fun ofTree(s: ScreenSnapshot): TreeCheck {
        if (s.protected) return TreeCheck(TreeQuality.Protected)
        if (s.unreadableApp != null && s.elements.none { it.meaningful }) return TreeCheck(TreeQuality.Unusable, "unreadable_window")
        if (!s.hasWindow && s.web == null) return TreeCheck(TreeQuality.Adequate)
        if (s.elements.isEmpty()) return TreeCheck(TreeQuality.Unusable, "empty_elements")
        val named = s.elements.filter { it.name.isNotBlank() }
        val controls = s.elements.filter { it.clickable || it.editable }
        // resourceId is often the internal developer number and should not be treated as a user-recognized control name.
        val namedControls = controls.count { it.name.isNotBlank() || !it.placeholder.isNullOrBlank() }
        // There are already enough named elements in the tree: pages are rich in text, models can understand and operate on refs, and a few unnamed controls don't judge as "missing a piece"
        val richNamed = named.size >= RICH_NAMED
        if (!richNamed && controls.isNotEmpty() && (namedControls == 0 || (controls.size >= 4 && namedControls * 3 <= controls.size)))
            return TreeCheck(if (named.isEmpty()) TreeQuality.Unusable else TreeQuality.Partial, "unlabeled_controls")
        if (named.isEmpty()) return TreeCheck(TreeQuality.Unusable, "no_text")
        if (named.size < ENOUGH_NAMED || blindArea(s, named)) return TreeCheck(null)
        return TreeCheck(TreeQuality.Adequate)
    }

    /** If the tree judgment is inaccurate, fix the characters added by OCR that are not in the tree ([missing], with the line that admitted error has been removed); If you don't read the character ([missing] means null), it will still be judged as inaccurate. */
    fun withText(tree: TreeCheck, missing: List<VisibleTextLine>?): TreeCheck {
        if (tree.quality != null || missing == null) return tree
        return if (missing.size >= MISSING_LINES) TreeCheck(TreeQuality.Partial, "text_outside_tree") else TreeCheck(TreeQuality.Adequate)
    }

    /** There is a blind spot in the App window: the subtree has no characters, is large enough, and is not a baseboard placed under a named element. */
    private fun blindArea(s: ScreenSnapshot, named: List<UiElement>): Boolean {
        var found = false
        // Return whether there are words in this sub-tree; Complete it once, and only look at each node once
        fun visit(node: UiTreeNode): Boolean {
            var text = !node.text.isNullOrBlank() || !node.description.isNullOrBlank() || !node.hintText.isNullOrBlank()
            for (child in node.children) if (visit(child)) text = true
            if (!text && !found && area(node.bounds) >= BLIND_AREA && named.count { inside(it.bounds, node.bounds) } < NAMED_INSIDE) found = true
            return text
        }
        s.windows.filter { it.type == APPLICATION }.forEach { w -> w.nodes.forEach { visit(it) } }
        return found
    }

    private fun area(b: List<Int>): Double =
        if (b.size != 4) 0.0 else (b[2] - b[0]).coerceAtLeast(0).toDouble() * (b[3] - b[1]).coerceAtLeast(0) / (999.0 * 999.0)

    private fun inside(e: List<Int>, b: List<Int>): Boolean {
        if (e.size != 4 || b.size != 4) return false
        val x = (e[0] + e[2]) / 2; val y = (e[1] + e[3]) / 2
        return x in b[0]..b[2] && y in b[1]..b[3]
    }
}
