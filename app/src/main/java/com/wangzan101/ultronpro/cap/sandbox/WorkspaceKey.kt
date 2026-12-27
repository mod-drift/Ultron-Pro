package com.wangzan101.ultronpro.cap.sandbox

/**
 * Sandbox workspace identifier: either belongs to a single dialog ([Conversation]) or to the entire project ([Project]).
 *
 * Conversations and built-in fixed workspaces ([`self-check`, [`mcp-settings`) use the original ID as the transfer identifier ([wire]),
 * The host directory is `c-<id>` (or `h-<hash>`); The project workspace uses `p:<id>` as the transport identifier, and the host directory is `p-<id>`.
 * Valid conversation numbers do not include `:`, and the two do not conflict names on disk directories or serialization keys.
 */
sealed interface WorkspaceKey {
    val wire: String

    data class Conversation(val id: String) : WorkspaceKey {
        override val wire: String get() = id
    }

    data class Project(val id: String) : WorkspaceKey {
        init {
            require(isValidProjectId(id)) { "invalid project workspace id: $id" }
        }

        override val wire: String get() = "$PROJECT_PREFIX$id"
    }

    companion object {
        private const val PROJECT_PREFIX = "p:"
        private val PROJECT_ID = Regex("[A-Za-z0-9_-]{1,64}")

        /** Item number usage: use only letters, numbers, `-`, [`_`], no more than 64 characters; Also the directory name of the project workspace, without `:` and path separators. */
        fun isValidProjectId(id: String?): Boolean = id != null && PROJECT_ID.matches(id)

        fun parse(wire: String): WorkspaceKey =
            if (wire.startsWith(PROJECT_PREFIX)) {
                val id = wire.removePrefix(PROJECT_PREFIX)
                if (isValidProjectId(id)) Project(id) else Conversation(wire)
            } else {
                Conversation(wire)
            }
    }
}
