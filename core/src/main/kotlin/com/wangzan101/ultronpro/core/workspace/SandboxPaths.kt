package com.wangzan101.ultronpro.core.workspace

import java.io.File
import java.nio.file.Files

/** The model only sees the path in the sandbox; Here, the norm is standardized and the boundary is judged. */
object SandboxPaths {
    const val WORKSPACE = "/workspace"
    const val SKILLS = "/opt/ultronpro/skills"
    /** MCP package cache shared by all workspaces and writable in sandboxes (only written by commands via binding mounts, not shared via normalize/isWritable bridge). */
    const val MCP_CACHE = "/opt/ultronpro/mcp-cache"
    /** User home directory: Hosted outside the root file system, retained when switching runtime environments (see the app's SandboxDirs.home). */
    const val HOME = "/root"

    /** Single file name: does not include path separators, control characters, format characters (rewrite direction, zero width, etc., so the displayed name does not match the actual one), and line/segment separators. */
    fun plainName(n: String): Boolean =
        n.isNotEmpty() && '/' !in n && '\\' !in n && n != "." && n != ".." &&
            n.codePoints().noneMatch(::hiddenChar)

    /** Control characters, format characters (Cf), and U+2028/U+2029. */
    fun hiddenChar(cp: Int): Boolean =
        Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt() || cp == 0x2028 || cp == 0x2029

    /** Relative paths are based on [cwd]; After normalization, null is not returned under [WORKSPACE] or [[SKILLS]. */
    fun normalize(path: String, cwd: String = WORKSPACE): String? {
        if (path.isEmpty() || '\u0000' in path) return null
        val parts = ArrayDeque<String>()
        for (seg in (if (path.startsWith("/")) path else "$cwd/$path").split('/')) when (seg) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull() ?: return null
            else -> parts.addLast(seg)
        }
        val n = "/" + parts.joinToString("/")
        return n.takeIf { under(it, WORKSPACE) || under(it, SKILLS) }
    }

    /** Only workspaces can be written; Skill catalog read-only. */
    fun isWritable(normalized: String): Boolean = under(normalized, WORKSPACE)

    /**
     * [root] under [sandboxRel]; Check symbolic links paragraph by paragraph: points to anything outside [root] or where the target does not exist (you can't see where it will fall when you write it), all are null.
     * The final canonicalFile must also remain under [root].
     */
    fun resolveHost(root: File, sandboxRel: String): File? {
        val base = root.canonicalFile
        var cur = base
        for (seg in sandboxRel.split('/')) {
            if (seg.isEmpty() || seg == ".") continue
            if (seg == "..") return null
            cur = File(cur, seg)
            val p = cur.toPath()
            if (Files.isSymbolicLink(p)) {
                if (!Files.exists(p)) return null
                cur = cur.canonicalFile
                if (!inside(cur, base)) return null
            }
        }
        return cur.canonicalFile.takeIf { inside(it, base) }
    }

    private fun under(p: String, root: String) = p == root || p.startsWith("$root/")
    private fun inside(f: File, base: File) = f == base || f.path.startsWith(base.path + File.separator)
}
