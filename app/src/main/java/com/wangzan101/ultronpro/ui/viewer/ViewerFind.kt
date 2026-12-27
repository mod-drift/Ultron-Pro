package com.wangzan101.ultronpro.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wangzan101.ultronpro.ui.FIND_LIMIT
import com.wangzan101.ultronpro.ui.MdBlock
import com.wangzan101.ultronpro.ui.findRanges

/**
 * View page search status: whether it's open, what you searched, how many hits, and which location you are currently in.
 * The hit content is calculated by the currently displayed view, then reported using [report]; Input boxes and count bars are read only here.
 */
internal class FindState {
    var active by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var count by mutableStateOf(0)
        private set
    var index by mutableStateOf(0)
        private set

    /** Too many hits, counting only to the first [FIND_LIMIT]. */
    var more by mutableStateOf(false)
        private set

    fun open() { active = true }

    fun close() {
        active = false
        query = ""
        count = 0
        index = 0
        more = false
    }

    /** If you change the search terms, start from the first point; Count and other views are calculated, then entered into the [report]. */
    fun updateQuery(value: String) {
        if (value == query) return
        query = value
        index = 0
    }

    fun next() { if (count > 0) index = (index + 1) % count }

    fun prev() { if (count > 0) index = (index + count - 1) % count }

    /** View calculates the return after the round's hit count. */
    fun report(hits: Int, more: Boolean) {
        count = hits
        this.more = more
        if (index >= count) index = 0
    }
}

/** A hit in a text file: [chunk] is the segment, and range is the position within that segment. */
internal data class TextHit(val chunk: Int, val range: IntRange)

/** All hits for text files; Also remember if it was cut off because there were too many. */
internal class TextFinds(val hits: List<TextHit>, val more: Boolean) {
    /** Each paragraph should be marked by position, divided by paragraph, and only the visible paragraphs are listed. */
    val byChunk: Map<Int, List<IntRange>> = hits.groupBy({ it.chunk }, { it.range })
}

/** Find [query] in the segmented displayed text; Positions are calculated by segment, so when you jump, you can go directly to that section. */
internal fun findInChunks(chunks: List<String>, query: String): TextFinds {
    if (query.isEmpty()) return TextFinds(emptyList(), more = false)
    val hits = ArrayList<TextHit>()
    chunks.forEachIndexed { index, chunk ->
        findRanges(chunk, query, FIND_LIMIT + 1 - hits.size).forEach { hits += TextHit(index, it) }
        if (hits.size > FIND_LIMIT) return TextFinds(hits.take(FIND_LIMIT), more = true)
    }
    return TextFinds(hits, more = false)
}

/**
 * A hit in Markdown: [block] is the top block, [text] is the text itself that hit,
 * [occurrence] is how many times it appears in this section — when displayed, these two recognize "the current place."
 * [piece] is the number of paragraphs in this section of the text: two paragraphs with the same text in the same block (both cells in the table are "Yes") are two different hits.
 */
internal data class BlockHit(val block: Int, val text: CharSequence, val occurrence: Int, val piece: Int)

/** All hits on Markdown; Also remember if it was cut off because there were too many. */
internal class BlockFinds(val hits: List<BlockHit>, val more: Boolean)

/** Find [query] in various Markdown paragraphs; Hits are recorded on the top tile; when jumping, roll to that block. */
internal fun findInBlocks(blocks: List<MdBlock>, query: String): BlockFinds {
    if (query.isEmpty()) return BlockFinds(emptyList(), more = false)
    val hits = ArrayList<BlockHit>()
    val pieces = ArrayList<CharSequence>()
    blocks.forEachIndexed { index, block ->
        pieces.clear()
        block.textPieces(pieces)
        pieces.forEachIndexed { at, piece ->
            findRanges(piece, query, FIND_LIMIT + 1 - hits.size).forEachIndexed { occurrence, _ ->
                hits += BlockHit(index, piece, occurrence, at)
            }
            if (hits.size > FIND_LIMIT) return BlockFinds(hits.take(FIND_LIMIT), more = true)
        }
    }
    return BlockFinds(hits, more = false)
}

/** Markdown arranges paragraphs of text in display order: paragraph, title, code, references, blocks in lists, and tables. */
internal fun MdBlock.textPieces(out: MutableList<CharSequence>) {
    when (this) {
        is MdBlock.Para -> out += text
        is MdBlock.Heading -> out += text
        is MdBlock.Code -> out += code
        is MdBlock.Quote -> blocks.forEach { it.textPieces(out) }
        is MdBlock.ListBlock -> items.forEach { item -> item.forEach { it.textPieces(out) } }
        is MdBlock.Table -> {
            out += header
            rows.forEach { row -> out += row }
        }
        MdBlock.Rule -> Unit
    }
}
