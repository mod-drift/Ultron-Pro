package com.wangzan101.ultronpro.core.device.shell

/** Execute supervision commands on su. Leave standard input to the App; close the process group for this command. */
object RootCommandSession {
    private const val SYSTEM_SHELL = "/system/bin/sh"

    /**
     * Only probe fixed system paths, without retrieving supervisors from the command environment or user directory.
     * If no setsid or kill is available, it continues to execute as is, with the app ending su as a backup.
     */
    val androidScript = script(
        shell = SYSTEM_SHELL,
        setsid = listOf(
            listOf("/system/bin/setsid"),
            listOf("/system/bin/toybox", "setsid"),
        ),
        kill = listOf(
            listOf("/system/bin/kill"),
            listOf("kill"),
            listOf("/system/bin/toybox", "kill"),
        ),
    )

    /**
     * The caller places the command in variable c. setsid is waited by -w when deriving processes, and the supervisor script obtains the actual group number in the new session.
     * Parameters only accept executable files and parameters fixed in the code and are not used to splice user input.
     */
    internal fun script(shell: String, setsid: List<List<String>>, kill: List<List<String>>): String {
        require(setsid.all { it.isNotEmpty() } && kill.all { it.isNotEmpty() })
        val supervisor = """
            set +m
            group=${'$'}${'$'}
            exec 3<&0
            "${'$'}3" -c "${'$'}1" </dev/null 3<&- &
            child=${'$'}!
            (
                IFS= read -r stop <&3
                ${'$'}2 -s KILL -- "-${'$'}group" 2>/dev/null
            ) &
            watcher=${'$'}!
            exec 3<&-
            wait "${'$'}child"
            status=${'$'}?
            ${'$'}2 -s KILL -- "${'$'}watcher" 2>/dev/null
            wait "${'$'}watcher" 2>/dev/null
            exit "${'$'}status"
        """.trimIndent()
        val b = StringBuilder()
        b.append("ultronpro_supervise='").append(supervisor).append("'; ultronpro_kill=; ")
        kill.forEachIndexed { index, candidate ->
            val invocation = candidate.joinToString(" ")
            b.append(if (index == 0) "if " else "elif ")
                .append(available(candidate)).append(" && ")
                .append(invocation).append(" -s 0 -- \"${'$'}${'$'}\" >/dev/null 2>&1; then ")
                .append("ultronpro_kill=\"").append(invocation).append("\"; ")
        }
        if (kill.isNotEmpty()) b.append("fi; ")
        if (setsid.isNotEmpty()) {
            b.append("if [ -n \"${'$'}ultronpro_kill\" ]; then ")
            setsid.forEachIndexed { index, candidate ->
                val invocation = candidate.joinToString(" ")
                b.append(if (index == 0) "if " else "elif ")
                    .append(available(candidate)).append(" && ")
                    .append(invocation).append(" -w \"").append(shell).append("\" -c 'exit 0' </dev/null >/dev/null 2>&1; then ")
                    .append("exec ").append(invocation).append(" -w \"").append(shell)
                    .append("\" -c \"${'$'}ultronpro_supervise\" ultronpro-root \"${'$'}c\" \"${'$'}ultronpro_kill\" \"").append(shell).append("\"; ")
            }
            b.append("fi; fi; ")
        }
        b.append("exec \"").append(shell).append("\" -c \"${'$'}c\" </dev/null")
        return b.toString()
    }

    private fun available(command: List<String>): String =
        if (command[0].startsWith('/')) "[ -x ${command[0]} ]"
        else "command -v ${command[0]} >/dev/null 2>&1"
}
