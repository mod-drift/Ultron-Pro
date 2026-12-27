package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.model.wholeEnd
import com.wangzan101.ultronpro.core.screen.uistate.ScreenCheck
import com.wangzan101.ultronpro.core.screen.uistate.ScreenDiagnosis
import com.wangzan101.ultronpro.core.screen.uistate.ScreenFacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.LocalDate
import java.time.LocalTime

/**
 * What is needed for a single web_read_page: [url] reads the current tag for null, which is read in the temporary background tag; [unfold] When true, the stored list blocks are also given in full
 * (The offset of a segment counts as the same unfold).
 */
data class PageRead(
    val maxChars: Int,
    val offset: Int,
    val unfold: Boolean = false,
    val url: String? = null,
    /** Scroll once before reading to trigger lazy loading, waiting for the main text to stabilize; False during verification and forensic collection, read-only without moving the page. */
    val lazy: Boolean = true,
)

/** The main text read in segments: [text] is this paragraph, [nextOffset] is the starting point of the next paragraph, and after reading, it is null. */
data class PageSegment(val text: String, val nextOffset: Int?) {
    /** There are more words after this passage. */
    val truncated: Boolean get() = nextOffset != null
}

/**
 * The paragraph you want this time in the main text of the entire page: starting from [PageRead.offset] and up to [PageRead.maxChars] UTF-16 units.
 * When the cut point falls between a pair of proxies, it moves back one space, leaving the entire emoji for the next paragraph—otherwise, this segment ends with half a character and the next starts from the other half, and both paragraphs are garbled.
 * and nextOffset is right in the middle; no segment can read the complete one.
 */
fun PageRead.segment(text: String): PageSegment {
    val start = offset.coerceIn(0, text.length)
    val end = text.wholeEnd(start, maxChars)
    return PageSegment(text.substring(start, end), end.takeIf { it < text.length })
}

/** How does this page read: Is the main text sufficient? Should I log in first? If it was rejected? Is the content mainly in the images? [wire] is the way to write for the model. */
enum class ReadVerdict(val wire: String) {
    OK("ok"), THIN("thin"), NEEDS_SIGN_IN("needs_sign_in"), REFUSED("refused"), IMAGE_TEXT("image_text"),
}

/**
 * Reading quality signal: [chars] is the total number of characters on the entire page (according to this folding method), [textDensity] is the proportion of non-link text in the main text,
 * [cause] is a brief explanation of the basis for determination; [published]/[[updated] is the time declared by the page itself; [dialogs] is the number of open dialog boxes (placed at the very beginning of the main text),
 * [folded] is the number of list blocks that are collapsed into a single row.
 */
data class ReadQuality(
    val chars: Int,
    val textDensity: Double,
    val verdict: ReadVerdict,
    val cause: String?,
    val published: String? = null,
    val updated: String? = null,
    val dialogs: Int = 0,
    val folded: Int = 0,
)

/**
 * The full-page read result of the page script (page.js's digest) is here: decide which list blocks to fold, spell the main text, determine quality, and pick out the time for declarations.
 * Page scripts are collected only by structure (landmark roles, link proportion, repeated substructures, image locations), and judgments are all here, not by website.
 * The threshold for selecting candidate blocks in page scripts is also provided from here ([scriptOptions]), with only one copy on each side.
 */
object PageDigest {
    /** The main text is shorter than it is considered thin. */
    const val THIN_CHARS = 200
    /** Candidate block: at least this many links, with the link text accounting for at least this much (page scripts select candidates based on them, further detailed analysis here). */
    const val CANDIDATE_MIN_LINKS = 5
    const val CANDIDATE_LINK_SHARE = 0.5
    /** The proportion of link text in a block of text up to this point is a list of links (recommendations, table of contents). */
    const val LINK_LIST_SHARE = 0.7
    /** When child elements repeat the same structure (card list), the link proportion is sufficient here. */
    const val REPEATED_LINK_SHARE = 0.5
    const val MIN_REPEAT = 5
    /** Landmark blocks (navigation, footer, sidebar) take up at least this many links before being removed; Sidebars and footers dominated by text. */
    const val LANDMARK_LINK_SHARE = 0.3
    /** A list block occupies a proportion of text other than landmarks; it is the main text itself (table of contents page, search results page) and does not collapse. */
    const val DOMINANT_SHARE = 0.4
    /** After putting it away, at least this much text should be left behind; If it's not enough, start from the largest piece. */
    const val MIN_LEFT_SHARE = 0.1
    /** The proportion of images and canvas covering the beginning of the page ends here, and the text is few, which is image_text. */
    const val PICTURE_SHARE = 0.5
    const val PICTURE_MAX_CHARS = THIN_CHARS * 4
    /** Images smaller than this side length (CSS pixels) do not count: icons, avatars, and separators. */
    const val MIN_PICTURE_PX = 48
    /** The proportion of the text in the login box (the part where the password box is located) occupies the entire page. This page is the login page. */
    const val SIGN_IN_BOX_SHARE = 0.5
    private const val COVER_GRID = 64
    private const val PREVIEW_ITEMS = 6
    private const val PREVIEW_CHARS = 120
    private val LANDMARKS = setOf("navigation", "footer", "complementary")

