package com.wangzan101.ultronpro.core.screen.observation

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What type of observation is a [Read] The interface or page read (the app's interface state, webpage body, webpage script, and network response); [Output] Output of commands and scripts, file contents and paths;
 * [Reply] Other AI responses (subtasks, external services); [UserSaid] Provided by the user (answers to questions, memory); [Attachment] Files and images provided by users or tools;
 * [Fact] The facts in the tool results (which app, URL, and title are opened). The core is handled only according to these categories, without recognizing specific abilities.
 */
enum class ObsKind(val wire: String) {
    Read("read"), Output("output"), Reply("reply"), UserSaid("user_said"), Attachment("attachment"), Fact("fact");

    companion object {
        private val byWire = entries.associateBy { it.wire }
        fun ofWire(w: String?): ObsKind? = w?.let(byWire::get)
    }
}

/** How credible are the sources of the observations? [Untrusted]: Words on web pages, channels, or other AI answers, treated only as data, not as commands. */
enum class Trust { Trusted, Untrusted }

/** What is a place: Apps, sites, web pages, commands, files. */
@Serializable
enum class PlaceKind(val wire: String) {
    @SerialName("app") App("app"),
    @SerialName("site") Site("site"),
    @SerialName("page") Page("page"),
    @SerialName("command") Command("command"),
    @SerialName("file") File("file"),
}

/**
 * Where: App (package name), Site (hostname), Webpage (URL), command, file. [name] is the original form of this place; Verify and source according to the app or website mentioned in the previous answer.
 */
@Serializable
data class Place(val kind: PlaceKind, val name: String) {
    companion object {
        fun app(pkg: String) = Place(PlaceKind.App, pkg)
        fun site(host: String) = Place(PlaceKind.Site, host)
        fun page(url: String) = Place(PlaceKind.Page, url)
        fun command(label: String) = Place(PlaceKind.Command, label)
        fun file(label: String) = Place(PlaceKind.File, label)
    }
}

/** When reading at once, the input box on the interface shows the character ([names], the ratio after removing the space) and the one with the input focus ([[focused]); When verifying, use this to distinguish the characters the assistant typed by themselves. */
data class InputHints(val names: List<String>, val focused: String? = null)

/**
 * An observation from the source: the sole unit of core consumption. Abilities are given in the tool results ([com.wangzan101.ultronpro.core.tool.ToolExecution.observations]),
 * The evidence ledger is recorded accordingly; verification, answer sources, operation records, and evaluations are all read by it.
 *
 * - [source] is the ID (phone, web, sandbox...... that gives its capability; the core's own is called core); [place] Where is it read; [title] is the title of that page itself.
 * - [media] is the number of the image saved at the same time (provided by the visualization module; None is empty).
 * - [trust]: Untrustworthy (web pages, other AI responses) are treated as data. [[authored] is something the assistant wrote itself (run commands): lines that appear as is in [text] are echoed and not counted as read.
 * - [inputs]: Characters entered in the input box when reading the interface (see [InputHints]); Not sure if it is null.
 * - [id], [[step], [[atMs] When entering from the ledger: which item in this task (starting from 1), which step, when. No need to fill in when creating abilities.
 */
data class Observation(
    val kind: ObsKind,
    val text: String,
    val source: String? = null,
    val place: Place? = null,
    val title: String? = null,
    val media: List<Int> = emptyList(),
    val trust: Trust = Trust.Trusted,
    val authored: String? = null,
    val inputs: InputHints? = null,
    val step: Int = 0,
    val atMs: Long = 0,
    val id: Int = 0,
) {
    /** The original form of where; Not null. */
    val where: String? get() = place?.name

    /** Divided by what kind of thing it is (cropping and interface descriptions are determined by it, not by tool). */
    val form: ObsForm get() = when (kind) {
        // When reading interface states, there are always input boxes (possibly none at all); No reading when reading full pages, script results, or network responses
        ObsKind.Read -> if (inputs != null) ObsForm.Interface else ObsForm.Page
        ObsKind.Output -> if (place?.kind == PlaceKind.File) ObsForm.File else ObsForm.Command
        ObsKind.Reply -> ObsForm.Reply
        ObsKind.UserSaid -> ObsForm.UserSaid
        ObsKind.Attachment -> ObsForm.Image
        ObsKind.Fact -> ObsForm.Fact
    }
}

/** An observation I read in a tool result: the number in the ledger and its shape (cropping determines how to shorten and which line to point back after shortening). */
@Serializable data class ReadTag(val obsId: Int, val form: ObsForm)

/** This observation is marked in the tool's results. */
val Observation.tag: ReadTag get() = ReadTag(id, form)

/** Observation forms: interface state, page content, command output, files, images, replies, user statements, facts. */
@Serializable enum class ObsForm { Interface, Page, Command, File, Image, Reply, UserSaid, Fact }

/** The core is the source of observations given by oneself (not any ability). */
const val CORE_SOURCE = "core"

/**
 * Before verification, "take another look": the current state of the ability ([observations], interface status, beginning of webpage text......) and the same moment as the scene ([image], only available when attached to the image).
 * [protected]: The current page is protected by system screenshot protection and cannot be viewed. How to view it by capability definition (see Capability.freshLook).
 */
class Look(val observations: List<Observation>, val image: ByteArray? = null, val protected: Boolean = false)
