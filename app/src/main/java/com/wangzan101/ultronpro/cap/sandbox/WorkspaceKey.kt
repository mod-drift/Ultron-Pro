package com.wangzan101.ultronpro.cap.sandbox

/**
 * Sandbox workspace identification: either belongs to a single conversation ([Conversation]) or to the entire project ([Project]).
 *
 * Dialogs and built-in fixed workspaces (`self-check`, `mcp-settings`) continue to use the original ID as the transmission identifier ([wire]),
 * The host directory is `c-<id>` (or `h-<hash>`); the project workspace uses `p:<id>` as the transfer identifier, and the host directory is `p-<id>`.
 * The legal conversation number does not contain `:`, and the two will not conflict in the disk directory and serialization key.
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

        /** The way to write the project number: only use letters, numbers, `-`, `_`, no more than 64 characters; it is also the directory name of the project workspace, without `:` and path separators. */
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