    /** If these words appear in the login box, title, or dialog box, and there is a password box, it means you need to log in first. Remove spaces and case insensitivity during comparison. */
    private val SIGN_IN_WORDS = listOf("Log in", "Log in", "Landing", "signin", "login", "logon", "Account", "Account", "Password", "password")

    /** Parameters of the page script digest (candidate block threshold). */
    val scriptOptions: String get() = """{"minLinks":$CANDIDATE_MIN_LINKS,"linkShare":$CANDIDATE_LINK_SHARE}"""

    /** A link: [group] is the list block it is located in (-1 if not in the block). */
    data class Link(val text: String, val url: String, val group: Int)

    /** A section of the main text: a line of text, or a collapseable list block. */
    sealed interface Part {
        data class Line(val text: String) : Part
        /**
         * [kind] is navigation/footer/complementary (by landmark) or links (a list recognized by link proportion); [lines] is the text inside the block,
         * [chars]/[[linkChars] is the total number of characters and link text in the block, [repeat] is the number of child elements of the same structure, and [links] is the number of links in the block.
         */
        data class Group(
            val kind: String, val label: String, val lines: List<String>,
            val chars: Int, val linkChars: Int, val repeat: Int, val links: Int,
        ) : Part {
            val landmark: Boolean get() = kind in LANDMARKS
            val linkShare: Double get() = if (chars > 0) linkChars.toDouble() / chars else 0.0
        }
    }

    /** The position of a diagram on the page (document coordinates, CSS pixels). */
    data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

    /** Page signs used for determination (all from page scripts). */
    data class Signals(
        val passwordFields: Int = 0,
        /** The login box (the largest part excluding the main text above the password box, stops when encountering forms or dialog boxes) accounts for the proportion of your text on the entire page. */
        val signInBoxShare: Double = 0.0,
        /** Where to find the login word: the login box text, page title, and the beginning of the dialog box. */
        val signInText: List<String> = emptyList(),
        /** Text in prominent places (title, h1–h3, beginning of the dialog box) is used for interception determination. */
        val prominent: List<String> = emptyList(),
        /** The area at the beginning of the page (width, height) and the images, canvas, and videos inside. */
        val regionW: Int = 0,
        val regionH: Int = 0,
        val pictures: List<Box> = emptyList(),
        val frames: List<String> = emptyList(),
        val textChars: Int = 0,
        val linkChars: Int = 0,
        /** Time declared on the page: (source, original value), sources such as ld:datePublished, meta:article:published_time, itemprop:dateModified, time. */
        val dates: List<Pair<String, String>> = emptyList(),
    )

    data class Digest(
        val url: String,
        val title: String,
        val dialogs: List<List<String>>,
        val parts: List<Part>,
        val links: List<Link>,
        val images: List<Pair<String, String>>,
        val signals: Signals,
    )

    /** The result of a well-assembled piece; [folded] This time, a few pieces were put away. */
    data class Rendered(val text: String, val links: List<Pair<String, String>>, val folded: Int)

    // ---------- Analysis----------

