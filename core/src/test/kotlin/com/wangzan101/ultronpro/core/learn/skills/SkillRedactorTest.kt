package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.testing.TOOLS
import com.wangzan101.ultronpro.core.tool.Verb

class SkillRedactorTest {
    @Test fun literalsFromQuotesDigitsAmountsAndCriteria() {
        val lits = SkillRedactor.literals(
            "\"Go home tomorrow for dinner\" for Mom",
            listOf("\"Go home tomorrow for dinner.\"", "\"The Home\""),
        )
        assertEquals(setOf("Mom", "I'll be home tomorrow", "Five dollars", "2024", "Home crowd"), lits)
        assertTrue(SkillRedactor.literals("Open the mail", emptyList()).isEmpty())
        assertFalse("5" in SkillRedactor.literals("Buy 5", emptyList())) // Not a single number
        assertEquals(setOf("Mom"), SkillRedactor.literals("Send Mom a piece", emptyList())) // One word
        assertEquals("Here.<Parameters>Let's go.", SkillRedactor.redact("Give it to Mom.", setOf("Mom.", "Mom.")))
    }

    @Test fun nfkcAndNumberScrub() {
        assertEquals("Single<Parameters>,Price<Parameters>,Open the railroad.12306", SkillRedactor.scrubNumbers("Single２０２４１０２３Price35Yuan, open the railroad.12306", setOf("12306")))
        val front = "---\napps: [com.a1b2]\nlearned_from: run-2024\n---\nlearned_from: 2024"
        assertEquals("---\napps: [com.a1b2]\nlearned_from: run-2024\n---\nlearned_from: <Parameters>", SkillRedactor.scrubNumbers(front, emptySet()))
        assertEquals("Total<Parameters>,Telephone <Parameters>,Numbering<Parameters>", SkillRedactor.scrubNumbers("Total1,234Dollar,Telephone 138 0013 8000,Number one, three, eight, eight, one, eight, eight, eight, zero.", emptySet()))
        assertEquals(setOf("Wang Xiaoming: See you tomorrow", "Wang Xiaoming", "See you tomorrow", "2024"), SkillRedactor.textLiterals(listOf(" Wang Xiaoming: See you tomorrow ", "2024")))
    }

    @Test fun redactLongestFirstAndWholeDigitRuns() {
        val md = "Open 12306, send it to Mom. Go home tomorrow"
        val out = SkillRedactor.redact(md, setOf("12", "Mom", "I'll be home tomorrow", "I'll be home tomorrow"))
        assertEquals("Open 12306,Here.<Parameters>Let's go. <Parameters>,I'm sorry. <Parameters> individual", out)
    }
}

class SkillValidateTest {
    private val ok = "---\nname: a-b\ndescription: d\n---\n## The entrance.\nx\n## Steps\nUse `phone_tap`\n## It's a place where you can make mistakes.\nx\n## How do you get it done?\nx\n## When to stop, give it to the user.\nx"

    @Test fun sharedValidation() {
        assertEquals(null, SkillDrafter.validate(ok, setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("unknown_tool", SkillDrafter.validate(ok, emptySet(), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("invalid_name", SkillDrafter.validate(ok.replace("a-b", "A B"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("missing_description", SkillDrafter.validate(ok.replace("description: d", "description:"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("missing_section", SkillDrafter.validate(ok.replace("# The entrance #", "# Start"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("sensitive", SkillDrafter.validate(ok.replace("With `phone_tap`", "The payment code is 123456"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("too_long", SkillDrafter.validate(ok + "Very".repeat(4000), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
    }

    /** The quotation marks are the values filled in from the mini-application page (with a pair of invisible tags): read the original word, and replace the copy copied into the draft by the model. */
    @Test fun quotedPageValueIsRedactedInTheModelsCopy() {
        val lits = SkillRedactor.literals("Here" + PageValues.mark("Wang Xiaoming") + "* Send a message", emptyList())
        assertEquals(setOf("Wang Xiaoming"), lits)
        assertEquals("To ${SkillRedactor.PLACEHOLDER}", SkillRedactor.redact("Send it to Wang Xiaoming", lits))
    }
}
