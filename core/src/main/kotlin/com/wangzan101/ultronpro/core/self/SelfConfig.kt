package com.wangzan101.ultronpro.core.self

import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.Concurrency
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.ok
import com.wangzan101.ultronpro.core.tool.str
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The model is changed to the only entrance set by ULTRON-PRO (App implementation, the core only recognizes these keys).
 *
 * What can be changed by App: ** model and Key, and delete data without giving ** -- the former is the same as changing models into their own heads, spending user money, and then making them more expensive
 *The latter is irreversible. All given are reversible preference items.
 */
interface SelfConfig {
    /** Which items can be changed now and what are their respective values. */
    fun options(): List<Option>

    /** Change one item; [value] must be in [Option.choices]. Returns null if successful, otherwise a reason. */
    fun set(key: String, value: String): String?

    /** A setting; [label] is the name that people can see, [value] is the current value, [choices] is several optional values (empty means free text). */
    data class Option(val key: String, val label: String, val value: String, val choices: List<String> = emptyList())
}

const val SETTINGS_LIST = "settings_list"
const val SETTINGS_SET = "settings_set"

private fun port(ctx: ToolContext): SelfConfig =
    ctx.config.selfConfig ?: error("settings tools are not offered in this run")

/** Lists the settings of ULTRON-PRO that you can change: keys, visible names, current values, and optional values. Read only. */
internal object SettingsList : AgentTool {
    override val verb = Verb.SettingsList
    override val label = "View Settings"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe

    override fun available(ctx: ToolContext) = ctx.config.selfConfig != null

    override val def = ToolDef(SETTINGS_LIST, Prompts.tool(SETTINGS_LIST), emptyMap(), emptyList())

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ok {
        putJsonArray("settings") {
            port(ctx).options().forEach { o ->
                addJsonObject {
                    put("key", o.key); put("label", o.label); put("value", o.value)
                    if (o.choices.isNotEmpty()) putJsonArray("choices") { o.choices.forEach { add(it) } }
                }
            }
        }
    }
}

/** Change one of the settings of the ULTRON-PRO; both keys and values must be from [SettingsList]. */
internal object SettingsSet : AgentTool {
    override val verb = Verb.SettingsSet
    override val label = "Change Settings"
    override val risk = Risk.Write
    /** Don’t move the screen: What is changed is ULTRON-PRO’s own settings, which has nothing to do with the screen of the current task. */
    override val offScreen = true

    override fun available(ctx: ToolContext) = ctx.config.selfConfig != null

    override val def = ToolDef(SETTINGS_SET, Prompts.tool(SETTINGS_SET), mapOf(
        "key" to str("The setting key from settings_list."),
        "value" to str("The new value, one of that setting's choices."),
    ), listOf("key", "value"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val key = a.str("key") ?: return fail("missing_key", "Give the setting key from settings_list.")
        val value = a.str("value") ?: return fail("missing_value", "Give the new value.")
        val problem = port(ctx).set(key, value)
        if (problem != null) return fail("bad_value", problem)
        return ok {
            put("key", key)
            put("value", port(ctx).options().firstOrNull { it.key == key }?.value ?: value)
        }.committing()
    }
}