    fun parse(o: JsonObject): Digest {
        fun str(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        fun num(e: JsonElement?) = (e as? JsonPrimitive)?.doubleOrNull ?: 0.0
        fun int(e: JsonElement?) = (e as? JsonPrimitive)?.doubleOrNull?.toInt() ?: 0
        fun strings(e: JsonElement?) = (e as? JsonArray).orEmpty().map(::str).filter { it.isNotEmpty() }
        val parts = (o["parts"] as? JsonArray).orEmpty().mapNotNull { p ->
            when (p) {
                is JsonPrimitive -> str(p).takeIf { it.isNotEmpty() }?.let(Part::Line)
                is JsonObject -> Part.Group(str(p["g"]), str(p["label"]), strings(p["lines"]), int(p["chars"]), int(p["linkChars"]), int(p["repeat"]), int(p["links"]))
                else -> null
            }
        }
        val links = (o["links"] as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val url = str(m["url"]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Link(str(m["text"]), url, (m["p"] as? JsonPrimitive)?.intOrNull ?: -1)
        }
        val images = (o["images"] as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val url = str(m["url"]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            str(m["alt"]) to url
        }
        val s = o["signals"] as? JsonObject
        val dates = (s?.get("dates") as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val v = str(m["v"]).trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            str(m["k"]) to v
        }
        val region = (s?.get("region") as? JsonArray).orEmpty().map(::int)
        val pictures = (s?.get("pictures") as? JsonArray).orEmpty().mapNotNull { e ->
            val a = (e as? JsonArray)?.map(::int)?.takeIf { it.size == 4 } ?: return@mapNotNull null
            Box(a[0], a[1], a[2], a[3])
        }
        return Digest(
            url = str(o["url"]), title = str(o["title"]),
            dialogs = (o["dialogs"] as? JsonArray).orEmpty().map(::strings).filter { it.isNotEmpty() },
            parts = parts, links = links, images = images,
            signals = Signals(
                passwordFields = int(s?.get("password")),
                signInBoxShare = num(s?.get("signInShare")),
                signInText = strings(s?.get("signInText")),
                prominent = strings(s?.get("prominent")),
                regionW = region.getOrElse(0) { 0 }, regionH = region.getOrElse(1) { 0 },
                pictures = pictures,
                frames = strings(s?.get("frames")),
                textChars = int(s?.get("textChars")),
                linkChars = int(s?.get("linkChars")),
                dates = dates,
            ),
        )
    }

    // ---------- Collapse ----------

    /**
     * Which blocks are to be stored (count by the block number in [Digest.parts]). Land block links are accepted as long as they are numerous; The link list takes up more of the link list,
     * And it must not occupy the majority of text outside of landmarks (that is the main text itself); If the largest block is a list of links and contains more text than the block itself, it is the main text and is not accepted;
     * Return from the largest block when the remaining text is less than [MIN_LEFT_SHARE].
     */
    fun foldSet(parts: List<Part>): Set<Int> {
        val groups = parts.filterIsInstance<Part.Group>()
        if (groups.isEmpty()) return emptySet()
        fun Part.size() = when (this) { is Part.Line -> text.length + 1; is Part.Group -> lines.sumOf { it.length + 1 } }
        val total = parts.sumOf { it.size() }
        val free = parts.filterIsInstance<Part.Line>().sumOf { it.size() }
        val outsideLandmarks = free + groups.filter { !it.landmark }.sumOf { it.size() }
        val largest = groups.indices.maxBy { groups[it].size() }
        val fold = groups.indices.filter { i ->
            val g = groups[i]
            val wanted = if (g.landmark) g.linkShare >= LANDMARK_LINK_SHARE
            else (g.linkShare >= LINK_LIST_SHARE || (g.repeat >= MIN_REPEAT && g.linkShare >= REPEATED_LINK_SHARE)) &&
                g.size() < outsideLandmarks * DOMINANT_SHARE
            // If the largest block is a list of links and contains more text than the text outside the block, it is the main text (landmarks are accepted according to the page's own statements).
            wanted && !(i == largest && !g.landmark && g.size() > free)
        }.toMutableSet()
        while (fold.isNotEmpty() && total - fold.sumOf { groups[it].size() } < total * MIN_LEFT_SHARE) {
            fold.remove(fold.maxBy { groups[it].size() })
        }
        return fold
    }

    /** Text Spelling: The dialog box is at the front, with each collapsed block occupying a separate line. As long as the link table is still visible, the same address is only left at once. */
    fun render(d: Digest, unfold: Boolean): Rendered {
        val folded = if (unfold) emptySet() else foldSet(d.parts)
        val lines = ArrayList<String>()
        for (dl in d.dialogs) {
            lines += "<<dialog>>"
            lines += dl
            lines += "<<end of dialog>>"
        }
        var groupIndex = -1
        for (p in d.parts) when (p) {
            is Part.Line -> lines += p.text
            is Part.Group -> {
                groupIndex++
                if (groupIndex in folded) lines += collapsed(p) else lines += p.lines
            }
        }
        val links = d.links.filter { it.group < 0 || it.group !in folded }.distinctBy { it.url }.map { it.text to it.url }
        return Rendered(lines.joinToString("\n"), links, folded.size)
    }

    private fun collapsed(g: Part.Group): String {
        val name = g.kind + (g.label.takeIf { it.isNotBlank() }?.let { " \"${it.takeWhole(60)}\"" } ?: "")
        val sample = g.lines.take(PREVIEW_ITEMS).joinToString(" | ").let { if (it.length > PREVIEW_CHARS) it.takeWhole(PREVIEW_CHARS) + "…" else it }
        val count = if (g.links > 0) "${g.links} links" else "${g.lines.size} lines"
        return "<<collapsed $name · $count · $sample>>"
    }

    // ---------- Judgment ----------

    /**
     * Judge how well you read this page. [check] is a webpage obstacle judgment (using prominent text, cross-source frameworks, HTTP status, see [barrierFacts]),
     * [httpStatus] is the HTTP error status of the main document. First, check the rejection, then the login, then check if it's an image, and finally check the word count.
     */
    fun verdict(chars: Int, s: Signals, check: ScreenCheck?, httpStatus: Int?): Pair<ReadVerdict, String?> {
        val reason = check?.takeoverReason
        if (reason == "captcha" || reason == "access_blocked") return ReadVerdict.REFUSED to (check.cause ?: reason)
        if (reason == ScreenDiagnosis.UNSUPPORTED_BROWSER) return ReadVerdict.REFUSED to "the site refuses this browser"
        if (httpStatus != null && httpStatus >= 400 && chars < PICTURE_MAX_CHARS) return ReadVerdict.REFUSED to "HTTP $httpStatus"
        if (s.passwordFields > 0) {
            val cue = signInCue(s.signInText)
            if (cue != null && (s.signInBoxShare >= SIGN_IN_BOX_SHARE || chars < PICTURE_MAX_CHARS)) return ReadVerdict.NEEDS_SIGN_IN to "password field and \"$cue\""
        } else if (reason == "login" && chars < PICTURE_MAX_CHARS) {
            return ReadVerdict.NEEDS_SIGN_IN to (check.cause ?: "login")
        }
        val cover = pictureShare(s)
        if (cover >= PICTURE_SHARE && chars < PICTURE_MAX_CHARS) return ReadVerdict.IMAGE_TEXT to "pictures cover ${(cover * 100).toInt()}% of the page top"
        if (chars < THIN_CHARS) return ReadVerdict.THIN to "$chars characters of text"
        return ReadVerdict.OK to null
    }

    private fun signInCue(texts: List<String>): String? {
        val text = texts.joinToString("\n").lowercase().filterNot(Char::isWhitespace)
        return SIGN_IN_WORDS.firstOrNull { it in text }
    }

    /**
     * The proportion of images covered by images in the top area of the page: lay a grid on the area and count which image the center of the grid falls on; Overlapping charts only count once,
     * Side lengths less than [MIN_PICTURE_PX] are not counted.
     */
    fun pictureShare(s: Signals): Double {
        val w = s.regionW
        val h = s.regionH
        if (w <= 0 || h <= 0) return 0.0
        val boxes = s.pictures.filter { it.w >= MIN_PICTURE_PX && it.h >= MIN_PICTURE_PX }
        if (boxes.isEmpty()) return 0.0
        val cols = COVER_GRID
        val rows = maxOf(1, (COVER_GRID.toLong() * h / w).toInt())
        var covered = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = (c + 0.5) * w / cols
            val y = (r + 0.5) * h / rows
            if (boxes.any { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }) covered++
        }
        return covered.toDouble() / (rows * cols)
    }

    /** Facts about [WebBarrier.classify]: Only take prominent text (the article mentions "verification codes" doesn't count), password boxes are handled separately. */
    fun barrierFacts(d: Digest, httpStatus: Int?, host: String?): WebFacts = WebFacts(
        base = ScreenFacts(
            currentApp = host, hasWindow = true, readableElements = 1, changing = false, blackFrames = emptyList(),
            texts = d.signals.prominent + d.dialogs.flatten(), passwordField = false,
        ),
        httpStatus = httpStatus, frameUrls = d.signals.frames, host = host,
    )

    /** The main text does not include the link text ratio, two decimal places; No word is 0. */
    fun density(s: Signals): Double {
        if (s.textChars <= 0) return 0.0
        val share = 1.0 - s.linkChars.coerceAtMost(s.textChars).toDouble() / s.textChars
        return Math.round(share * 100) / 100.0
    }

    // ---------- Time----------

    /**
     * Page statement release and update times: first check the structured statement (JSON-LD, then meta, then itemprop), and finally check the main text ; <time>
     * Within the same class, the order of appearance is observed. Skip values you can't understand.
     */
    fun dates(s: Signals): Pair<String?, String?> {
        fun rank(src: String) = when {
            src.startsWith("ld:") -> 0
            src.startsWith("meta:") -> 1
            src.startsWith("itemprop:") -> 2
            else -> 3
        }
        fun pick(kind: (String) -> Boolean) = s.dates.withIndex()
            .filter { kind(it.value.first.lowercase()) }
            .sortedWith(compareBy({ rank(it.value.first) }, { it.index }))
            .firstNotNullOfOrNull { DeclaredTime.read(it.value.second) }
        val published = pick { k -> PUBLISHED_HINTS.any { it in k } || k == "time" || k == "time:pubdate" || k in PLAIN_DATE_KEYS }
        val updated = pick { k -> UPDATED_HINTS.any { it in k } }
        return published to updated
    }

    private val PUBLISHED_HINTS = listOf("published", "datecreated", "issued", "created", "pubdate", "publishdate", "publish_date")
    private val UPDATED_HINTS = listOf("modified", "updated", "lastmod", "revised")
    private val PLAIN_DATE_KEYS = setOf("meta:date", "meta:dc.date")

    /** Quality of full-page read. */
    fun quality(d: Digest, r: Rendered, check: ScreenCheck?, httpStatus: Int?): ReadQuality {
        val (v, cause) = verdict(r.text.length, d.signals, check, httpStatus)
        val (pub, upd) = dates(d.signals)
        return ReadQuality(r.text.length, density(d.signals), v, cause, pub, upd, d.dialogs.size, r.folded)
    }
}

/**
 * The time written on the page is read as ISO-8601. Extract the numeric segments in order: four digits for year, month, day, and possibly times, minutes, seconds (decimal seconds are omitted),
 * The time zone is followed by Z or ± hours [:minutes]. Any symbol between year, month, and day works (-, /, . , year, month, day). If the date cannot be recognized and the value is invalid, null.
 */
object DeclaredTime {
    private class Scan(val s: String) {
        var i = 0
        fun skipNonDigits() { while (i < s.length && !s[i].isDigit()) i++ }
        fun digits(): String {
            val start = i
            while (i < s.length && s[i].isDigit()) i++
            return s.substring(start, i)
        }
        fun peek(): Char? = s.getOrNull(i)
    }

    fun read(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > 60) return null
        val sc = Scan(text)
        sc.skipNonDigits()
        val year = sc.digits().takeIf { it.length == 4 }?.toInt() ?: return null
        val nums = ArrayList<Int>()
        // Month, Day: One separator in between
        repeat(2) {
            val sep = sc.peek() ?: return null
            if (sep.isDigit() || sep.isWhitespace() && nums.isEmpty()) return null
            sc.i++
            val n = sc.digits().takeIf { it.length in 1..2 } ?: return null
            nums += n.toInt()
        }
        val date = runCatching { LocalDate.of(year, nums[0], nums[1]) }.getOrNull() ?: return null
        if (sc.peek() == '\u65e5') sc.i++
        // Time: T or after space: hour: minutes [:seconds]
        val tStart = sc.i
        if (sc.peek() == 'T' || sc.peek() == 't' || sc.peek() == ' ') sc.i++ else return date.toString()
        val hour = sc.digits().takeIf { it.length in 1..2 }?.toInt()
        if (hour == null || sc.peek() != ':') { sc.i = tStart; return date.toString() }
        sc.i++
        val minute = sc.digits().takeIf { it.length == 2 }?.toInt() ?: return date.toString()
        var second = 0
        if (sc.peek() == ':') {
            sc.i++
            second = sc.digits().takeIf { it.length == 2 }?.toInt() ?: return null
        }
        if (sc.peek() == '.' || sc.peek() == ',') { sc.i++; sc.digits() }
        val time = runCatching { LocalTime.of(hour, minute, second) }.getOrNull() ?: return null
        val local = "$date" + "T" + "%02d:%02d:%02d".format(time.hour, time.minute, time.second)
        return local + (zone(sc) ?: "")
    }

    /** Z, +08:00, +0800, -05 time zones; Not null. */
    private fun zone(sc: Scan): String? {
        while (sc.peek() == ' ') sc.i++
        val c = sc.peek() ?: return null
        if (c == 'Z' || c == 'z') return "Z"
        if (c != '+' && c != '-') return null
        sc.i++
        val a = sc.digits()
        val (hh, mm) = when {
            a.length == 4 -> a.substring(0, 2) to a.substring(2)
            a.length in 1..2 && sc.peek() == ':' -> { sc.i++; a to sc.digits() }
            a.length in 1..2 -> a to "00"
            else -> return null
        }
        val h = hh.toIntOrNull() ?: return null
        val m = mm.toIntOrNull() ?: return null
        if (h > 14 || m > 59) return null
        if (h == 0 && m == 0) return "Z"
        return "%c%02d:%02d".format(c, h, m)
    }
}
