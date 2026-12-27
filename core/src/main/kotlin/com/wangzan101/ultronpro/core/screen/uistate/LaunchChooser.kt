package com.wangzan101.ultronpro.core.screen.uistate

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The system lists the item when asking "Which one to open?" [clone]: Is it the one in another user (alternate account, job profile); It cannot be seen as null. */
data class ChoiceOption(val label: String, val clone: Boolean?)

/** After opening the app, the system pops up "Which one to open": [packageName] is the package where the window is asked, [options] is the option to mention this app. */
data class LaunchChoice(val packageName: String, val options: List<ChoiceOption>) {
    fun toJson(): JsonObject = buildJsonObject {
        put("package", packageName)
        put("options", buildJsonArray {
            for (o in options) add(buildJsonObject { put("label", o.label); o.clone?.let { put("clone", it) } })
        })
    }
}

/**
 * Identify "Which one to open": After opening the app, the top window switches to another system package, and the options in the window mention the app's name.
 * When the same app is installed in two user sets (alternate accounts, work profiles), some systems first ask which one to use; If you don't recognize it, it's considered unopened, and the model will reopen again and again, being asked again and again.
 */
object LaunchChooser {
    /**
     * The window element mentions the clickable option for the App name [appLabel]; None of them are null (not asking which one to open). Only the ones I approve of:
     * Permission boxes and similar descriptions also mention the app name, but their buttons do not include the app name.
     * [profiles] is the name of the other users on this phone: the option with it is the other, and the name exactly matches the app's name as the original one.
     */
    fun options(appLabel: String, elements: List<UiElement>, profiles: List<String>): List<ChoiceOption>? {
        val label = key(appLabel)
        val picked = optionIndices(appLabel, elements)?.map { elements[it] } ?: return null
        val others = profiles.map(::key).filter { it.isNotEmpty() }
        val counts = picked.groupingBy { key(it.name) }.eachCount()
        return picked.map { e ->
            val name = key(e.name)
            val clone = when {
                others.any { name.contains(it) } -> true
                // The two items have identical names (distinguished only by corner marks): just by looking at the characters, you can't tell which is the original
                counts.getValue(name) > 1 -> null
                name == label -> false
                else -> null
            }
            ChoiceOption(e.name.replace('\n', ' ').trim(), clone)
        }
    }

    /** [options] The indices of the selected options in [elements] (in the same order); Not asking which one to open as null. Use when clicking options. */
    fun optionIndices(appLabel: String, elements: List<UiElement>): List<Int>? {
        val label = key(appLabel)
        if (label.isEmpty()) return null
        return elements.indices.filter { elements[it].let { e -> e.clickable && e.name.isNotBlank() && key(e.name).contains(label) } }.ifEmpty { null }
    }

    private fun key(s: String) = s.filterNot(Char::isWhitespace).lowercase()
}

/** A user on this phone (a line of `pm list users`): [id] username, [name] name (such as alternate accounts, work profiles), [running] is running. */
data class UserProfile(val id: Int, val name: String, val running: Boolean)

/** Read the output of `pm list users`, [`pm list packages`. */
object AppProfiles {
    private val USER = Regex("""UserInfo\{(\d+):(.*):[0-9a-fA-F]+\}(\s+running)?""")
    private val PACKAGE = Regex("""^package:([A-Za-z0-9_.]+)\s*$""")

    fun parseUsers(output: String): List<UserProfile> = output.lineSequence().mapNotNull { line ->
        val m = USER.find(line) ?: return@mapNotNull null
        UserProfile(m.groupValues[1].toInt(), m.groupValues[2].trim(), m.groupValues[3].isNotEmpty())
    }.toList()

    fun parsePackages(output: String): Set<String> =
        output.lineSequence().mapNotNull { PACKAGE.find(it.trim())?.groupValues?.get(1) }.toSet()

    /** Each package is also included in which other user packages: [others] is the package that user → that user has installed. */
    fun alsoIn(others: Map<UserProfile, Set<String>>): Map<String, List<String>> {
        val out = linkedMapOf<String, MutableList<String>>()
        for ((user, packages) in others) for (p in packages) out.getOrPut(p) { mutableListOf() } += user.name.ifEmpty { "user ${user.id}" }
        return out
    }
}
