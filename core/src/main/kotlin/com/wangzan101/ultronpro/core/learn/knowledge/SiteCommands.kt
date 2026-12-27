package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.safety.guard.JsSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** A parameter of the site command; [type] is string / integer / number / boolean. */
@Serializable
data class CommandArg(val name: String, val type: String, val required: Boolean = false, val description: String = "")

/** Declaration of site command (script header); [file] is the relative path `scripts/<name>.js` in the site directory. */
@Serializable
data class SiteCommandDecl(val name: String, val description: String, val args: List<CommandArg> = emptyList(), val returns: String, val file: String)

/** A runnable site command: affiliated site, declaration, script body (after header). */
data class SiteCommand(val site: String, val decl: SiteCommandDecl, val body: String)

/**
 * Site commands: `scripts/<name>.js` in the site knowledge directory (not in scripts/manifest.json) run read-only in the current page's reading world.
 * The file begins with a block comment: the first line is [MARK], followed by a single entry line until the end of the comment, for example
 * - `name: list_results`
 * - 'description: List entries on the current results page'
 * - 'arg: limit integer - maximum number of lines'
 * - 'arg: query string required - as long as this text is in the title'
 * - `returns: [{title, url}]`
 *
 * name is the same as the file name; arg can have multiple lines, written as "Name Type [required] [- Description]"; After the header is the async function body, with parameters in `args`.
 */
object SiteCommandFile {
    const val MARK = "/* ultronpro-command"
    const val DESCRIPTION_LIMIT = 120
    const val BODY_LIMIT = 8_000
    val NAME = Regex("[a-z][a-z0-9_]{0,39}")
    val TYPES = listOf("string", "integer", "number", "boolean")
    private val ARG = Regex("""^([a-z][A-Za-z0-9_]{0,39})\s+(string|integer|number|boolean)(\s+required)?(?:\s+-\s+(.+))?$""")

    fun isCommand(text: String): Boolean = clean(text).startsWith(MARK)

    /** [decl] Only when there are no errors; [body] is the script after the head. */
    class Parsed(val decl: SiteCommandDecl?, val body: String, val errors: List<String>)

    private fun clean(text: String) = text.removePrefix("﻿").replace("\r\n", "\n").trimStart()

    /** [file] is the relative path in the site directory (`scripts/<name>.js`). */
    fun parse(file: String, text: String): Parsed {
        val t = clean(text)
        if (!t.startsWith(MARK)) return Parsed(null, "", listOf("The head should start with `[[[0]]]`."))
        val end = t.indexOf("*/")
        if (end < 0) return Parsed(null, "", listOf("Head does not use */ to end"))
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
            if (i <= 0) { errors += "I don't understand the line at the head: $line"; continue }
            val value = line.substring(i + 1).trim()
            when (val key = line.substring(0, i).trim()) {
                "name" -> name = value
                "description" -> description = value
                "returns" -> returns = value
                "arg" -> ARG.matchEntire(value)?.let { m ->
                    args += CommandArg(m.groupValues[1], m.groupValues[2], m.groupValues[3].isNotEmpty(), m.groupValues[4].trim())
                } ?: run { errors += "arg is written as \"Name Type [required] [- Description]\", with type ${TYPES.joinToString("/")}:[$value" }
                else -> errors += "Unrecognized key on the head $key"
            }
        }
        val base = file.substringAfterLast('/').removeSuffix(".js")
        when {
            name == null -> errors += "Name missing"
            !NAME.matches(name) -> errors += "name can only be lowercase letters, numbers, and underscores, starting with a letter and up to 40 characters"
            name != base -> errors += "name($name) must match the filename ([$base.js)."
        }
        if (description.isNullOrEmpty()) errors += "Description missing"
        else if (description.codePointCount(0, description.length) > DESCRIPTION_LIMIT) errors += "Description exceeds $DESCRIPTION_LIMIT characters"
        if (returns.isNullOrEmpty()) errors += "Returns are missing"
        args.groupBy { it.name }.filterValues { it.size > 1 }.keys.forEach { errors += "arg $it repeats" }
        if (body.isEmpty()) errors += "Script body is empty"
        if (body.length > BODY_LIMIT) errors += "Script body ${body.length} words, exceeding $BODY_LIMIT"
        // Dynamic import runs modules within the global scope of the read world, bypassing read-only wrapping
        if (JsSource.usesImport(body)) errors += "The script body cannot use import (this word cannot appear outside of strings or comments)."
        val decl = if (errors.isEmpty()) SiteCommandDecl(name!!, description!!, args, returns!!, file) else null
        return Parsed(decl, body, errors)
    }

    /** Parameters given by the model are searched by declaration: if not declared, missing required fields, or the wrong type, return a problem description; No problem is null. */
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

    /** A row listed in the site knowledge block. */
    fun line(d: SiteCommandDecl): String {
        val sig = d.args.joinToString(", ") { it.name + (if (it.required) "" else "?") + ": " + it.type }
        val notes = d.args.filter { it.description.isNotEmpty() }.joinToString("; ") { "${it.name} ${it.description}" }
        return "- ${d.name}($sig): ${d.description}. Returns ${d.returns}" + (if (notes.isEmpty()) "" else ". Arguments: $notes")
    }
}
