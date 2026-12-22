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
 * Once. web_read_page What do you want?:[url] Yes null Read Current Tab,I've been given to read it in the temporary backstage label.;[unfold] The list block that was closed for real is also given in full.
 * (Sub-paragraph offset Press the same type. unfold Fine.)。
 */
data class PageRead(
    val maxChars: Int,
    val offset: Int,
    val unfold: Boolean = false,
    val url: String? = null,
    /** Roll it before you start the lazy load.、Wait for the text to stabilize.;at the time of verification false,Read-only Pages。 */
    val lazy: Boolean = true,
)

/** Text read in the segment:[text] It's this part.,[nextOffset] It's the beginning of the next paragraph.,Read as null。 */
data class PageSegment(val text: String, val nextOffset: Int?) {
    /** There's a word after this.。 */
    val truncated: Boolean get() = nextOffset != null
}

/**
 * The second part of the whole page.:From [PageRead.offset] Rise、Up to [PageRead.maxChars] individual UTF-16 Units。
 * And then the point falls between the agents.,The whole thing. emoji Leave the next one.——Or this part ends in half a character.、The next one starts with the other half.,It's both in a mess.,
 * And... nextOffset It's right in the middle.,None of them read it.。
 */
fun PageRead.segment(text: String): PageSegment {
    val start = offset.coerceIn(0, text.length)
    val end = text.wholeEnd(start, maxChars)
    return PageSegment(text.substring(start, end), end.takeIf { it < text.length })
}

/** How about this page?:Is the text enough?、Do you want to log in first?、It's not rejected.、Is it mainly in the diagram?。[wire] It's a model.。 */
enum class ReadVerdict(val wire: String) {
    OK("ok"), THIN("thin"), NEEDS_SIGN_IN("needs_sign_in"), REFUSED("refused"), IMAGE_TEXT("image_text"),
}

/**
 * Mass signal for page reading:[chars] is the full page full text number(This time, as it was.),[textDensity] It's the proportion of text that's not linked.,
 * [cause] A brief statement of the basis of the decision;[published]/[updated] It's the time when the page itself says it.;[dialogs] It's an open dialogue.(Put it at the top of the text.),
 * [folded] It's a list of groups that are collected in one line.。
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
 * Read result of page script as a whole(page.js It's... digest)Here.:Decide which list blocks close、Spell the text.、Quality of determination、Select the time of the statement。
 * Page scripts are collected only by structure(The landmark role、Link ratio、Duplicate substructure、The location of the picture),The judgment is here.,Not by website。
 * This is the threshold for page scripts to select candidates for the block.([scriptOptions]),There's only one on both sides.。
 */
object PageDigest {
    /** The text is shorter than it counts. thin。 */
    const val THIN_CHARS = 200
    /** Candidate Blocks:At least there's so many links.,The link text is at least that much.(Page script selects its candidate,We'll figure it out here.)。 */
    const val CANDIDATE_MIN_LINKS = 5
    const val CANDIDATE_LINK_SHARE = 0.5
    /** Link text as a proportion of a piece of text here,It's a list of links.(Recommendations、Contents)。 */
    const val LINK_LIST_SHARE = 0.7
    /** Sub-elements repeat the same structure(Card List)Time,The link ratio is enough.。 */
    const val REPEATED_LINK_SHARE = 0.5
    const val MIN_REPEAT = 5
    /** Landmarks(Navigation、Footer、Sidebar)At least that's how the link is.;Sidebar with Main Text、Read it from the footer.。 */
    const val LANDMARK_LINK_SHARE = 0.3
    /** A list block is here in proportion to text other than the landmark,It's the text itself.(Contents Page、Search Result Page),Don't close it.。 */
    const val DOMINANT_SHARE = 0.4
    /** You have to leave at least that much text behind.;If you don't, you can put it back from the biggest piece.。 */
    const val MIN_LEFT_SHARE = 0.1
    /** Picture、The canvas covers the page start ratio here.,And the word is less.,Fine. image_text。 */
    const val PICTURE_SHARE = 0.5
    const val PICTURE_MAX_CHARS = THIN_CHARS * 4
    /** Less than this one.(CSS Pixels)The map doesn't count.:Icon、Head、Separator。 */
    const val MIN_PICTURE_PX = 48
    /** Login Box(The one where the password box is.)..and the text is here as a proportion of the text.,This is the login page.。 */
    const val SIGN_IN_BOX_SHARE = 0.5
    private const val COVER_GRID = 64
    private const val PREVIEW_ITEMS = 6
    private const val PREVIEW_CHARS = 120
    private val LANDMARKS = setOf("navigation", "footer", "complementary")

