package com.wangzan101.ultronpro.core.cap.phonedata

import com.wangzan101.ultronpro.core.action.ActionRisk
import com.wangzan101.ultronpro.core.action.Risk as ApprovalRisk
import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.workspace.DeviceFileImport
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.tool.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/**
 * Mobile data capabilities: Directly read/write SMS, call logs, contacts, calendar, health, media, clipboard, system settings, app management, and more, without going through the interface.
 * Permissions are granted once by the built-in assistant (shell identity) for ULTRON-PRO, followed by the standard interface; Only the shell has it (background clipboard, some switches) and is done by the assistant each time.
 * When a certain item cannot obtain permission, it truthfully reports permission_missing, and the original interface operation still works.
 */
const val PHONE_DATA = "phonedata"

/** which type of data to read; Distribute by these names on the App side. */
object PhoneDataKinds {
    val read = listOf(
        "sms", "sms_code", "sms_thread", "call_log", "contacts", "contact", "calendar", "health", "media",
        "clipboard", "device_status", "location", "app_usage", "app_storage", "apps", "system_setting", "notifications", "system_audio",
    )
    val write = listOf(
        "sms_insert", "sms_mark_read", "sms_delete", "call_log_delete", "contact_save", "contact_delete",
        "calendar_save", "calendar_delete", "health_write", "clipboard", "system_setting", "toggle", "app", "screen",
    )
    /** Delete a text message, call log, contact, or schedule: can't be recovered, but follow the instructions without asking (note this in the approval record). */
    val irreversible = setOf("sms_delete", "call_log_delete", "contact_delete", "calendar_delete")
    /** Uninstall or clear all data from an app: reset or clear the data, always asking the user first. */
    val resetAppOps = setOf("uninstall", "clear_data")
}

/**
 * Implemented on the app side. Submit the parameters to the app as is (the tool has already checked kind); The result is given to the model's JSON, and on failure, it is 
 * '{"OK":false,"error":Code,"message":...} `。 The write result includes before/after/changed/verified (read back after writing and verified).
 */
interface PhoneDataPort {
    suspend fun read(kind: String, args: JsonObject): JsonObject
    suspend fun write(kind: String, args: JsonObject): JsonObject
    suspend fun sendSms(to: String, text: String, sim: String?): JsonObject
}

/**
 * Copy an item found by phone_data_read kind=media (id or content:// URI) into /workspace/inbox/ in [workspace],
 * Walking and reading media have the same permission; Returns the actual workspace path and number of bytes.
 */
fun interface MediaImporter {
    suspend fun import(id: String, workspace: String): DeviceFileImport
}

/** [mediaTools]: Tools (copy_media_to_workspace) provided by the assembly layer that require sandbox use, only given when [media] is available. */
internal class PhoneDataCapability(val port: PhoneDataPort, val media: MediaImporter? = null,
    private val mediaTools: List<AgentTool> = emptyList()) : Capability {
    override val id = PHONE_DATA
    override val folds = true
    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = PhoneDataGroup.tools + mediaTools
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(PHONE_DATA))) else emptyList()
    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }
    companion object { val KEY = CapabilityKey<PhoneDataCapability>(PHONE_DATA) }
}

internal object PhoneDataGroup {
    val tools: List<AgentTool> = listOf(PhoneDataRead, PhoneDataWrite, SmsSend)
}

private fun anyObject(d: String) = buildJsonObject {
    put("type", "object"); put("description", d); put("additionalProperties", true)
}

private interface PhoneDataTool : AgentTool {
    override val capability get() = PHONE_DATA
    override val offScreen get() = true
    override fun available(ctx: ToolContext) = ctx[PhoneDataCapability.KEY] != null
}

private suspend fun guarded(block: suspend () -> JsonObject): ToolExecution = try {
    ToolExecution(block())
} catch (e: CancellationException) {
    throw e
} catch (e: SecurityException) {
    fail("permission_missing", e.message ?: "Android did not grant the permission for this data.")
} catch (e: Exception) {
    fail("phone_data_failed", e.message ?: e.javaClass.simpleName)
}

private val commonProps = mapOf(
    "query" to str("Text to match (sender, number, name, title, body, file name...)."),
    "id" to str("Item id from an earlier result (message, thread, contact, event, file...)."),
    "from" to str("Start of the time range: ISO date/time (2026-11-01 or 2026-11-01T08:00) or epoch milliseconds."),
    "to" to str("End of the time range, same forms as from. A date without a time includes that whole day."),
    "limit" to int("Maximum items, 1-500 (default 50).", 1, 500),
)

