package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*

/**
 * Proactive ability to read notifications from certain apps: package name whitelist, create your own JSON file, and replace the entire copy with atomic replacement. Default empty: none are read.
 *
 * If the file can't be read (corrupted, written in an updated version), count it as empty—better to read less; But this does not mean the user has selected none :[readable] which is false in this case,
 * Nowhere else can you use this empty list to delete what you've already saved (see LearnRunner.poke). The next time users change their list, they write as usual, and afterwards they can read it aloud.
 *
 * When you can't write (like when your storage is full), move to the side that reads less: removing an app still takes effect in memory (this time it won't be read during runtime); adding another app doesn't work;
 * Both truthfully say they were not saved ([setAllowed] returns false), and do not throw them out. Unsaved "uninstall" must be redone after restarting, see [AllowEdits].
 */
class NoticeAllowStore(private val file: File) {
    /** Did the list really read out (no file counts as read: it's empty). */
    @Volatile var readable: Boolean = true
        private set

    private val mutable = MutableStateFlow(load())
    val state: StateFlow<Set<String>> = mutable.asStateFlow()

    fun current(): Set<String> = mutable.value

    /**
     * The list in memory is smaller than the one in the file (if you have "removed" it, you can't save it): next time you change the list, write it again regardless of whether it changes.
     * When the page shows this prompt, users can select again—as long as the achievement hasn't been written yet, it keeps prompting, not the most recent change that didn't work.
     */
    @Volatile var dirty = false
        private set

    /**
     * Whether to read notifications from this app. Return whether it has already been saved? (The list is always like this, and the files match, so no need to write it—it counts as saved).
     * If not saved: deleted apps will still be removed from memory, and added apps will not be added (apps already on the list are not affected and still count).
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
        // What wasn't written was just the "removal" of other apps: this app was already in the list, and it was also in the file
        return next == now
    }

    @Synchronized fun clear(): Boolean {
        if (persist(emptySet())) return true
        mutable.value = emptySet()
        dirty = true
        return false
    }

    /** Write the whole thing; It became the part from the memory I just swapped. If it can't write (storage is full, directory cannot be writable), returns false, and the memory is inactive. */
    private fun persist(next: Set<String>): Boolean {
        try {
            file.parentFile?.mkdirs()
            val json = buildJsonObject {
                put("version", 1)
                put("allowed", JsonArray(next.sorted().map(::JsonPrimitive)))
            }
            // Place the disk first, then replace: After power outage, no blank file remains to replace the original list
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

/** If the user selects "Do Not Read" or the list file is not written (only the package name), it will appear in preferences and will be followed after restarting. */
interface AllowRevokes {
    var allowRevoked: Set<String>
}

/**
 * Two steps to revise the list: write the list document; If you don't write 'not read', record this app in [AllowRevokes].
 * If you don't remember it, this time it won't read during the runtime, but the file still retains it. Once the process restarts, it reads again without the user knowing.
 *
 * This is just a matter of doing my best: if you can't write the list, it's probably because the storage is full, and at that time, preferences probably won't be able to continue (whether you wrote it here is unknown).
 * The real catch-up is the phrase on the page: "If you haven't saved it, please choose again"—as long as the list isn't written yet, the achievement will remain ([NoticeAllowStore.dirty]).
 */
internal object AllowEdits {
    /** Read this app: Return list file saved (see [NoticeAllowStore.setAllowed]). */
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

    /** At startup: remove the "Do Not Read" option from memory that wasn't saved last time, then try writing it again; What is written is no longer remembered. Dial before reading any notifications. */
    fun replay(store: NoticeAllowStore, revokes: AllowRevokes) {
        val pending = revokes.allowRevoked
        if (pending.isEmpty()) return
        val left = pending.filterNot { store.setAllowed(it, false) }.toSet()
        if (left != pending) revokes.allowRevoked = left
    }
}
