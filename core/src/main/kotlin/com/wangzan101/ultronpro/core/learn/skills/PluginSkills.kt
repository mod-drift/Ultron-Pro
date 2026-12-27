package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.knowledge.GuideInfo

/** Kind of plugin skills; The name is `<plugin-id>/<skill-name>`, read-only, appearing or disappearing when the plugin is enabled/disabled. */
const val PLUGIN_KIND = "plugin"

/** Read-only skills provided by plugins are enabled; Implementation is provided by the app layer and read based on the current registration performance. */
interface PluginSkills {
    /** Only skills with plugins enabled are returned; kind = [PLUGIN_KIND],name = `<pluginId>/<skillName>`。 */
    fun entries(): List<GuideInfo>

    /** Read the main text (SKILL.md or attachments of a file, removing the header); Cannot read returns null. */
    fun read(info: GuideInfo, file: String): String?
}
