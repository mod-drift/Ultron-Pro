package com.wangzan101.ultronpro.settings.ui.models

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal sealed interface MediaTest {
    data object Idle : MediaTest
    data object Running : MediaTest
    data object Ok : MediaTest
    data class Failed(val reason: String) : MediaTest
}

/** Each selection (including service provider, model, protocol) is recorded separately. When switching away and then switching back, existing payment requests may still be in progress. */
internal class MediaTrials<C : Any>(private val scope: CoroutineScope) {
    private val results = MutableStateFlow<Map<C, MediaTest>>(emptyMap())
    val states = results.asStateFlow()

    fun start(choice: C, generate: suspend () -> MediaTest) {
        // Take the position before starting the programme and avoid submitting two consecutive clicks.
        results.update { current ->
            if (current[choice] == MediaTest.Running) return
            current + (choice to MediaTest.Running)
        }
        scope.launch {
            var result: MediaTest = MediaTest.Idle
            try {
                result = generate()
            } finally {
                results.update { it + (choice to result) }
            }
        }
    }
}