    /** Login Box、Title、These words appear in the dialogue box,And there's a password box.,We're gonna have to log in first.。We're gonna take the blanks off the match.、Case-neutral。 */
    private val SIGN_IN_WORDS = listOf("Login", "Login", "Land.", "signin", "login", "logon", "Account", "Account number", "Password", "password")

    /** Page Script digest Parameters for the(Candidature Block Threshold)。 */
    val scriptOptions: String get() = """{"minLinks":$CANDIDATE_MIN_LINKS,"linkShare":$CANDIDATE_LINK_SHARE}"""

    /** A link.:[group] It's the list block.(Not in the block. -1)。 */
    data class Link(val text: String, val url: String, val group: Int)

    /** Text:One Line of Text,or a list block that can be closed。 */
    sealed interface Part {
        data class Line(val text: String) : Part
        /**
         * [kind] Yes navigation/footer/complementary(By the landmark)or links(List of recognized percentages by link);[lines] It's a piece of text.,
         * [chars]/[linkChars] is the number of words in the block for all text and links,[repeat] It's the same number of sub-elements.,[links] It's the number of links in the block.。
         */
        data class Group(
            val kind: String, val label: String, val lines: List<String>,
            val chars: Int, val linkChars: Int, val repeat: Int, val links: Int,
        ) : Part {
            val landmark: Boolean get() = kind in LANDMARKS
            val linkShare: Double get() = if (chars > 0) linkChars.toDouble() / chars else 0.0
        }
    }

    /** Position of a chart on the page(Document Coordinates,CSS Pixels)。 */
    data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

