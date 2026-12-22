package com.wangzan101.ultronpro.core.assembly

import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskToolIndexTest {
    private val tools = allTools()
    private val index = DeskToolIndex.text

    private fun line(name: String): String? =
        index.lines().firstOrNull { it == "- $name" || it.startsWith("- $name — ") }

    /** Every tool on the task side is in the index, no more and no less: there is no need to copy tools by hand when adding, deleting or renaming them. */
    @Test fun listsEveryTaskToolExactlyOnce() {
        for (tool in tools) {
            val lines = index.lines().filter { it == "- ${tool.name}" || it.startsWith("- ${tool.name} — ") }
            assertEquals("${tool.name} should be listed once", 1, lines.size)
        }
        val listed = index.lines().filter { it.startsWith("- ") }.map { it.removePrefix("- ").substringBefore(" — ") }
        assertEquals(tools.map { it.name }.toSet(), listed.toSet())
        assertEquals("no tool listed twice", listed.size, listed.distinct().size)
    }

    /** The order of grouping and issuing models is the same: core general tools first, and then the ability first appears. */
    @Test fun groupsFollowTheOrderTheToolsAreRegisteredIn() {
        val firstSeen = LinkedHashMap<String?, Int>()
        tools.forEachIndexed { i, tool -> firstSeen.getOrPut(tool.capability) { i } }
        val headings = index.lines().filter { it.isNotBlank() && !it.startsWith("- ") && it != INDEX_HEADING }
            .map { it.removeSuffix(":") }
        assertEquals(firstSeen.keys.map { DeskToolIndex.label(it) }, headings)
    }

    /** Each ability has an understandable explanation; when there is no explanation for a new ability, it will be pointed out here (you will not just write an id quietly). */
    @Test fun everyCapabilityHasALabel() {
        val capabilities = tools.map { it.capability }.toSet()
        assertEquals(capabilities, DeskToolIndex.knownCapabilities())
        for (capability in capabilities) assertFalse(capability ?: "general", DeskToolIndex.label(capability) == capability)
    }

    /** The entry tool (brings out the entire group once adjusted) comes with a short description, which is the same entry description seen when the group is collected in the task. */
    @Test fun entryToolsCarryTheirShortDescription() {
        assertTrue(line("phone_launch_app")!!.contains("Open an installed app on the phone's virtual display"))
        assertTrue(line("run_command")!!.contains("Run a shell command in the Linux sandbox"))
        assertTrue(line("web_read_page")!!.contains("Read a web page in the built-in browser"))
        assertTrue(line("audio_generate")!!.contains("Turn a script into a speech file"))
        assertTrue(line("phone_data_read")!!.contains("Read the phone's SMS"))
    }

    /** The rest of the tools only list their names: it means that the total number of tokens required is three to four thousand, and it is not worth it for every request at the front desk. */
    @Test fun otherToolsAreListedByNamesOnly() {
        for (name in listOf("phone_tap", "phone_observe", "web_tap", "read_file", "memory_save", "image_save", "phone_call_dial")) {
            assertEquals("$name should have no description", "- $name", line(name))
        }
    }

    /** The index only refers to the mission side; the front desk does not have its own tools in it (it only talks and sends the live items). */
    @Test fun theDeskOwnToolsAreNotInTheIndex() {
        for (name in listOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL, DeskTools.READ_RESULT, DeskTools.ASK_OWNER)) {
            assertFalse("$name is a desk tool, not a task tool", index.contains(name))
        }
    }

    /** The same tool list generates the same words every time (the cache prefix is ​​stable), and it can be seen at a glance that it is knowledge, not an adjustable tool. */
    @Test fun theIndexIsStableAndReadOnlyKnowledge() {
        assertEquals(index, DeskToolIndex.render(tools))
        assertEquals(index, DeskToolIndex.text)
        assertTrue(index, index.startsWith("Work tools"))
        assertTrue(index.contains("you cannot call them yourself"))
    }

    /** An index can have a maximum of two to three thousand tokens: it is now more than 5,000 words. When it reaches more than 12,000 words (about 3,000 tokens), it is time to think of another way. */
    @Test fun theIndexStaysCompact() {
        assertTrue("index grew to ${index.length} chars", index.length <= 12_000)
        for (line in index.lines()) assertTrue("line too long: $line", line.length <= 320)
    }

    private companion object {
        const val INDEX_HEADING = "Work tools (what a task you dispatch can use; you cannot call them yourself):"
    }
}
