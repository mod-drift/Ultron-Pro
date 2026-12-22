package com.wangzan101.ultronpro.ui.viewer

import com.wangzan101.ultronpro.ui.MarkdownModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerFindTest {
    @Test fun textHitsKnowWhichChunkTheyAreIn() {
        val finds = findInChunks(listOf("a ok b", "ok ok"), "ok")
        assertEquals(listOf(TextHit(0, 2..3), TextHit(1, 0..1), TextHit(1, 3..4)), finds.hits)
        assertEquals(mapOf(0 to listOf(2..3), 1 to listOf(0..1, 3..4)), finds.byChunk)
        assertFalse(finds.more)
    }

    @Test fun textHitsAreCappedAndSaySo() {
        val finds = findInChunks(listOf("a".repeat(1_005)), "a")
        assertEquals(1_000, finds.hits.size)
        assertTrue(finds.more)
    }

    @Test fun emptyQueryHasNoHits() {
        assertEquals(emptyList<TextHit>(), findInChunks(listOf("anything"), "").hits)
        assertEquals(emptyList<BlockHit>(), findInBlocks(MarkdownModel.parse("# Title"), "").hits)
    }

    @Test fun markdownHitsPointAtTheBlockAndThePiece() {
        val blocks = MarkdownModel.parse("# Title\n\nIt's in the text. foo and foo\n\n```\nfoo()\n```")
        val finds = findInBlocks(blocks, "foo")
        assertEquals(listOf(1, 1, 2), finds.hits.map { it.block })
        val paragraph = finds.hits.first().text
        assertTrue(paragraph.toString().contains("It's in the text"))
        assertEquals(listOf(0, 1, 0), finds.hits.map { it.occurrence })
        // Two hits in the same text are the same; the code block is the other
        assertEquals(finds.hits[0].text, finds.hits[1].text)
        assertTrue(finds.hits[2].text !== finds.hits[0].text)
    }

    @Test fun equalPiecesInOneBlockAreDifferentHits() {
        // The table has two identical text in the same line: the two hits cannot be equal, otherwise the next is changed and the dark is stopped in the first cell
        val finds = findInBlocks(MarkdownModel.parse("|a |b |\n|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------"), "Yes")
        assertEquals(2, finds.hits.size)
        assertNotEquals(finds.hits[0], finds.hits[1])
        assertTrue(finds.hits[0].text !== finds.hits[1].text)
    }
}
