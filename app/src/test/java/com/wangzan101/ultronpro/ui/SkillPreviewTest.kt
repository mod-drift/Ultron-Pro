package com.wangzan101.ultronpro.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import com.wangzan101.ultronpro.skills.ui.readingSections
import com.wangzan101.ultronpro.skills.ui.skillPreviewBody

class SkillPreviewTest {
    @Test fun railSkillDisplaysItsMarkdownBodyWithoutTheFileHeader() {
        val body = "## The entrance.\n- Use `phone_launch_app` Open the railroad. <Parameters>。\n\n## Steps\n1. Selection**Date of departure**。"
        val document = "\uFEFF---\nname: train-fare\ndisplay: Car number.\n---\n$body".replace("\n", "\r\n")
        assertEquals(body, skillPreviewBody(document))
        val blocks = MarkdownModel.parse(skillPreviewBody(document))
        assertEquals(listOf("The entrance", "Steps"), blocks.filterIsInstance<MdBlock.Heading>().map { it.text.text })
        assertEquals(listOf(null, 1), blocks.filterIsInstance<MdBlock.ListBlock>().map { it.start })
    }

    @Test fun sectionLayoutKeepsPreambleNestedHeadingsAndFencedText() {
        val blocks = MarkdownModel.parse("Foreword\n\n## Steps\n3. Starting with the third step.\n\n### Supplementary\n\n```md\n## Example Title\n```\n\n## End")
        val sections = readingSections(blocks)
        assertEquals(listOf(null, "Steps", "End"), sections.map { it.title?.text?.text })
        assertEquals(3, (sections[1].blocks.first() as MdBlock.ListBlock).start)
        assertEquals(blocks, sections.flatMap { listOfNotNull(it.title) + it.blocks })
    }

    @Test fun plainMarkdownAndIncompleteFilesDoNotLoseText() {
        for (text in listOf("---\n General Paragraph \n ---\n End", "---\nname: train-fare", "Normal Paragraph", "---\nname: train-fare\n---")) {
            assertEquals(text, skillPreviewBody(text))
        }
    }
}
