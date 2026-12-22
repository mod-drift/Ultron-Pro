package com.wangzan101.ultronpro.self

import com.wangzan101.ultronpro.core.self.SelfScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/** Workspace file to open: conversation number + sandbox path. */
data class SelfFileRequest(val conversationId: String, val path: String, val name: String?)

/** A self-UI request: open a page, or open a file. */
data class SelfUiRequest(
    val id: Long,
    val screen: SelfScreen? = null,
    val file: SelfFileRequest? = null,
    val url: String? = null,
    val loginHost: String? = null,
    val newTab: Boolean = false,
    val show: Boolean = true,
    val note: String? = null,
    val atMs: Long = System.currentTimeMillis(),
)

/**
 * Self-UI request within the process. The task is run in the service, and the interface is in MainActivity; both sides are in the same process.
 * Use StateFlow to leave a copy of the request, and it can still be processed when the interface comes back. Imitation [com.wangzan101.ultronpro.memory.MemoryRuntime.openRequest].
 */
class SelfUi {
    private val _request = MutableStateFlow<SelfUiRequest?>(null)
    val request: StateFlow<SelfUiRequest?> = _request.asStateFlow()
    private val serial = AtomicLong()

    fun requestOpen(
        screen: SelfScreen? = null,
        file: SelfFileRequest? = null,
        url: String? = null,
        loginHost: String? = null,
        newTab: Boolean = false,
        show: Boolean = true,
        note: String? = null,
    ): Long {
        val id = serial.incrementAndGet()
        _request.value = SelfUiRequest(id, screen, file, url, loginHost, newTab, show, note)
        return id
    }

    /** The interface is processed; only the same one is cleared, and subsequent requests are not deleted by mistake. */
    fun consumed(id: Long) {
        if (_request.value?.id == id) _request.value = null
    }
}

/** Extra brought back after clicking on the background notification. */
internal object SelfIntents {
    const val EXTRA_SCREEN = "ultronpro_self_screen"
    const val EXTRA_FILE = "ultronpro_self_file"
    const val EXTRA_FILE_CONVERSATION = "ultronpro_self_file_conversation"
    const val EXTRA_FILE_NAME = "ultronpro_self_file_name"
    const val EXTRA_URL = "ultronpro_self_url"
    const val EXTRA_LOGIN_HOST = "ultronpro_self_login_host"
    const val EXTRA_NEW_TAB = "ultronpro_self_new_tab"
    const val EXTRA_SHOW = "ultronpro_self_show"
}
