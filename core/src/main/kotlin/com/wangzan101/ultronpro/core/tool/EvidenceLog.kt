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
/** Fact given by users: The most recent entries, each one is truncated by beginning and end. */
private const val USER_FACTS = 6
private const val USER_FACT_CHARS = EvidenceLedger.OUTPUT_CHARS

/**
 * Materials submitted to the inspector before completion. Everything read is observation ([Observation]: interfaces and web pages read, sandbox output and files read,
 * Facts in the tool results), provided by the ability in the tool results, and the distributor records it in the evidence ledger [[ledger], including the step and when;
 * User statements ([ObsKind.UserSaid]: memory of search results, answers to questions) are also recorded in [userFacts]. There is also a list of actions and the outcome of each takeover.
 * Each tool decides what it reads ([AgentTool.observations]) and what the action list writes ([[AgentTool.logTarget]).
 */
internal class EvidenceLog(private val clock: () -> Long = System::currentTimeMillis) {
    val ledger = EvidenceLedger()
    /** Now is the step (set by the scheduler before each tool execution) to record in the ledger. */
    var step: Int = 0
    /** Text of the interface state read most recently (interface read de-reuse). */
    val recentReads = ArrayDeque<String>()
    val actionLog = ArrayDeque<String>()
    /** Facts provided by the user: remembering the search results and the answers to ask_user in this task. */
    val userFacts = ArrayDeque<String>()
    /** list_apps Include the app names given launch_app in facts. */
    val appLabels = mutableMapOf<String, String>()
    /** The outcome of each takeover; No limit on the number of actions, and it won't roll out like an action checklist. */
    val takeovers = mutableListOf<String>()
    /** Files written by the assistant in write_file: Later, read_file reads back the documents the assistant wrote and does not provide answers or evidence. */
    val writtenPaths = mutableSetOf<String>()

    /**
     * Note an observation: the user says to enter [userFacts] (truncated by beginning and end), the rest of the ledger (desensitized, truncated, and removed echo, see [EvidenceLedger.add]).
     * Return to the entry recorded in the ledger; Unposted ledger (as the user said, truncated and empty) is null.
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

    /** Assistant input text (not password box): The echo in the input box cannot testify to the answer. */
    fun noteTyped(text: String) = ledger.noteTyped(text)

    private fun noteUserFact(text: String) {
        userFacts.addLast(if (text.length <= USER_FACT_CHARS) text else text.takeWhole(USER_FACT_CHARS * 3 / 4) + "\n… (Omitted in the middle)... \n" + text.takeLastWhole(USER_FACT_CHARS / 4))
        while (userFacts.size > USER_FACTS) userFacts.removeFirst()
    }

    fun noteTakeover(line: String) {
        ledger.noteTakeover()
        takeovers += line
        actionLog.addLast(line)
        while (actionLog.size > MAX_ACTION_LOG) actionLog.removeFirst()
    }

    /**
     * A line in the action list: [label] is "Step N," [target] is the object of the action, [typed] is the input word (all provided by the tool),
     * [wide] The object is left longer (URL, command, path).
     */
    fun logAction(label: String, name: String, target: String?, typed: String?, r: ToolExecution, wide: Boolean) {
        val effect = when {
            r.content["ok"] != JsonPrimitive(true) -> (r.content["error"] as? JsonPrimitive)?.content
                ?: (r.content["exitCode"] as? JsonPrimitive)?.let { "Exit code ${it.content}" } ?: "Failed"
            r.changed == false -> "The image hasn't changed"
            else -> "Effective"
        }
        val what = listOfNotNull(target?.take(if (wide) 120 else 40), typed).joinToString(" ")
        actionLog.addLast("$label $name($what) $effect")
        while (actionLog.size > MAX_ACTION_LOG) actionLog.removeFirst()
    }
}

internal fun JsonObject.argStr(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
