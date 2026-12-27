package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.settings.Provider

/**
 * When the task fails because of the model, and the main model has not passed the test in its home ([untested], see [com.wangzan101.ultronpro.settings.ProviderStore.untestedMainProvider]):
 * Add a new line after the reason to point to the "retest" of that company ([hint] give this sentence with the name of the service provider). All other endings are returned as is.
 */
internal object RetestHint {
    fun apply(end: TaskState, untested: Provider?, hint: (String) -> String): TaskState =
        if (end is TaskState.Failed && end.kind == FailKind.Model && untested != null) {
            end.copy(reason = end.reason + "\n" + hint(untested.name))
        } else end
}
