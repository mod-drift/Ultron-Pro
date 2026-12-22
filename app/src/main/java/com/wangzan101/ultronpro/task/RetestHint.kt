package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.settings.Provider

/**
 * When the task fails due to the model, and the main model has not passed the test in its home ([untested], see [com.wangzan101.ultronpro.settings.ProviderStore.untestedMainProvider]):
 * After the cause, we're going to have another line.,The "retest" point to the family.([hint] Give me the name of the service provider.). The other endings return as they are.
 */
internal object RetestHint {
    fun apply(end: TaskState, untested: Provider?, hint: (String) -> String): TaskState =
        if (end is TaskState.Failed && end.kind == FailKind.Model && untested != null) {
            end.copy(reason = end.reason + "\n" + hint(untested.name))
        } else end
}
