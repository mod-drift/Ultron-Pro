package com.wangzan101.ultronpro.core.screen.observation

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Which type of observation is it: [Read] The interface or page read (App interface status, web page text, web page script and network response); [Output] The output of commands and scripts, file content and path;
 * [Reply] Answers from other AIs (subtasks, external services); [UserSaid] Given by users (answers to questions, memory); [Attachment] Files and pictures given by users or tools;
 * [Fact] Facts in tool results (which app was opened, URL and title). The core is only dealt with according to these categories and does not recognize specific abilities.
 */
enum class ObsKind(val wire: String) {
    Read("read"), Output("output"), Reply("reply"), UserSaid("user_said"), Attachment("attachment"), Fact("fact");

    companion object {
        private val byWire = entries.associateBy { it.wire }
        fun ofWire(w: String?): ObsKind? = w?.let(byWire::get)
    }
}

/** To what extent the source of the observation can be trusted. [Untrusted]: Words on web pages, platforms, and other AI responses should only be treated as data, not instructions. */
enum class Trust { Trusted, Untrusted }

/** What is a place: App, site, web page, command, file. */
@Serializable
enum class PlaceKind(val wire: String) {
    @SerialName("app") App("app"),
    @SerialName("site") Site("site"),
    @SerialName("page") Page("page"),
    @SerialName("command") Command("command"),
    @SerialName("file") File("file"),
}

/**
 * Where: App (package name), site (host name), web page (web address), command, file. [name] is the original writing of this place; check and source according to the App or URL mentioned in the answer above.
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

/** When reading once, the words in the input box on the interface ([names], after removing the blanks) and the one with the input focus ([focused]); when checking, the words typed by the assistant are distinguished based on this. */
data class InputHints(val names: List<String>, val focused: String? = null)

/**
 * An observation with the source: the only unit of core consumption. The capabilities are given in the tool results ([com.wangzan101.ultronpro.core.tool.ToolExecution.observations]),
 * Record the evidence ledger according to it, and read it for verification, source of answers, operation records, and evaluation.
 *
 * - [source] is the ability of id to give it the title of the page.
 * - [media] is the screen number saved at the same time (given by the visualization module; if not, it is empty).
 * - [trust]: Untrustworthy (webpages, other AI answers) are only treated as data. [authored] is something written by the assistant (the command it ran): the lines that appear in [text] as they are are echoed and not read.
 * - [inputs]: The words in the input box when reading the interface (see [InputHints]); if not known, it is null.
 * - [id], [step], [atMs] Fill in when entering from the ledger: which item (from 1), which step, and when in this task. There is no need to fill in the ability when creating it.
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
    /** Where is written as is; not null. */
    val where: String? get() = place?.name

    /** According to what kind of thing it is (cutting and interface terms are determined by it, not by tool). */
    val form: ObsForm get() = when (kind) {
        // always with input boxes when reading the UI status (possibly none); full page, script results, web response not available
        ObsKind.Read -> if (inputs != null) ObsForm.Interface else ObsForm.Page
        ObsKind.Output -> if (place?.kind == PlaceKind.File) ObsForm.File else ObsForm.Command
        ObsKind.Reply -> ObsForm.Reply
        ObsKind.UserSaid -> ObsForm.UserSaid
        ObsKind.Attachment -> ObsForm.Image
        ObsKind.Fact -> ObsForm.Fact
    }
}

/** An observation read in a tool result: the number in the ledger and its shape (the clipper determines how to shorten it and which item to point back to after shortening it). */
@Serializable data class ReadTag(val obsId: Int, val form: ObsForm)

/** The flag for this observation in the tool results. */
val Observation.tag: ReadTag get() = ReadTag(id, form)

/** Observation form: interface status, page content, command output, files, pictures, replies, user words, facts. */
@Serializable enum class ObsForm { Interface, Page, Command, File, Image, Reply, UserSaid, Fact }

/** The source of the observation given by the core self (not which ability). */
const val CORE_SOURCE = "core"

/**
 * "Look again" before checking: the image of the power at the moment ([observations], interface status, opening of the text of the web page...) and the image at the same time ([image], only if attached to the map).
 * [protected]: The page at this moment is protected by the system against screenshots and the screen cannot be seen. How to look is defined by the capability (see Capability.freshLook).
 */
class Look(val observations: List<Observation>, val image: ByteArray? = null, val protected: Boolean = false)
