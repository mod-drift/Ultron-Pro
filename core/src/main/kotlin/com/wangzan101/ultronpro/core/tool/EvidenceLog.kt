package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.model.takeLastWhole
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.screen.observation.ObsForm
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.safety.verify.EvidenceLedger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val RECENT_READS = 3
internal const val MAX_READ_CHARS = EvidenceLedger.READ_CHARS
private const val MAX_ACTION_LOG = 30
/** Facts given by the user: the most recent ones, each truncated from beginning to end. */
private const val USER_FACTS = 6
private const val USER_FACT_CHARS = EvidenceLedger.OUTPUT_CHARS

/**
 * Materials to be handed over to the verifier before completion. Everything read is observation ([Observation]: the interface and web page read, the sandbox output and the file read,
 * Facts in the tool result), given by the ability in the tool result, the distributor records it into the evidence ledger [ledger] via [observe], with which step and when;
 * What the user said ([ObsKind.UserSaid]: memory search results, answers to questions) is also recorded in [userFacts]. There is also a list of actions and the ending of each takeover.
 * Each tool decides by itself what to read ([AgentTool.observations]) and what to write in the action list ([AgentTool.logTarget]).
 */
internal class EvidenceLog(private val clock: () -> Long = System::currentTimeMillis) {
    val ledger = EvidenceLedger()
    /** What step is it now (set by the scheduler before each execution of the tool), record the source of it in the ledger. */
    var step: Int = 0
    /** The text of the interface status read several times recently (interface reading and reuse). */
    val recentReads = ArrayDeque<String>()
    val actionLog = ArrayDeque<String>()
    /** Facts given by the user: memory retrieval results, answers to ask_user in this task. */
    val userFacts = ArrayDeque<String>()
    /** The App name given by list_apps is included in the fact of launch_app. */
    val appLabels = mutableMapOf<String, String>()
    /** The ending of each takeover; no limit on the number, and will not get out like the action list. */
    val takeovers = mutableListOf<String>()
    /** The file written by the assistant using write_file: what is read back by read_file is written by the assistant himself, and the answer is not provided as evidence. */
    val writtenPaths = mutableSetOf<String>()

    /**
     * Note an observation: What the user said goes into [userFacts] (truncate by head and tail), and the rest goes into the ledger (desensitize, truncate, and remove echo, see [EvidenceLedger.add]).
     * Returns the entry recorded in the ledger; the entry that is not entered in the ledger (the one stated by the user and is empty after truncation) is null.
     */
    fun observe(o: Observation): Observation? {
        if (o.kind == ObsKind.UserSaid) {
            noteUserFact(o.text)
            return null
        }
        if (o.form == ObsForm.Interface) {
            recentReads.addLast(o.text)
            while (recentReads.size > RECENT_READS) recentReads.removeFirst()
        }
        return ledger.add(o, step, clock())
    }

    /** The words entered by the assistant into the input box (not the password box): the echo in the input box cannot prove the answer. */
    fun noteTyped(text: String) = ledger.noteTyped(text)

    private fun noteUserFact(text: String) {
        userFacts.addLast(if (text.length <= USER_FACT_CHARS) text else text.takeWhole(USER_FACT_CHARS * 3 / 4) + "\n... (intermediate omitted) \n" + text.takeLastWhole(USER_FACT_CHARS / 4))
        while (userFacts.size > USER_FACTS) userFacts.removeFirst()
    }

    fun noteTakeover(line: String) {
        ledger.noteTakeover()
        takeovers += line
        actionLog.addLast(line)
        while (actionLog.size > MAX_ACTION_LOG) actionLog.removeFirst()
    }

    /**
     * The action list line: [label] is the "N step", [target] is the object of the action, [typed] is the type of word that is entered (all given by tools)
     * When [wide], the object will be longer (web address, command, path).
     */
    fun logAction(label: String, name: String, target: String?, typed: String?, r: ToolExecution, wide: Boolean) {
        val effect = when {
            r.content["ok"] != JsonPrimitive(true) -> (r.content["error"] as? JsonPrimitive)?.content
                ?: (r.content["exitCode"] as? JsonPrimitive)?.let { "Exit code ${it.content}" } ?: "Failed"
            r.changed == false -> "The picture is unchanged"
            else -> "Entry into force"
        }
        val what = listOfNotNull(target?.take(if (wide) 120 else 40), typed).joinToString(" ")
        actionLog.addLast("$label $name($what) $effect")
        while (actionLog.size > MAX_ACTION_LOG) actionLog.removeFirst()
    }
}

internal fun JsonObject.argStr(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
