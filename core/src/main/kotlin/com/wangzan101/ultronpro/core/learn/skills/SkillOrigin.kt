package com.wangzan101.ultronpro.core.learn.skills

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Where the imported skill comes from (in the `origin` of meta.json): source address, branch or tag, commit, skill path in the source,
 * Fingerprint of the entire directory during import ([SkillTree.hash]), permissions, and corrections made during import. In the future, checking upstream updates and clearly stating the source on the interface will rely on it.
 */
@Serializable
data class SkillOrigin(
    /** [KIND_GITHUB]、[KIND_URL]、[KIND_FILE]、[KIND_FOLDER]、[KIND_PASTE]、[KIND_SHARE]、[KIND_MARKET]、[KIND_CHAT]。 */
    val kind: String,
    /** Source address: GitHub repository address, download link, filename. */
    val url: String? = null,
    val ref: String? = null,
    val commit: String? = null,
    /** The path of the skill directory in the source (root directory is empty). */
    val path: String? = null,
    val importedAt: Long = 0,
    val treeHash: String? = null,
    val license: String? = null,
    /** Corrections made during import (correction code for [SkillDiscovery]). */
    val adapters: List<String> = emptyList(),
    /** [FORMAT_STANDARD]: Standard skills from other brands, saved as is, with notes added when reading them; [FORMAT_ULTRON-PRO]: Originally the ULTRON-PRO format. */
    val format: String = FORMAT_STANDARD,
    /** After importing, the user has modified it locally. */
    val edited: Boolean = false,
    /** The display name written separately in the source (the interface.display_name of Codex `agents/openai.yaml`. */
    val display: String? = null,
    /** The original text marked it as only manual call (Claude `disable-model-invocation`, Codex [`allow_implicit_invocation: false`): not included in the starting index. */
    val manualOnly: Boolean = false,
    /** Declare the MCP server to be used. */
    val mcp: List<String> = emptyList(),
) {
    val standard: Boolean get() = format == FORMAT_STANDARD

    /** The source of the line shown to people, such as `github.com/anthropics/skills · skills/pdf`. */
    fun label(): String {
        val where = url?.removePrefix("https://")?.removePrefix("http://")?.removeSuffix(".git")?.trimEnd('/') ?: kind
        return listOfNotNull(where, path?.takeIf { it.isNotEmpty() }).joinToString(" · ")
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val KIND_GITHUB = "github"
        const val KIND_URL = "url"
        const val KIND_FILE = "file"
        const val KIND_FOLDER = "folder"
        const val KIND_PASTE = "paste"
        const val KIND_SHARE = "share"
        const val KIND_MARKET = "market"
        const val KIND_CHAT = "chat"
        const val FORMAT_STANDARD = "standard"
        const val FORMAT_ULTRONPRO = "ultronpro"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun decode(text: String): SkillOrigin? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}
