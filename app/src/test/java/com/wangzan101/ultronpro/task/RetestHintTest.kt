package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.Provider
import org.junit.Assert.assertEquals
import org.junit.Test

class RetestHintTest {
    private val untested = Provider("p1", "Local", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:8000/v1", models = emptyList())
    private val hint = { name: String -> "retest $name" }

    /** The model failed and the main model failed: a different line after that pointed to the "retest" of the house. */
    @Test fun modelFailureWithUntestedMainPointsToRetest() {
        val end = RetestHint.apply(TaskState.Failed("No model found.", FailKind.Model), untested, hint)
        assertEquals(TaskState.Failed("No model found.\nretest Local", FailKind.Model), end)
    }

    /** The main model has been tested, or it is not a problem with the model: return as is. */
    @Test fun otherEndsStayAsTheyAre() {
        val model = TaskState.Failed("No model found.", FailKind.Model)
        assertEquals(model, RetestHint.apply(model, null, hint))
        val guard = TaskState.Failed("It's safe to stop.", FailKind.Guard)
        assertEquals(guard, RetestHint.apply(guard, untested, hint))
        assertEquals(TaskState.Cancelled, RetestHint.apply(TaskState.Cancelled, untested, hint))
    }
}
