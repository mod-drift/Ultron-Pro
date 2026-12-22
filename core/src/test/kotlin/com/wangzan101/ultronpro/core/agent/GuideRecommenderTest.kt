package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.learn.knowledge.GuideInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideRecommenderTest {
    /** The description of each skill in the index is first cut to 199 units: when the cut point falls in the middle of the emoji, one space is returned, and it does not end with half an agent. */
    @Test fun anIndexedDescriptionIsNotCutInsideAnEmoji() {
        val long = GuideInfo("skill", "s", "S", "d".repeat(198) + "And the twilight and the twilight", emptyList(), emptyList(), emptyList())
        assertEquals("- skill:s(S):" + "d".repeat(198) + "…", GuideRecommender.skillLines(listOf(long), budget = 10_000))
    }
}
