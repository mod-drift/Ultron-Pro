package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.agent.Turn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * After the personal assistant was retired, its long-term main dialogue (`files/personal/main-v1.json`) was moved to a normal dialogue in the side column, with the original text still there.
 * Take a look at it every time you start it: move the old files as soon as they are there (the same goes for restoring the old backup), clean up the old master session and playback after the move, and keep the recovery copy.
 * The conversation number continues to be [CONVERSATION_ID], and it was this conversation that was previously opened as a notification or memory source for the personal assistant.
 */
object PersonalHistoryImport {
    const val CONVERSATION_ID = "personal-main"

    @Serializable internal data class Message(val role: String, val text: String, val at: Long = 0)
    @Serializable internal data class State(val messages: List<Message> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }

    /** Moved returns true. Old files that cannot be read are kept as they are and are not deleted. */
    fun run(filesDir: File, store: ConversationStore, title: String): Boolean {
        val dir = File(filesDir, "personal")
        val file = File(dir, "main-v1.json").takeIf { it.isFile } ?: File(dir, "main-v1.json.bak").takeIf { it.isFile }
        if (file == null) {
            if (dir.isDirectory) cleanReplays(dir)
            return false
        }
        val state = runCatching { json.decodeFromString<State>(file.readText()) }.getOrNull() ?: return false
        val imported = store.import(CONVERSATION_ID, turns(state.messages))
        if (imported) store.rename(CONVERSATION_ID, title)
        File(dir, "main-v1.json").delete()
        File(dir, "main-v1.json.bak").delete()
        cleanReplays(dir)
        return imported
    }

    private fun cleanReplays(dir: File) {
        File(dir, "replays").deleteRecursively()
        dir.delete() // Only delete empty directories and keep main-v1.json.unreadable-* and other files saved in the old version.
    }

    /** Each sentence of the user starts a round, and the assistant's reply (including task results) that follows is continued in this round of answers; the first reply without the user's words enters the first round. */
    internal fun turns(messages: List<Message>): List<Turn> {
        val out = mutableListOf<Turn>()
        val lead = mutableListOf<String>()
        for (m in messages) {
            val text = m.text.trim()
            if (text.isEmpty()) continue
            if (m.role == "user") {
                out += Turn(userText = text, status = "succeeded", atMs = m.at.takeIf { it > 0 })
            } else if (out.isEmpty()) {
                lead += text
            } else {
                val last = out.last()
                out[out.lastIndex] = last.copy(outcome = listOf(last.outcome, text).filter { it.isNotEmpty() }.joinToString("\n\n"))
            }
        }
        if (lead.isNotEmpty() && out.isNotEmpty()) {
            out[0] = out[0].copy(outcome = (lead + out[0].outcome).filter { it.isNotEmpty() }.joinToString("\n\n"))
        }
        return out
    }

}
