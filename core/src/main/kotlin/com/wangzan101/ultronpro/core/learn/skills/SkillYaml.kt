package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import org.snakeyaml.engine.v2.api.Dump
import org.snakeyaml.engine.v2.api.DumpSettings
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.common.FlowStyle

/**
 * The head of other skills SKILL.md: first parse according to the real YAML (block text `>` `|`, nested metadata, multi-line list),
 * The line-by-line resolution of the failure to resolve [FrontMatter] (which is often written with a "finger" in its description) is no longer considered to have a head (as is Claude Code).
 * The values are unified into String / List / Map, which is convenient for fetching by field later.
 */
object SkillYaml {
    data class Parsed(val fields: Map<String, Any?>, val body: String, val hadHeader: Boolean, val lenient: Boolean)

    fun parse(markdown: String): Parsed {
        val text = markdown.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
        if (!text.startsWith("---\n") && text.trimEnd() != "---") return Parsed(emptyMap(), text.trim(), false, false)
        val lines = text.split("\n")
        val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" || lines[it].trimEnd() == "..." }
            ?: return Parsed(emptyMap(), text.trim(), false, false)
        val header = lines.subList(1, end).joinToString("\n").replace("\t", "  ")
        val body = lines.drop(end + 1).joinToString("\n").trim()
        val strict = runCatching {
            Load(LoadSettings.builder().setAllowDuplicateKeys(true).setMaxAliasesForCollections(20).build()).loadFromString(header)
        }.getOrNull()
        if (strict is Map<*, *>) return Parsed(strict.entries.associate { (k, v) -> k.toString() to normalize(v) }, body, true, false)
        if (header.isBlank()) return Parsed(emptyMap(), body, true, false)
        val loose = FrontMatter.parse("---\n$header\n---\n").first
        return if (loose.isNotEmpty()) Parsed(loose, body, true, true) else Parsed(emptyMap(), text.trim(), false, true)
    }

    /** Fields are written back into header (block style, maintain order) + body. */
    fun render(fields: Map<String, Any?>, body: String): String {
        val yaml = Dump(DumpSettings.builder().setDefaultFlowStyle(FlowStyle.BLOCK).setWidth(4096).build()).dumpToString(fields).trimEnd()
        return "---\n$yaml\n---\n\n$body\n"
    }

    private fun normalize(v: Any?): Any? = when (v) {
        null -> null
        is Map<*, *> -> v.entries.associate { (k, x) -> k.toString() to normalize(x) }
        is Iterable<*> -> v.map(::normalize)
        is String -> v
        else -> v.toString()
    }

    /** The field is taken as a piece of text: the list is connected with commas, Map is not counted. */
    fun text(fields: Map<String, Any?>, vararg keys: String): String? = keys.firstNotNullOfOrNull { k ->
        when (val v = fields[k]) {
            is String -> v.trim().takeIf { it.isNotEmpty() }
            is List<*> -> v.filterNotNull().joinToString(", ").takeIf { it.isNotBlank() }
            else -> null
        }
    }

    /** Take the fields into a string: take the list as it is, and separate a piece of text separated by commas or spaces. */
    fun list(fields: Map<String, Any?>, vararg keys: String): List<String> = keys.flatMap { k ->
        when (val v = fields[k]) {
            is List<*> -> v.filterNotNull().map { it.toString().trim() }
            is String -> v.split(Regex(if (',' in v) "\\s*,\\s*" else "\\s+")).map { it.trim() }
            else -> emptyList()
        }
    }.filter { it.isNotEmpty() }.distinct()

    fun flag(fields: Map<String, Any?>, key: String): Boolean? = when (val v = fields[key]) {
        is String -> v.trim().lowercase().let { if (it == "true" || it == "yes") true else if (it == "false" || it == "no") false else null }
        else -> null
    }

    @Suppress("UNCHECKED_CAST")
    fun map(fields: Map<String, Any?>, key: String): Map<String, Any?> = fields[key] as? Map<String, Any?> ?: emptyMap()
}
