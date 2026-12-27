package com.wangzan101.ultronpro.core.cap.root

/**
 * Will a single root command change anything: run read-only directly, ask the user first when asked if you can modify it. If you're unsure, you always assume you will make changes:
 * Unfamiliar commands, command substitutions, redirects for writing files, here-doc, handing words to another shell or interpreter — all count as being able to modify them.
 * Cut it in the way of sh (quotes, escape, ; && || | & Line breaks, parentheses), each paragraph is judged separately; only when all paragraphs are read-only are they considered read-only.
 */
object RootCommandClass {
    enum class Kind { ReadOnly, Changes }

    /** This PATH is also used when running no-confirm commands to ensure that the bare command name does not resolve to the user directory. */
    const val SYSTEM_COMMAND_PATH = "/system/bin"

    fun classify(command: String): Kind {
        val commands = split(command) ?: return Kind.Changes
        if (commands.isEmpty()) return Kind.Changes
        return if (commands.all(::readOnly)) Kind.ReadOnly else Kind.Changes
    }

    /** Commands that only read without changing (no matter how you write parameters, nothing will be written). */
    private val READERS = setOf(
        "ls", "cat", "head", "tail", "wc", "stat", "du", "df", "grep", "egrep", "fgrep", "id", "whoami", "uname", "getprop",
        "ps", "pwd", "echo", "printf", "file", "md5sum", "sha1sum", "sha256sum", "sha512sum", "readlink", "realpath",
        "basename", "dirname", "test", "[", "true", "false", "which", "uptime", "free", "cut", "tr", "strings",
        "od", "hexdump", "cmp", "diff", "base64", "getenforce", "lsof", "netstat", "nproc", "printenv", "cd",
        "sleep", "lsattr", "nl", "column", "comm", "expr", "seq", "rev", "fold", "tac",
    )

    /** subcommands in dumpsys that change state (e.g., `dumpsys battery set`). */
    private val DUMPSYS_WRITES = setOf("set", "reset", "unplug", "force-idle", "unforce", "enable", "disable", "step", "whitelist", "tempwhitelist", "put", "delete", "clear")

    /** Read-only subcommands in `pm`, [`cmd package`. */
    private val PM_READ = setOf(
        "list", "path", "dump", "resolve-activity", "query-activities", "query-services", "query-receivers",
        "get-install-location", "get-max-users", "get-max-running-users", "has-feature", "get-app-links", "get-privapp-permissions",
    )

    /** Read-only PRAGMA in sqlite3 (without = reading). */
    private val PRAGMA_READ = setOf(
        "table_info", "table_xinfo", "table_list", "index_list", "index_info", "index_xinfo", "foreign_key_list", "database_list",
        "user_version", "schema_version", "application_id", "page_count", "page_size", "integrity_check", "quick_check",
        "compile_options", "encoding", "journal_mode", "function_list", "collation_list", "freelist_count",
    )

    /** sqlite3's point command is read-only. */
    private val SQLITE_DOT_READ = setOf(".tables", ".schema", ".indexes", ".indices", ".headers", ".mode", ".dump", ".databases", ".fullschema", ".show", ".width", ".nullvalue", ".separator")

    private val SQLITE_FLAGS = setOf(
        "-header", "-noheader", "-csv", "-json", "-line", "-list", "-column", "-html", "-box", "-table", "-markdown", "-readonly",
        "-batch", "-bail", "-echo", "-quote", "-tabs", "-ascii",
    )
    private val SQLITE_OPTS_WITH_VALUE = setOf("-separator", "-newline", "-nullvalue")

