package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.knowledge.GuideInfo

/** Kind of plug-in skill; name is `<plugin-id>/<skill-name>`, read-only, appears or disappears when the plug-in is enabled/disabled. */
const val PLUGIN_KIND = "plugin"

/** The read-only skill provided by the plug-in is enabled; the implementation is provided by the app layer and is read according to the current registration performance. */
interface PluginSkills {
    /** Only returns skills with plug-ins enabled; kind = [PLUGIN_KIND],name = `<pluginId>/<skillName>`. */
    fun entries(): List<GuideInfo>

    /** Read the text of a file (SKILL.md or attachment, remove the header); return null if not read. */
    fun read(info: GuideInfo, file: String): String?
}
