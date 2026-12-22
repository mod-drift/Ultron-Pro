package com.wangzan101.ultronpro.settings

import org.junit.Assert.*
import org.junit.Test

class TaskTemplateTest {
    @Test fun repeatedNamesShareOneValueInFirstAppearanceOrder() {
        val prompt = "Check for information from {{contact}}in {time frame} and write a reply to {contact}."
        assertEquals(listOf("Other Organiser", "Time frame"), TaskTemplate.fields(prompt))
        assertEquals("Check out Wang's news today and write back to Wang.", TaskTemplate.render(prompt,
            mapOf("Other Organiser" to " Wang ", "Time frame" to "Today")))
    }

    @Test fun missingOrBlankValuesCannotProduceADraft() {
        assertNull(TaskTemplate.render("{object}: {content}", mapOf("Object" to "Students")))
        assertNull(TaskTemplate.render("{object}: {content}", mapOf("Object" to "Students", "Contents" to " \n ")))
    }

    @Test fun valuesAreLiteralAndNeverRecursivelyExpanded() {
        val value = "First row\n{{Another field}} \\$1 \\Path"
        assertEquals(value + " / complete", TaskTemplate.render("{ content}/{other field}",
            mapOf("Contents" to value, "Another field" to "Completed")))
    }

    @Test fun ordinaryTextAndInvalidMarkersRemainLiteral() {
        val text = "JSON: {\"a\":1}; {{}}; {{  }}; {{Unclosed; {{Cross\nOkay.}}"
        assertTrue(TaskTemplate.fields(text).isEmpty())
        assertEquals(text, TaskTemplate.render(text, emptyMap()))
    }

    @Test fun limitsBoundTheFormAndRequireValidNames() {
        val prompt = (1..TaskTemplate.MAX_FIELDS + 1).joinToString { "{field $it}" }
        assertNull(TaskTemplate.render(prompt, (1..13).associate { "Field $it" to "Value" }))
        assertTrue(TaskTemplate.validName("Other Organiser"))
        assertFalse(TaskTemplate.validName(" "))
        assertFalse(TaskTemplate.validName("\n content"))
        assertFalse(TaskTemplate.validName("Name"))
        assertFalse(TaskTemplate.validName("Synchronising folder".repeat(41)))
    }
}
