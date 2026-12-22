package com.wangzan101.ultronpro.core.screen.uistate

/**
 * Whether the accessibility tree of this screen is enough; if not, write the treeQuality of the screen reading result.
 * [Partial]: A piece of the tree is missing (most controls have no names, or there are many words on the screen that are not in the tree); [Unusable]: There is almost nothing to read in the tree;
 * [Protected]: Anti-screenshot page, the screen cannot be seen (still treated as protected).
 */
internal enum class TreeQuality(val wire: String) {
    Adequate("adequate"), Partial("partial"), Unusable("unusable"), Protected("protected"),
}

/** One judgment. [quality] is null: it is not accurate to judge by just looking at the tree. You have to read the text on the screen to determine (it will always be null if you cannot read the words); [reason] is not enough, and it is imageReason when the picture is attached. */
internal data class TreeCheck(val quality: TreeQuality?, val reason: String? = null) {
    /** The tree is missing something or cannot be used: the model must be supplemented by pictures or on-screen text. */
    val poor: Boolean get() = quality == TreeQuality.Partial || quality == TreeQuality.Unusable
}

/**
 * First, you judge the cheap tree, and then you don't read the text on the screen. The tree is "clear enough" to read the word: there are enough elements with names, most controls have names, and most of them have a name
 * There is no large area in the App window with no words (canvas, map, picture, web page with unreadable content). For the rest of the words that you are not sure about, just read them. It is better to read them one more time.
 */
internal object TreeAdequacy {
    /** If there are less than this number of named elements, it will be difficult to determine: a simple page with only a few words will look the same as a tree with a large piece missing. */
    private const val ENOUGH_NAMED = 6
    /** The name of the elements that have reached this number is clearly enough: even if the name of the control is not complete, the sentence is not "missing" and does not turn OCR. */
    private const val RICH_NAMED = 20
    /** A node with no words in the subtree takes up so much of the screen (0–1) that it is a blind area. */
    private const val BLIND_AREA = 0.2
    /** So many named elements are in there, but the bottom sheet (background maps, containers) below is not a blind zone. */
    private const val NAMED_INSIDE = 3
    /** OCR fills in so many lines of words that are not in the tree, even if the tree is missing a piece. */
    private const val MISSING_LINES = 3
    private const val APPLICATION = "application"

    fun ofTree(s: ScreenSnapshot): TreeCheck {
        if (s.protected) return TreeCheck(TreeQuality.Protected)
        if (s.unreadableApp != null && s.elements.none { it.meaningful }) return TreeCheck(TreeQuality.Unusable, "unreadable_window")
        if (!s.hasWindow && s.web == null) return TreeCheck(TreeQuality.Adequate)
        if (s.elements.isEmpty()) return TreeCheck(TreeQuality.Unusable, "empty_elements")
        val named = s.elements.filter { it.name.isNotBlank() }
        val controls = s.elements.filter { it.clickable || it.editable }
        // resourceId is often an internal developer number and cannot be used as a user-identifiable control name.
        val namedControls = controls.count { it.name.isNotBlank() || !it.placeholder.isNullOrBlank() }
        // There are already enough named elements in the tree: the page is rich, the model is read and operated by ref, and no "miss" is judged by a few unknown controls
        val richNamed = named.size >= RICH_NAMED
        if (!richNamed && controls.isNotEmpty() && (namedControls == 0 || (controls.size >= 4 && namedControls * 3 <= controls.size)))
            return TreeCheck(if (named.isEmpty()) TreeQuality.Unusable else TreeQuality.Partial, "unlabeled_controls")
        if (named.isEmpty()) return TreeCheck(TreeQuality.Unusable, "no_text")
        if (named.size < ENOUGH_NAMED || blindArea(s, named)) return TreeCheck(null)
        return TreeCheck(TreeQuality.Adequate)
    }

    /** If the tree judgment is not accurate, press OCR to fill in the words that are not in the tree ([missing], the error line has been removed); if no words are read ([missing] is null), the judgment is still inaccurate. */
    fun withText(tree: TreeCheck, missing: List<VisibleTextLine>?): TreeCheck {
        if (tree.quality != null || missing == null) return tree
        return if (missing.size >= MISSING_LINES) TreeCheck(TreeQuality.Partial, "text_outside_tree") else TreeCheck(TreeQuality.Adequate)
    }

    /** There is a blind spot in the App window: the subtree has no characters, is large enough, and is not a base under the named element. */
    private fun blindArea(s: ScreenSnapshot, named: List<UiElement>): Boolean {
        var found = false
        // Return to this tree if there is any words; once after the walk, only once for each node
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