    /** Page Signs for Determination(Both from Page Scripts)。 */
    data class Signals(
        val passwordFields: Int = 0,
        /** Login Box(Password Box Up、The largest piece without the text.,Stop when you meet a form or dialogue box)Proportion of text in your own language to the entire page。 */
        val signInBoxShare: Double = 0.0,
        /** Find the entry.:Text for login box、Page Title、dialogue box at the beginning。 */
        val signInText: List<String> = emptyList(),
        /** Visible Text(Title、h1–h3、dialogue box at the beginning),For intercepting and determining.。 */
        val prominent: List<String> = emptyList(),
        /** Area at the beginning of the page(Kwang, High)And the pictures inside.、Painter、Video。 */
        val regionW: Int = 0,
        val regionH: Int = 0,
        val pictures: List<Box> = emptyList(),
        val frames: List<String> = emptyList(),
        val textChars: Int = 0,
        val linkChars: Int = 0,
        /** Page Declaration Time:(Source, Original value [v]),Sources as follows: ld:datePublished、meta:article:published_time、itemprop:dateModified、time。 */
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

    /** Well, you know, you put it together.;[folded] It's a few bucks this time.。 */
    data class Rendered(val text: String, val links: List<Pair<String, String>>, val folded: Int)

    // ---------- Parsing ----------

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

    // ---------- Put it away. ----------

    /**
     * Which pieces are to be put away?(Press the block in [Digest.parts] Serial number in,Just a few pieces.)。If you have enough links to the plot, you can take it.;Link list is much more connected.,
     * And not the big word outside the landmark.(That's the text itself.);The largest block is the link list、More than anything else, it's the text.,No, I'm not.;
     * I can't get the rest of the text. [MIN_LEFT_SHARE] Put it back from the largest block.。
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
            // If the largest block is the link list、More than anything else.,It's the text.(The landmarks are received by the page itself.)
            wanted && !(i == largest && !g.landmark && g.size() > free)
        }.toMutableSet()
        while (fold.isNotEmpty() && total - fold.sumOf { groups[it].size() } < total * MIN_LEFT_SHARE) {
            fold.remove(fold.maxBy { groups[it].size() })
        }
        return fold
    }

    /** Spelling Text:dialogue box at the top,The pieces are in one line.。The link forms are only visible.,Only once at the same address.。 */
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

    // ---------- Decision ----------

    /**
     * How's the page going?。[check] It's a web-based barrier.(Use the visible text、Cross-source framework、HTTP It's a state-made thing.,See [barrierFacts]),
     * [httpStatus] It's the main document. HTTP Error Status。First, you say no.,And then look at the login.,Let's see if it's a map.,Last word count.。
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
     * Proportion of Pages Covered by Charts at the beginning:Lay a grid over the area,What's the map of the grid center?;The overlapping images are counted only once.,
     * %1 is less than [MIN_PICTURE_PX] Not really.。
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

    /** Here. [WebBarrier.classify] The facts:Only the words that are visible.(It's in the article.「Authentication Code」Not really.),Password Box Separated。 */
    fun barrierFacts(d: Digest, httpStatus: Int?, host: String?): WebFacts = WebFacts(
        base = ScreenFacts(
            currentApp = host, hasWindow = true, readableElements = 1, changing = false, blackFrames = emptyList(),
            texts = d.signals.prominent + d.dialogs.flatten(), passwordField = false,
        ),
        httpStatus = httpStatus, frameUrls = d.signals.frames, host = host,
    )

    /** Proportion of text not linked to text in body,Two decimals;No words to 0。 */
    fun density(s: Signals): Double {
        if (s.textChars <= 0) return 0.0
        val share = 1.0 - s.linkChars.coerceAtMost(s.textChars).toDouble() / s.textChars
        return Math.round(share * 100) / 100.0
    }

    // ---------- Time ----------

    /**
     * Page statements issued and updated:First, the structured statement.(JSON-LD,Again. meta,Again. itemprop),I'm looking at it in the text. <time>;
     * Same group, by appearance。I'm not sure what I can read.。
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

    /** Quality of page reading。 */
    fun quality(d: Digest, r: Rendered, check: ScreenCheck?, httpStatus: Int?): ReadQuality {
        val (v, cause) = verdict(r.text.length, d.signals, check, httpStatus)
        val (pub, upd) = dates(d.signals)
        return ReadQuality(r.text.length, density(d.signals), v, cause, pub, upd, d.dialogs.size, r.folded)
    }
}

/**
 * Read on page ISO-8601。Quantified session:Four years.、Month、Day,Sometimes.、min、sec(Dropped it in a few seconds.),
 * - Back in time. Z or ±Time[:min] It's the time zone.。Any symbol between the years and the days.(-、/、.、Day of the year)。I don't know the day or the day.、Value is not valid null。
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
        // Month、Day:Interval a separator
        repeat(2) {
            val sep = sc.peek() ?: return null
            if (sep.isDigit() || sep.isWhitespace() && nums.isEmpty()) return null
            sc.i++
            val n = sc.digits().takeIf { it.length in 1..2 } ?: return null
            nums += n.toInt()
        }
        val date = runCatching { LocalDate.of(year, nums[0], nums[1]) }.getOrNull() ?: return null
        if (sc.peek() == '\u65e5') sc.i++
        // Time:T Or after the spaces Time:min[:sec]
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

    /** Z、+08:00、+0800、-05 This is the time zone.;No, I'm not. null。 */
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
