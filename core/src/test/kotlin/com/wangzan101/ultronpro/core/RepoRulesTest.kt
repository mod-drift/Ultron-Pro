package com.wangzan101.ultronpro.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The mechanical check in the warehouse rules.（It was written in... CLAUDE.md text in）。The failure information shows the rules themselves and how they are changed.。
 * Stock is excepted to freeze in each article baseline Lee.：Only add，I don't want to change the old one.。
 * The work directory is core/，The warehouse is top level.。
 */
class RepoRulesTest {
    private val root = File("..").canonicalFile
    private val app = File(root, "app/src/main/java/com/wangzan101/ultronpro")
    private val core = File(root, "core/src/main/kotlin/com/wangzan101/ultronpro/core")

    private fun rel(f: File) = f.relativeTo(root).invariantSeparatorsPath
    private fun kt(dir: File) = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
    private fun resource(name: String) = File(root, "core/src/test/resources/repo-rules/$name").readLines().filter { it.isNotBlank() }.toSet()

    /** The whole line of notes is not code.。 */
    private fun codeLines(f: File) = f.readLines().withIndex().filterNot { (_, l) ->
        val t = l.trim(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
    }

    @Test fun sourcesAreFound() {
        assertTrue("Source directory not found（The work catalogue should read core/）", app.isDirectory && core.isDirectory)
    }

    // ── Contents ──

    /** Base of the warehouse：A companion program delivered to the user companions/，Develop scripts tools/，Set the draft docs/design/。You need to figure out where to go first.。 */
    @Test fun repoRootHoldsOnlyKnownEntries() {
        val allowed = setOf(
            ".gitattributes", ".github", ".gitignore", "LICENSE", "NOTICE", "README.en.md", "README.md",
            "app", "build.gradle.kts", "companions", "core", "docs", "eval", "gradle", "gradle.properties",
            "gradlew", "gradlew.bat", "licenses", "openspec", "plugins", "settings.gradle.kts", "tools",
        )
        val tracked = gitFiles() ?: return
        val bad = tracked.map { it.substringBefore('/') }.toSet() - allowed
        assertTrue("New entry for the repository root $bad：Accompanying program companions/，Develop scripts tools/，Designer、Planned、Original docs/design/", bad.isEmpty())
    }

    @Test fun designDocsUseKnownFolders() {
        val allowed = setOf("specs", "plans", "prototypes", "acceptance")
        val tracked = gitFiles() ?: return
        val bad = tracked.filter { it.startsWith("docs/design/") }.map { it.removePrefix("docs/design/") }
            .filter { '/' !in it || it.substringBefore('/') !in allowed }
        assertTrue("docs/design/ Only below. specs、plans、prototypes、acceptance Four directories：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    /** Page（@Composable It's... XxxScreen）It's in the functional kit. ui/ In the bag.，Do not leave functional package base directory，And it's not even over the board. ui/ Root Directory。 */
    @Test fun pagesLiveInFeatureUiPackages() {
        val baseline = setOf(
            "capsule/CapsuleCardParts.kt",
            "proactive/ProactiveLearnScreen.kt",
            "proactive/ProactiveScreen.kt",
        )
        val page = Regex("""fun\s+[A-Z]\w*Screen\s*\(""")
        val bad = kt(app).filter { f ->
            val r = f.relativeTo(app).invariantSeparatorsPath
            r !in baseline && "@Composable" in f.readText() && codeLines(f).any { page.containsMatchIn(it.value) } &&
                !(r.contains("/ui/") || r.startsWith("ui/") && r.count { it == '/' } >= 2)
        }.map { it.relativeTo(app).invariantSeparatorsPath }.toList()
        assertTrue("The page should be placed in the functional package. ui/ Subbag（Like settings/ui/、chat/ui/）；Global ui/ The root directory only places things that are common.：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    /** core New code first in already existing group，There's only one or two file topcases left without opening them.。 */
    @Test fun coreHasNoTinyTopLevelPackages() {
        val baseline = setOf("capability", "personal")
        val bad = core.listFiles()!!.filter { it.isDirectory && it.name !in baseline }
            .map { it.name to kt(it).count() }.filter { it.second < 3 }
        assertTrue("core There's too little new topcase file. $bad：Put it in the already existing group.（agent、run、tool、cap、screen、safety、learn、model、device……）", bad.isEmpty())
    }

    // ── Model Output ──

    /**
     * The name from the model.(Dialogue title、Task Name)Pass. ModelName.accept:It's too long to take it.、Return to user's original language,I'm not counting.。
     * Causes:The lightweight model answered that.(「Sorry.，I can't.……」),- It's intercepted. 16 Word as Title,The task card is always half-stopped.。
     * Here's the one that stopped it.:Save Title(setTitle / rename)、Read the model. title / name Use in the same line of arguments .take( Short。
     */
    @Test fun modelNamesAreNotCutToFit() {
        val namedHere = Regex("""(setTitle|rename)\(|(arg|scalar|str|string)\("(title|name)"\)""")
        val bad = (kt(app) + kt(core)).flatMap { f ->
            codeLines(f).filter { (_, l) -> namedHere.containsMatchIn(l) && ".take(" in l }.map { (i, _) -> "${rel(f)}:${i + 1}" }
        }.toList()
        assertTrue("The model's name is cut short. $bad:Change ModelName.accept(It's too long to take it.),If you do not take it back, you will not remember it.;See docs/dev/architecture.md「Model name」", bad.isEmpty())
    }

    // ── Interface ──

    /**
     * Blast the window.、Bottom Panel、Input Box、button ui/components/ Unified components in(UltronProDialog、UltronProSheet / ActionSheet、UltronProTextField、UltronProButton),
     * Not Directly on Page Material Original in Chinese:- The original. Material Default round corner、Bottom、♪ And the side,It's not right between pages.。
     * Unified component is self-fulfilled in original,So... ui/components/ No, I'm not.。
     */
    @Test fun pagesUseUltronProComponents() {
        val baseline = setOf(
            // Circle button for dialboard,UltronProButton There's no such shape.
            "calls/ui/CallDialPad.kt",
        )
        val raw = Regex("""(?<![\w.])(AlertDialog|ModalBottomSheet|OutlinedTextField|TextField|OutlinedButton|Button|FilledTonalButton|ElevatedButton)\(""")
        val bad = kt(app).filter { f ->
            val r = f.relativeTo(app).invariantSeparatorsPath
            !r.startsWith("ui/components/") && r !in baseline && "import androidx.compose.material3." in f.readText()
        }.flatMap { f ->
            codeLines(f).filter { raw.containsMatchIn(it.value) }.map { "${it.index + 1}".let { n -> "${f.relativeTo(app).invariantSeparatorsPath}:$n" } }
        }.toList()
        assertTrue(
            "The page is working. Material Original,Change ui/components/ Unified Component:AlertDialog → UltronProDialog,ModalBottomSheet → UltronProSheet(Options list to use ActionSheet)," +
                "OutlinedTextField / TextField → UltronProTextField,Button / OutlinedButton → UltronProButton:\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }

    // ── List component ──

    /** The full name of the listed component is in the system.（Accessibility、Paste、Call the wires.……），Rename or transfer the user's already opened authorization to lapse。 */
    @Test fun manifestComponentsKeepTheirNames() {
        val golden = resource("manifest-components.txt")
        val now = manifestComponents()
        val gone = golden - now
        val added = now - golden
        assertTrue("List component does not change its name、No rename（The system has full names.）。It's gone.：\n" + gone.joinToString("\n"), gone.isEmpty())
        assertTrue("Newly registered inventory components，Add these lines. core/src/test/resources/repo-rules/manifest-components.txt，And then you'll be protected.：\n" +
            added.joinToString("\n"), added.isEmpty())
    }

    @Test fun applicationIdChangesWithoutRenamingComponentNamespace() {
        val gradle = File(root, "app/build.gradle.kts").readText()
        assertTrue("ULTRON-PRO application ID must be distinct from UltronPro's", """applicationId\s*=\s*"com\.ultronpro\.app"""".toRegex().containsMatchIn(gradle))
        assertTrue("Keep the UltronPro source namespace so manifest component identities remain stable",
            """namespace\s*=\s*"com\.wangzan101\.ultronpro"""".toRegex().containsMatchIn(gradle))
    }

    private fun manifestComponents(): Set<String> {
        val ns = Regex("""namespace\s*=\s*"([^"]+)"""").find(File(root, "app/build.gradle.kts").readText())!!.groupValues[1]
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(root, "app/src/main/AndroidManifest.xml"))
        val android = "http://schemas.android.com/apk/res/android"
        return listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { i ->
                val name = (nodes.item(i) as org.w3c.dom.Element).getAttributeNS(android, "name")
                "$tag\t" + if (name.startsWith(".")) ns + name else name
            }
        }.toSet()
    }

    // ── Brand fit. ──

    /** Harmonized by brand core/device/DeviceProfile The company.，I don't recognize the common approach.；No longer maintain brand lists.。 */
    @Test fun vendorNamesOnlyInDeviceProfile() {
        val brand = Regex(""""(?i)(xiaomi|redmi|poco|oppo|oneplus|realme|vivo|iqoo|honor|huawei|samsung|nubia|redmagic|meizu|zte|motorola|lenovo|asus|tecno|infinix|transsion|hyperos|miui|coloros|oxygenos|magicos|originos|funtouch|harmonyos|emui|one ?ui|flyme)"""")
        val home = File(core, "device/DeviceProfile.kt").canonicalFile
        val bad = (kt(app) + kt(core)).filter { it.canonicalFile != home }.flatMap { f ->
            codeLines(f).filter { brand.containsMatchIn(it.value) }.map { "${rel(f)}:${it.index + 1}: ${it.value.trim()}" }
        }.toList()
        assertTrue("The brand list is only written in core/device/DeviceProfile.kt（VendorFamily / SystemSkin），Press everywhere. DeviceProfile Cha.，and the common approach：\n" +
            bad.joinToString("\n"), bad.isEmpty())
    }

    /**
     * The only way to get a copy of the equipment is through the facility.：App Use in the process `DeviceProfiles.family` / `DeviceProfiles.current`，I'm not going to read it separately. Build Fields、Some of it.
     * （Keep it down. PRODUCT The official simulator is misrecognized.）。shell The process is not in place. App Context，`ShellCallAudio` Read three fields directly to the core；
     * Diagnostic information（Device Information、Diagnostic kits、Self-inspection、Cellular Data）Only the manufacturer will be reported.，No judgment.。
     */
    @Test fun vendorBuildFieldsOnlyReadThroughDeviceProfiles() {
        val read = Regex("""\bBuild\.(MANUFACTURER|BRAND)\b""")
        val allowed = setOf(
            "device/DeviceProfiles.kt", "cap/phone/shell/ShellCallAudio.kt",
            "ui/MainActivity.kt", "about/DiagnosticsCollector.kt", "selfcheck/AndroidSelfCheck.kt", "cap/phonedata/DeviceData.kt",
        ).map { File(app, it).canonicalFile }.toSet()
        val bad = (kt(app) + kt(core)).filter { it.canonicalFile !in allowed }.flatMap { f ->
            codeLines(f).filter { read.containsMatchIn(it.value) }.map { "${rel(f)}:${it.index + 1}: ${it.value.trim()}" }
        }.toList()
        assertTrue("Build.MANUFACTURER / Build.BRAND Only at the device archive entrance（app/.../device/DeviceProfiles.kt）、shell Process（ShellCallAudio）And read in the diagnostics.；" +
            "Re-processing by manufacturer DeviceProfiles.family（Only the manufacturer.）or DeviceProfiles.current（Skin with the system.），When testing VendorFamily / DeviceProfile When the parameters pass in：\n" +
            bad.joinToString("\n"), bad.isEmpty())
    }

    // ── Model service provider ──

    /** New service providers need to be examined first.：Mainstream trust、Users really need something.、Not the project's exposure.；Small crowd service providers and triads、No more aggregator platforms.。 */
    @Test fun providerPresetsAreReviewed() {
        val golden = resource("providers.txt")
        val src = File(app, "settings/ProviderPresets.kt").readText()
        val now = Regex("""ProviderPreset\(\s*"([^"]+)"\s*,\s*ProviderConfig\.Kind\.\w+\s*,\s*"([^"]+)"""")
            .findAll(src).map { "${it.groupValues[1]}\t${it.groupValues[2]}" }.toSet()
        assertTrue("Service preset not found，ProviderPresets.kt The writing changed.，Synchronize this test.", now.size > 5)
        val added = now - golden
        val gone = golden - now
        assertTrue("Add Servicer $added：Let's go through it as required.（Mainstream trust、Users really need something.、Not a diversion.），After that, we'll add these lines. " +
            "core/src/test/resources/repo-rules/providers.txt", added.isEmpty())
        assertTrue("The service provider's preset off. $gone：From providers.txt Delete the corresponding line.", gone.isEmpty())
    }

    // ── Signature of third parties ──

    /** The file header identifies the source documents from the external project，It must be. licenses/THIRD_PARTY_NOTICES.md - Yes, sir.（Write a complete path or directory）。 */
    @Test fun adaptedFilesAreListedInNotices() {
        val notices = File(root, "licenses/THIRD_PARTY_NOTICES.md").readText()
        val listed = Regex("`([^`\\s]+)`").findAll(notices).map { it.groupValues[1] }.filter { '/' in it }.toList()
        val origin = Regex("""(?i)(copyright(?!.*(?:ultronpro|ultron-pro)\s+authors)|(?:adapted|ported|derived|copied)\s+from\s+(?:the\s+)?(?:upstream|aosp|scrcpy|flashphone|https?://)|\bportions\b|\u4eff\u7167|\u79fb\u690d\u81ea|\u6e90\u81ea)""")
        val comment = Regex("""^\s*(\*|//|#|/\*)""")
        val exts = setOf("kt", "java", "py", "go", "c", "h", "cpp", "js", "ts", "sh", "rs")
        val bad = listOf("app/src", "core/src/main", "companions", "tools", "plugins").map { File(root, it) }.filter { it.isDirectory }
            .flatMap { dir -> dir.walkTopDown().onEnter { it.name != "build" && it.name != "node_modules" }.filter { it.isFile && it.extension in exts }.toList() }
            .filter { f -> f.useLines { ls -> ls.take(25).any { comment.containsMatchIn(it) && origin.containsMatchIn(it) } } }
            .map { rel(it) }
            .filter { path -> listed.none { l -> path == l || (l.endsWith("/") && path.startsWith(l)) } }
        assertTrue("The documents are headed for the outside world.，But... licenses/THIRD_PARTY_NOTICES.md No registration.（Write Full Path）：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun noticesPointAtRealFiles() {
        val notices = File(root, "licenses/THIRD_PARTY_NOTICES.md").readText()
        val roots = listOf("app/", "core/", "companions/", "tools/", "plugins/", "licenses/", "docs/")
        val bad = Regex("`([^`\\s]+)`").findAll(notices).map { it.groupValues[1] }
            .filter { p -> roots.any { p.startsWith(it) } }.filterNot { File(root, it).exists() }.toList()
        assertTrue("THIRD_PARTY_NOTICES.md The path in the path does not exist（File Moved？）：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    /** Yes. git Documents managed；No, I'm not. git（Like the source pack.）Skip directory class check。 */
    private fun gitFiles(): List<String>? = runCatching {
        val p = ProcessBuilder("git", "ls-files").directory(root).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        if (p.waitFor() == 0) out else null
    }.getOrNull()
}