    private fun readOnly(words: List<String>): Boolean {
        val assignments = words.takeWhile(ASSIGNMENT::matches)
        // Variables like PATH, LD_PRELOAD, and others can alter the program that actually runs. Only common language settings are allowed.
        if (assignments.any { it.substringBefore('=') !in LOCALE_ASSIGNMENTS }) return false
        val rest = words.drop(assignments.size)
        if (rest.isEmpty()) return true
        var name = rest[0]
        var args = rest.drop(1)
        // The command name is a variable with quotation marks: hard to see
        if ('$' in name) return false
        name = name.removePrefix("$SYSTEM_COMMAND_PATH/")
        if ('/' in name) return false
        if ((name == "toybox" || name == "busybox") && args.isNotEmpty()) {
            name = args[0]
            args = args.drop(1)
        }
        return when (name) {
            in READERS -> true
            "dumpsys" -> args.none { it in DUMPSYS_WRITES }
            // date -s to change the time; sort -o writes files; The second file in uniq is output
            "date" -> args.none { it.startsWith("-s") || it.startsWith("--set") }
            "sort" -> args.none { (it.startsWith("-") && !it.startsWith("--") && 'o' in it) || it.startsWith("--output") }
            "uniq" -> args.count { !it.startsWith("-") } <= 1
            "find" -> args.none { it in FIND_WRITES }
            // The sed script can write files and execute subcommands, and -f will read another script; Don't make incomplete guesses about the facts; always go for confirmation
            "logcat" -> logcatReadOnly(args)
            "dmesg" -> args.none { it in DMESG_WRITES }
            "mount" -> args.isEmpty()
            "env" -> args.isEmpty()
            "pm" -> args.firstOrNull() in PM_READ
            "cmd" -> args.firstOrNull() == "package" && args.getOrNull(1) in PM_READ
            "settings" -> args.dropWhile { it.startsWith("--") || it.all(Char::isDigit) }.firstOrNull().let { it == "get" || it == "list" }
            "sqlite3" -> sqliteReadOnly(args)
            else -> false
        }
    }

    private val ASSIGNMENT = Regex("[A-Za-z_][A-Za-z0-9_]*=.*")
    private val LOCALE_ASSIGNMENTS = setOf("LANG", "LC_ALL")
    private val FIND_WRITES = setOf("-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fprint0", "-fprintf", "-fls")
    private val LOGCAT_READ_FLAGS = setOf("-d", "-D", "-h", "-L", "-g", "-S", "-p", "-s", "-B", "--help", "--last", "--statistics")
    private val LOGCAT_READ_LONG_VALUES = setOf("--buffer", "--format", "--max-count", "--pid", "--regex", "--tail", "--uid")
    private val LOGCAT_READ_VALUES = LOGCAT_READ_LONG_VALUES + setOf("-b", "-e", "-m", "-t", "-T", "-v")
    private val LOGCAT_FILTER = Regex("[A-Za-z0-9_.][A-Za-z0-9_.:-]*")
    private val DMESG_WRITES = setOf("-c", "-C", "-n", "--clear", "--console-level", "--read-clear")

    /** Short options can be combined, and parameters can be closely followed by options. Only read-only written forms are accepted; other forms are accepted. */
    private fun logcatReadOnly(args: List<String>): Boolean {
        var i = 0
        while (i < args.size) {
            val arg = args[i++]
            when {
                arg == "--" -> return true // After that comes the filter expression; getopt no longer parses the options.
                arg in LOGCAT_READ_FLAGS || LOGCAT_FILTER.matches(arg) -> Unit
                arg in LOGCAT_READ_VALUES -> {
                    val value = args.getOrNull(i++) ?: return false
                    // When parameter expansions into multiple words, additional words may become new options.
                    if (value.isEmpty() || value.any { it in "*?[{" }) return false
                }
                '=' in arg && arg.substringBefore('=') in LOGCAT_READ_LONG_VALUES -> {
                    if (arg.substringAfter('=').any { it in "*?[{" }) return false
                }
                else -> return false
            }
        }
        return true
    }