internal object PhoneDataRead : PhoneDataTool {
    override val verb = Verb.PhoneDataRead
    override val label = "Read phone data"
    override val risk = Risk.Read
    override val entry = Entry.Opens
    override val def = ToolDef("phone_data_read", Prompts.tool("phone_data_read"), mapOf(
        "kind" to str("What to read.", PhoneDataKinds.read),
    ) + commonProps + mapOf(
        "type" to str("Sub-type: health record type (steps, heart_rate, sleep, distance, calories, weight...), media type (image, video, audio, file), sms box (inbox, sent, draft, all), setting namespace (system, secure, global)."),
        "key" to str("Setting key for system_setting; package name for app_usage or apps."),
        "seconds" to int("system_audio: how long to record (default 15); sms_code: how long to wait for the code (default 60). 1-600.", 1, 600),
    ), listOf("kind"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.str("kind")!!
        if (kind !in PhoneDataKinds.read) throw ArgError("kind", "one of ${PhoneDataKinds.read.joinToString()}")
        return guarded { ctx[PhoneDataCapability.KEY]!!.port.read(kind, a.o) }
    }
}

internal object PhoneDataWrite : PhoneDataTool {
    override val verb = Verb.PhoneDataWrite
    override val label = "Modify phone data"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("phone_data_write", Prompts.tool("phone_data_write"), mapOf(
        "kind" to str("What to change.", PhoneDataKinds.write),
        "id" to str("Item id to change or delete (message, thread, call, contact, event)."),
        "op" to str("For app: force_stop, disable, enable, uninstall, clear_data, grant, revoke. For toggle/screen: on, off, lock, brightness, or the value to set."),
        "type" to str("system_setting only: setting namespace (default system).", listOf("system", "secure", "global")),
        "target" to str("Package name (app), toggle name (wifi, bluetooth, mobile_data, airplane, location, nfc, dnd, auto_rotate), setting key, or permission for grant/revoke."),
        "value" to str("New value: setting value, clipboard text, brightness 0-255, sms body..."),
        "fields" to anyObject("Fields for saving: contact {name, phones[], emails[], org, note}; calendar {title, start, end, all_day, location, description, reminder_minutes}; sms_insert {address, body, box: inbox|sent|draft, date}; health_write {type, value, start, end, unit}."),
    ), listOf("kind"))

    override fun approvalRisk(args: JsonObject): ApprovalRisk {
        val kind = (args["kind"] as? JsonPrimitive)?.contentOrNull
        val op = (args["op"] as? JsonPrimitive)?.contentOrNull
        val reset = kind == "app" && op in PhoneDataKinds.resetAppOps
        if (!reset && kind !in PhoneDataKinds.irreversible) return ApprovalRisk(ActionRisk.Change)
        if (!reset) return ApprovalRisk(ActionRisk.Irreversible)
        val what = listOfNotNull(kind, op, (args["target"] as? JsonPrimitive)?.contentOrNull, (args["id"] as? JsonPrimitive)?.contentOrNull).joinToString(" ")
        return ApprovalRisk(ActionRisk.Irreversible, ask = ConfirmationRequest(IrrevAction.delete, what, "$label:$what", null, "ultronpro:$PHONE_DATA"))
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.str("kind")!!
        if (kind !in PhoneDataKinds.write) throw ArgError("kind", "one of ${PhoneDataKinds.write.joinToString()}")
        return guarded { ctx[PhoneDataCapability.KEY]!!.port.write(kind, a.o) }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        listOf("kind", "op", "target", "id").mapNotNull { (o[it] as? JsonPrimitive)?.contentOrNull }.joinToString(" ")
}

internal object SmsSend : PhoneDataTool {
    override val verb = Verb.SmsSend
    override val label = "Send text messages"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("sms_send", Prompts.tool("sms_send"), mapOf(
        "to" to str("Recipient phone number."),
        "text" to str("Message text; long text is split into parts automatically."),
        "sim" to str("Optional SIM subscription id from phone_data_read kind=device_status; leave out for the default SIM."),
    ), listOf("to", "text"))

    /** If you send it and can't be retrieved, just follow it without asking (note it in the approval record). */
    override fun approvalRisk(args: JsonObject) = ApprovalRisk(ActionRisk.Irreversible)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val to = a.str("to", min = 3, max = 40)!!
        val text = a.str("text", max = 5000)!!
        return guarded { ctx[PhoneDataCapability.KEY]!!.port.sendSms(to, text, a.str("sim", max = 40)) }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["to"] as? JsonPrimitive)?.contentOrNull
}

