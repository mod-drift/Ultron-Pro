package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.core.assembly.knownTools
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.ToolInfo
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.i18n.ResFileTexts
import com.wangzan101.ultronpro.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolLabelsTest {
    @get:Rule val texts = ChineseTexts()

    /** Each tool with a declared label gets the interface text according to the code (action/tool name). The Chinese and declaration are verbatim; there is another copy in English. */
    @Test
    fun everyDeclaredLabelIsLocalized() {
        val tools = knownTools()
        val labels = ToolLabels(tools)
        val declared = tools.names.mapNotNull { n -> tools[n]?.label?.let { n to it } }
        assertTrue(declared.size > 40)
        for ((name, label) in declared) {
            val info = tools[name]!!
            assertTrue("$name: $label", name in ToolLabels.BY_NAME || info.verb in ToolLabels.BY_VERB)
            assertEquals(name, label, labels.label(name))
        }
        UiText.source = ResFileTexts.english
        assertEquals("Tap", labels.label("tap"))
        assertEquals("Open web page", labels.label("browser_navigate"))
        assertEquals("Browse device files", labels.label("list_device_files"))
        assertEquals("Copy device file", labels.label("copy_device_file"))
    }

    /** Search without relying on the original Chinese text: If the declared label has a different word, the interface will still output the translation according to the code; only the declared label or tool name will be displayed for unrecognizable tools. */
    @Test
    fun toolWithoutDeclaredLabelIsLocalizedByName() {
        val labels = ToolLabels(knownTools())
        assertEquals("Send it to my channel", labels.label("channel_send_owner"))
        assertEquals("unknown_tool_name", labels.label("unknown_tool_name"))
        val renamed = object : ToolInfo {
            override val name = "phone_tap"
            override val verb = Verb.Tap
            override val capability: String? = null
            override val batchable = true
            override val routable = true
            override val label = "Click on changed words"
        }
        val plugin = object : ToolInfo {
            override val name = "plugin_x"
            override val verb = Verb.PluginScript
            override val capability = "plugin"
            override val batchable = false
            override val routable = false
            override val label = "Plug in your own story"
        }
        val custom = ToolLabels(ToolIndex(listOf(renamed, plugin)))
        assertEquals("Plug in your own story", custom.label("plugin_x"))
        UiText.source = ResFileTexts.english
        assertEquals("Send to my chat", labels.label("channel_send_owner"))
        assertEquals("Tap", custom.label("phone_tap"))
        assertEquals("Wait for page change", labels.label("web_wait_for"))
    }

    /** Built-in tools that do not declare a label will also output the interface text according to the code, and the tool name will not be exposed in the step list and running process; plug-in tools have their own labels and are not included in this list. */
    @Test
    fun builtInToolsWithoutDeclaredLabelAreLocalized() {
        val tools = knownTools()
        val labels = ToolLabels(tools)
        val names = listOf(
            "phone_open_link", "spawn_agent", "schedule_task", "profile_edit", "do_each", "history_read", "notices_read",
            "view_user_screen", "view_past_screens", "phone_describe", "web_describe", "phone_find_visually", "web_find_visually",
            "web_script", "web_interact", "task_memory_search", "task_memory_timeline", "task_memory_step",
            "update_device_directory_description",
        )
        for (name in names) {
            assertTrue(name, name in tools.names)
            assertNotEquals(name, name, labels.label(name))
        }
        for (name in tools.names) {
            assertTrue(name, name in ToolLabels.BY_NAME || tools[name]!!.verb in ToolLabels.BY_VERB)
        }
    }

    /** Create ToolLabels without creating a tool statement (just hold it as a backup when starting or opening a dialog); it is created only when the tool name is called for the first time, and only once. */
    @Test
    fun toolDeclarationsAreBuiltOnFirstLabelOnly() {
        var built = 0
        val labels = ToolLabels({ built++; knownTools() })
        assertEquals(0, built)
        labels.label("phone_tap")
        labels.label("web_wait_for")
        assertEquals(1, built)
    }
}
