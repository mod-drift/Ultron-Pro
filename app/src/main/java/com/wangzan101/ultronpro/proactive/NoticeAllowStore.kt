package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*

/**
 * Active ability to read notifications of which apps: package name whitelist, own a JSON file, and complete atomic replacement. Default is empty: read none.
 *
 * The file that cannot be read (broken, written in a newer version) is counted as empty - I would rather read less; but this does not mean that the user has not selected any: [readable] is false at this time,
 * You cannot use this empty list to delete things you have saved elsewhere (see LearnRunner.poke). The next time the user changes the list, write it as usual, and it will be readable later.
 *
 * (a) The less read side when it is not written: remove a App and take effect in the memory (no more in this operation) and add a App;
 * Both are not properly stored ([setAllowed] returns false), and do not throw it out. Unsurveilted "Drop" restarts to do it, see [AllowEdits].
 */
class NoticeAllowStore(private val file: File) {
    /** Is the list really read out (it counts as being read out if there is no file: it is empty). */
    @Volatile var readable: Boolean = true
        private set

    private val mutable = MutableStateFlow(load())
    val state: StateFlow<Set<String>> = mutable.asStateFlow()

    fun current(): Set<String> = mutable.value

    /**
     * The list in the memory is smaller than in the document (with "deposit" not on the list): next time you change the list, you write it again.
     * The page will prompt the user to make another selection when seeing this - as long as it has not been written yet, it will keep prompting, regardless of whether the most recent change was successful or not.
     */
    @Volatile var dirty = false
        private set

    /**
     * Read or not read notifications from this app. Return whether it has been saved (the list is already like this and the files are correct, so there is no need to write it down, it is considered saved).
     * When it is not saved: the deleted ones will still be deleted in the memory, and the added ones will not be added (the apps that are already in the list will not be affected and will still be counted).
     */
    @Synchronized fun setAllowed(pkg: String, allowed: Boolean): Boolean {
        val now = current()
        val next = if (allowed) now + pkg else now - pkg
        if (next == now && !dirty) return true
        if (persist(next)) return true
        if (!allowed) {
            mutable.value = next
            dirty = true
            return false
        }
        // All that's not written is a copy of another App "Done": this App is already on the list, and it's in the file
        return next == now
    }

    @Synchronized fun clear(): Boolean {
        if (persist(emptySet())) return true
        mutable.value = emptySet()
        dirty = true
        return false
    }

    /** Write the entire copy; replace the copy in the memory when it is done. If writing cannot continue (the storage is full, the directory cannot be written), false is returned, and the memory is not moved. */
    private fun persist(next: Set<String>): Boolean {
        try {
            file.parentFile?.mkdirs()
            val json = buildJsonObject {
                put("version", 1)
                put("allowed", JsonArray(next.sorted().map(::JsonPrimitive)))
            }
            // First download and then replace: no empty file will be left to replace the original list after a power outage
            AtomicFiles.write(file, json.toString(), durable = true)
        } catch (e: java.io.IOException) {
            return false
        } catch (e: SecurityException) {
            return false
        }
        readable = true
        dirty = false
        mutable.value = next
        return true
    }

    private fun load(): Set<String> {
        if (!file.exists()) return emptySet()
        return runCatching {
            val o = Json.parseToJsonElement(file.readText()).jsonObject
            require(o["version"]?.jsonPrimitive?.int == 1)
            o.getValue("allowed").jsonArray.map { it.jsonPrimitive.content }.toSet()
        }.getOrElse {
            readable = false
            emptySet()
        }
    }
}

/** The user chose App (only the name of the package) which was not read and whose list file was not written: there was a preference to restart and do it first. */
interface AllowRevokes {
    var allowRevoked: Set<String>
}

/**
 * Two steps for re-listing: to write a list file; to write this App into [AllowRevokes] when it is not written "not read."
 * If you don’t remember, it will not be read in this run, but it is still in the file. It will be read again when the process is restarted, and the user does not know.
 *
 * This note is just my best effort: if the list cannot be written, it is probably because the storage is full, and at that time, the preferences may not be written (I don’t know whether it is written or not).
 * The real bottom line is the "unsaved, please choose again" line on the page, as long as the list is not written down and is still in progress ([NoticeAllowStore.dirty]).
 */
internal object AllowEdits {
    /** Read or not read this App: Returns whether the list file is saved (see [NoticeAllowStore.setAllowed]). */
    fun set(store: NoticeAllowStore, revokes: AllowRevokes, pkg: String, allowed: Boolean): Boolean {
        val saved = store.setAllowed(pkg, allowed)
        val pending = revokes.allowRevoked
        val next = when {
            !allowed && !saved -> pending + pkg
            saved -> pending - pkg
            else -> pending
        }
        if (next != pending) revokes.allowRevoked = next
        return saved
    }

    /** Starts: Last time the "not read" that was not stored, removes it from the memory list and then tries to write it back; the written one is not recorded. The button is to be moved before any notice is read. */
    fun replay(store: NoticeAllowStore, revokes: AllowRevokes) {
        val pending = revokes.allowRevoked
        if (pending.isEmpty()) return
        val left = pending.filterNot { store.setAllowed(it, false) }.toSet()
        if (left != pending) revokes.allowRevoked = left
    }
}
