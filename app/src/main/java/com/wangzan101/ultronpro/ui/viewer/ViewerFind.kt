package com.wangzan101.ultronpro.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wangzan101.ultronpro.ui.FIND_LIMIT
import com.wangzan101.ultronpro.ui.MdBlock
import com.wangzan101.ultronpro.ui.findRanges

/**
 * Check the search status of the page: whether it is open or not, what you are searching for, how many hits you have, and the current position.
 * The hit content is calculated by the view being displayed, and then reported using [report]; the input box and counting bar are only read here.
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

    /** Too many hits, only the first [FIND_LIMIT] is counted. */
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

    /** If you change the search term, start from the first position; wait for the view to be calculated and then fill it in through [report]. */
    fun updateQuery(value: String) {
        if (value == query) return
        query = value
        index = 0
    }

    fun next() { if (count > 0) index = (index + 1) % count }

    fun prev() { if (count > 0) index = (index + count - 1) % count }

    /**Report after the view counts the hits in this round. */
    fun report(hits: Int, more: Boolean) {
        count = hits
        this.more = more
        if (index >= count) index = 0
    }
}

/** A hit in a text file: [chunk] is the paragraph, and range is the position in this paragraph. */
internal data class TextHit(val chunk: Int, val range: IntRange)

/** All hits of text files; also remember whether they were truncated because there were too many. */
internal class TextFinds(val hits: List<TextHit>, val more: Boolean) {
    /** The positions to be marked in each paragraph are divided by paragraphs. The list only gives the visible paragraphs. */
    val byChunk: Map<Int, List<IntRange>> = hits.groupBy({ it.chunk }, { it.range })
}

/** Find [query] in the text displayed in segments; the position is calculated by segment, and you can go directly to that segment when jumping. */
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
 * A hit in Markdown: [block] is the top-level block, [text] is the hit text itself,
 * [occurrence] is the first time it appears in this section -- it's shown by these two who recognize "this is the place."
 * [piece] is the paragraph in this block: two paragraphs of the same text (both cells in the table are "yes") are also two different hits.
 */
internal data class BlockHit(val block: Int, val text: CharSequence, val occurrence: Int, val piece: Int)

/** All Markdown hits; also note whether they were truncated because there were too many. */
internal class BlockFinds(val hits: List<BlockHit>, val more: Boolean)

/** Find [query] in each paragraph of Markdown text; the hit is recorded on the top-level block, and the block is scrolled to when jumping. */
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

/** Markdown arranges each paragraph of text in the order of display: paragraphs, titles, codes, quotations, blocks in lists, and grids in tables. */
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
