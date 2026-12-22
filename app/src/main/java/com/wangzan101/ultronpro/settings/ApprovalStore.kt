package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Ask / Autonomous (take it when a new task is started), save it as a small JSON file; if you have not saved it before or if you do not understand it, press Ask (default is to ask the user first).
 * Write the temporary file first and then rename it. If the power is turned off after writing half of the file, no bad files will be left behind.
 */
class ApprovalStore(private val file: File) {
    private val _autonomous: MutableStateFlow<Boolean>

    init {
        val o = runCatching { Json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull()
        _autonomous = MutableStateFlow((o?.get("autonomous") as? JsonPrimitive)?.booleanOrNull ?: false)
    }

    /**
     * Autonomous mode (off by default): After opening, normal interface operations will no longer be confirmed step by step; payment, phone calls, external sending, deletion, uninstall/clear apps, etc.
     * Actions that must be confirmed will still ask you first (see docs/modes.md). Please go to [ApprovalControl.setAutonomous] to change it, and the running tasks will be changed accordingly.
     */
    val autonomous: StateFlow<Boolean> = _autonomous.asStateFlow()

    @Synchronized fun setAutonomous(on: Boolean) {
        _autonomous.value = on
        save()
    }

    @Synchronized private fun save() {
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, buildJsonObject { put("autonomous", _autonomous.value) }.toString(), durable = false)
    }
}
