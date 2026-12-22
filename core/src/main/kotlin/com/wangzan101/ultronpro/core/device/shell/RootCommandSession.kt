package com.wangzan101.ultronpro.core.device.shell

/** Supervise commands on the execution side of su. Standard input is left to the App, and the process group that terminates this command is terminated when it is closed. */
object RootCommandSession {
    private const val SYSTEM_SHELL = "/system/bin/sh"

    /**
     * Only detect fixed system paths and do not retrieve supervisory programs from the command environment or user directory.
     * When there is no available setsid or kill, it will still be executed in the original way, and the app will end su.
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
     * The caller places the command in variable c. setsid will be waited for by -w when forking the process, and the supervision script will obtain the actual group number in the new session.
     * Parameters only accept executable files and parameters fixed in the code, and are not used to splice user input.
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
