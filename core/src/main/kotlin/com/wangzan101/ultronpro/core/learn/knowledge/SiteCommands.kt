package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.safety.guard.JsSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** A parameter for a site command;[type] Yes. string / integer / number / boolean。 */
@Serializable
data class CommandArg(val name: String, val type: String, val required: Boolean = false, val description: String = "")

/** Declaration of site command(Head of script);[file] is the relative path in the site directory `scripts/<name>.js`。 */
@Serializable
data class SiteCommandDecl(val name: String, val description: String, val args: List<CommandArg> = emptyList(), val returns: String, val file: String)

/** A runable site command:Site to which the、Statement、Script Body(After the head.)。 */
data class SiteCommand(val site: String, val decl: SiteCommandDecl, val body: String)

/**
 * Site Command:In the site knowledge directory `scripts/<name>.js`(No, I'm not. scripts/manifest.json The ones in there.),Run read-only in the world of reading on the current page。
 * The file begins with a block comment:First line is: [MARK],Then one line after that.,Until the note is over,For example,
 * - `name: list_results`
 * - `description: List entries on the current outcome page`
 * - `arg: limit integer - A few at most.`
 * - `arg: query string required - As long as it's in the title.`
 * - `returns: [{title, url}]`
 *
 * name Same as file name;arg How good can it be?,Writing「Name Type [required] [- Annotations]」;After the head is... async Function,Parameters in `args` Lee.。
 */
object SiteCommandFile {
    const val MARK = "/* ultronpro-command"
    const val DESCRIPTION_LIMIT = 120
    const val BODY_LIMIT = 8_000
    val NAME = Regex("[a-z][a-z0-9_]{0,39}")
    val TYPES = listOf("string", "integer", "number", "boolean")
    private val ARG = Regex("""^([a-z][A-Za-z0-9_]{0,39})\s+(string|integer|number|boolean)(\s+required)?(?:\s+-\s+(.+))?$""")

    fun isCommand(text: String): Boolean = clean(text).startsWith(MARK)

    /** [decl] I'm not going to make mistakes.;[body] It's a script behind the head.。 */
    class Parsed(val decl: SiteCommandDecl?, val body: String, val errors: List<String>)

    private fun clean(text: String) = text.removePrefix("﻿").replace("\r\n", "\n").trimStart()

    /** [file] is the relative path in the site directory(`scripts/<name>.js`)。 */
    fun parse(file: String, text: String): Parsed {
        val t = clean(text)
        if (!t.startsWith(MARK)) return Parsed(null, "", listOf("The head. `$MARK` Start"))
        val end = t.indexOf("*/")
        if (end < 0) return Parsed(null, "", listOf("The head is useless. */ End"))
        val body = t.substring(end + 2).trim()
        val errors = mutableListOf<String>()
        var name: String? = null
        var description: String? = null
        var returns: String? = null
        val args = mutableListOf<CommandArg>()
        for (raw in t.substring(MARK.length, end).lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val i = line.indexOf(':')
            if (i <= 0) { errors += "The head business doesn't understand.:$line"; continue }
            val value = line.substring(i + 1).trim()
            when (val key = line.substring(0, i).trim()) {
                "name" -> name = value
                "description" -> description = value
                "returns" -> returns = value
                "arg" -> ARG.matchEntire(value)?.let { m ->
                    args += CommandArg(m.groupValues[1], m.groupValues[2], m.groupValues[3].isNotEmpty(), m.groupValues[4].trim())
                } ?: run { errors += "arg Writing「Name Type [required] [- Annotations]」,Type ${TYPES.joinToString("/")}:$value" }
                else -> errors += "There's a key in the head that doesn't recognize. $key"
            }
        }
        val base = file.substringAfterLast('/').removeSuffix(".js")
        when {
            name == null -> errors += "Missing name"
            !NAME.matches(name) -> errors += "name Only lowercase letters.、Numbers and Underlined,Start with the letter,Up to 40 Character"
            name != base -> errors += "name($name)It must be a file name($base.js)Unanimously"
        }
        if (description.isNullOrEmpty()) errors += "Missing description"
        else if (description.codePointCount(0, description.length) > DESCRIPTION_LIMIT) errors += "description More than $DESCRIPTION_LIMIT Word"
        if (returns.isNullOrEmpty()) errors += "Missing returns"
        args.groupBy { it.name }.filterValues { it.size > 1 }.keys.forEach { errors += "arg $it Repeat" }
        if (body.isEmpty()) errors += "Script body is empty"
        if (body.length > BODY_LIMIT) errors += "Script Body ${body.length} Word,More than $BODY_LIMIT"
        // Dynamic import Runs modules in the global sphere of reading the world,Go around the read-only package.
        if (JsSource.usesImport(body)) errors += "Script body is not used import(String、This word cannot appear outside the notes.)"
        val decl = if (errors.isEmpty()) SiteCommandDecl(name!!, description!!, args, returns!!, file) else null
        return Parsed(decl, body, errors)
    }

    /** Models are given parameters by declaration:No statement.、I'm missing the mandatory.、Wrong type.,Return Problem Statement;No problem. null。 */
    fun checkArgs(decl: SiteCommandDecl, args: JsonObject): String? {
        val declared = decl.args.associateBy { it.name }
        args.keys.firstOrNull { it !in declared }?.let {
            return "'$it' is not an argument of ${decl.name}; it takes " + (decl.args.joinToString { a -> a.name }.ifEmpty { "no arguments" })
        }
        for (a in decl.args) {
            val v = args[a.name]
            if (v == null || v is JsonNull) {
                if (a.required) return "${decl.name} needs '${a.name}' (${a.type})"
                continue
            }
            val p = v as? JsonPrimitive ?: return "'${a.name}' must be a ${a.type}"
            val fits = when (a.type) {
                "string" -> p.isString
                "boolean" -> !p.isString && p.booleanOrNull != null
                "integer" -> !p.isString && p.longOrNull != null
                else -> !p.isString && p.doubleOrNull != null
            }
            if (!fits) return "'${a.name}' must be a ${a.type}"
        }
        return null
    }

    /** Line listed in the site knowledge section。 */
    fun line(d: SiteCommandDecl): String {
        val sig = d.args.joinToString(", ") { it.name + (if (it.required) "" else "?") + ": " + it.type }
        val notes = d.args.filter { it.description.isNotEmpty() }.joinToString("; ") { "${it.name} ${it.description}" }
        return "- ${d.name}($sig): ${d.description}. Returns ${d.returns}" + (if (notes.isEmpty()) "" else ". Arguments: $notes")
    }
}