    /** sqlite3 [Options] Library file SQL...: Every SQL statement is read-only. If you don't provide SQL (it reads from standard input), and unfamiliar options are all considered modified. */
    private fun sqliteReadOnly(args: List<String>): Boolean {
        val sql = mutableListOf<String>()
        var db: String? = null
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                db == null && a in SQLITE_FLAGS -> Unit
                db == null && a in SQLITE_OPTS_WITH_VALUE -> i++
                db == null && a == "-cmd" -> { sql += args.getOrNull(i + 1) ?: return false; i++ }
                db == null && a.startsWith("-") -> return false
                db == null -> db = a
                else -> sql += a
            }
            i++
        }
        if (db == null || sql.isEmpty()) return false
        val statements = sql.flatMap { it.split(';') }.map { it.trim() }.filter { it.isNotEmpty() }
        return statements.isNotEmpty() && statements.all(::sqlReadOnly)
    }

    private fun sqlReadOnly(s: String): Boolean {
        val lower = s.lowercase()
        if (lower.startsWith(".")) return lower.split(Regex("\\s+")).first() in SQLITE_DOT_READ
        val first = lower.split(Regex("[\\s(]+")).first()
        return when (first) {
            "select", "explain" -> WRITE_SQL.none { Regex("\\b$it\\b").containsMatchIn(lower) }
            "pragma" -> '=' !in lower && lower.removePrefix("pragma").trim().substringBefore('(').trim().substringAfter('.') in PRAGMA_READ
            else -> false
        }
    }

    /** Words mixed in with SELECT can also be modified (hidden in clauses like writing statements and loading extensions). */
    private val WRITE_SQL = listOf("insert", "update", "delete", "replace", "drop", "create", "alter", "attach", "detach", "vacuum", "reindex", "load_extension", "writefile", "edit")

    /**
     * Cut the command into simple segments according to the sh-style (each paragraph is the word without quotes). Returns null when encountering unclear spelling (assuming it will be changed):
     * Command replacement, process replacement, here-doc, read/write open, write to redirects outside /dev/null, no closing quotes.
     */
    private fun split(command: String): List<List<String>>? {
        val commands = mutableListOf<List<String>>()
        var words = mutableListOf<String>()
        val word = StringBuilder()
        var inWord = false
        var single = false
        var double = false
        var i = 0
        fun endWord() {
            if (inWord) words += word.toString()
            word.clear()
            inWord = false
        }
        fun endCommand() {
            endWord()
            if (words.isNotEmpty()) commands += words
            words = mutableListOf()
        }
        while (i < command.length) {
            val c = command[i]
            val next = command.getOrNull(i + 1)
            when {
                single -> if (c == '\'') single = false else word.append(c)
                c == '\\' && next != null -> { word.append(next); inWord = true; i++ }
                c == '`' -> return null
                // Any unescaped $ that is not in single quotes is left unfolded in the root shell; static classifications do not see the expanded parameters
                c == '$' -> return null
                double -> when (c) {
                    '"' -> double = false
                    else -> word.append(c)
                }
                c == '\'' -> { single = true; inWord = true }
                c == '"' -> { double = true; inWord = true }
                c == '>' || (c == '&' && next == '>') -> {
                    // The number immediately following the preceding one is the file descriptor (2>...)
                    if (inWord && word.all(Char::isDigit)) { word.clear(); inWord = false } else endWord()
                    i += if (c == '&') 2 else 1
                    if (command.getOrNull(i) == '>' || command.getOrNull(i) == '|') i++
                    // >&2 and >&- are descriptors that copy and close, without writing files
                    if (command.getOrNull(i) == '&') {
                        i++
                        val fd = command.drop(i).takeWhile { it.isDigit() || it == '-' }
                        if (fd.isEmpty()) return null
                        i += fd.length
                        continue
                    }
                    while (command.getOrNull(i)?.isWhitespace() == true) i++
                    val target = command.drop(i).takeWhile { !it.isWhitespace() && it !in ";&|()<>" }
                    if (target != "/dev/null") return null
                    i += target.length
                    continue
                }
                c == '<' -> {
                    if (inWord && word.all(Char::isDigit)) { word.clear(); inWord = false } else endWord()
                    // here-doc, read/write open, process replacement
                    if (next == '<' || next == '>' || next == '(') return null
                    i++
                    while (command.getOrNull(i)?.isWhitespace() == true) i++
                    val target = command.drop(i).takeWhile { !it.isWhitespace() && it !in ";&|()<>" }
                    if (target.isEmpty() || '$' in target) return null
                    i += target.length
                    continue
                }
                c in ";&|\n()" -> endCommand()
                c.isWhitespace() -> endWord()
                else -> { word.append(c); inWord = true }
            }
            i++
        }
        if (single || double) return null
        endCommand()
        // { and } just enclose a few entries
        return commands.map { w -> w.filter { it != "{" && it != "}" } }.filter { it.isNotEmpty() }
    }
}
