import com.google.protobuf.gradle.*

plugins {
    alias(libs.plugins.protobuf)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    // Sandbox path test for testFixtures, app, and AndroidSandbox run the same thing
    `java-test-fixtures`
}

kotlin {
    jvmToolchain(17)
}

val traceSchemas by configurations.creating { isTransitive = false }
val extractTraceSchemas by tasks.registering(Sync::class) {
    from({ zipTree(traceSchemas.singleFile) }) {
        include("opentelemetry/proto/common/v1/common.proto", "opentelemetry/proto/resource/v1/resource.proto",
            "opentelemetry/proto/trace/v1/trace.proto", "opentelemetry/proto/collector/trace/v1/trace_service.proto")
    }
    into(layout.buildDirectory.dir("trace-schemas"))
}
sourceSets.main { proto.srcDir(extractTraceSchemas) }
protobuf {
    protoc { artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.get()}" }
    generateProtoTasks {
        all().configureEach { builtins { named("java") { option("lite") } } }
    }
}

dependencies {
    implementation(libs.protobuf.lite)
    traceSchemas(libs.otel.proto)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.commons.compress)
    // YAML (block text, nested metadata, multiline list) for the analysis of the head of SKILL.md when importing another skill
    implementation(libs.snakeyaml.engine)
    // web_fetch converts HTML into readable text (title, text, link) when fetching the page directly
    implementation(libs.jsoup)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    // TLS 1.3 from test with export key: achieved with TLS from the same source as the Android platform, only in test class path
    testImplementation(libs.conscrypt.openjdk.uber)
    testFixturesImplementation(libs.junit)
    // The library of small applications replaces the Anjo with SQLite on JVM; JdbcSqlDb in testFixtures, and app testing is also available
    testImplementation(libs.sqlite.jdbc)
    testFixturesImplementation(libs.sqlite.jdbc)
    // Pilot small application (MiniAppSamples) to extract lists and interfaces from the built-in skills of JSON; and core to use the same library
    testFixturesImplementation(libs.kotlinx.serialization.json)
}

// Run-time does not include a directory of resources: build-on sweeps of the head of knowledge/apps, knowledge/sites, skills, generate index resources after validation; no check-out of construction failed
val knowledgeIndex by tasks.registering(JavaExec::class) {
    val resources = file("src/main/resources")
    val out = layout.buildDirectory.dir("generated/knowledge-index")
    inputs.dir(resources.resolve("knowledge")).withPropertyName("knowledge")
    inputs.dir(resources.resolve("skills")).withPropertyName("skills")
    outputs.dir(out)
    classpath = sourceSets.main.get().output.classesDirs + configurations.runtimeClasspath.get()
    mainClass.set("com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeIndex")
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(resources.absolutePath, out.get().file("knowledge/index.json").asFile.absolutePath)
    })
}
sourceSets.main { resources.srcDir(knowledgeIndex) }

// The list of changes in README (built-in knowledge, service provider defaults) is regenerated from the source, see ReadmeSections in testFixtures; ReadmeSectionsTest keeps both sides consistent
val updateReadme by tasks.registering(JavaExec::class) {
    group = "documentation"
    description = "Recreate paragraphs between README.md and docs/readme/README.zh-CN.md tags"
    classpath = sourceSets["testFixtures"].runtimeClasspath
    mainClass.set("com.wangzan101.ultronpro.core.docs.ReadmeSections")
    args(rootProject.projectDir.absolutePath)
    outputs.upToDateWhen { false }
}

// On the desktop, walk "Down with ChatGPT" (entry, column model, Responses, tool call, change of token) to the real service of OpenAI. See docs/dev/chatgpt-signin-check.md.
// Separate source set: not from core, not from app
val chatgptCheck by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[chatgptCheck.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[chatgptCheck.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())

val chatgptSignInCheck by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Use App The login code is right there. OpenAI Let's go. ChatGPT Login;-Ptimeout=<sec> -Pmodel=<slug> -Pkeep"
    classpath = chatgptCheck.runtimeClasspath
// Opposed on the desktop OpenAI The real service goes around. ChatGPT Login(Login, column models,Responses, Tool Call, New token),See docs/dev/chatgpt-signin-check.md。
    args(listOfNotNull(
        providers.gradleProperty("timeout").orNull?.let { "--timeout=$it" },
        providers.gradleProperty("model").orNull?.let { "--model=$it" },
        if (providers.gradleProperty("keep").isPresent) "--keep" else null,
    ))
    outputs.upToDateWhen { false }
}

// Reads the testing of the warehouse files outside core (document, README, app source code and resources, evaluation task set). Separately, it hangs these inputs:
// Only the rest of the app test for core while changing a document keeps UP-TO-DATE without having to run the whole rerun. test relies on it. /gradlew:core:test runs all the same.
val repoTestClasses = listOf(
    "**/core/DocsConsistencyTest*",
    "**/core/RepoRulesTest*",
    "**/docs/ReadmeSectionsTest*",
    "**/docs/ReadmeTranslationsTest*",
    "**/docs/UiPagesDocumentedTest*",
    "**/capability/PackageDependencyTest*",
    "**/action/SingleEntryTest*",
    "**/prompt/RegexPortabilityTest*",
    "**/general/MemoryRequestsTest*",
    "**/eval/TaskSetTest*",
    "**/eval/RescoreEvalRun*",
)

val repoTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Read the consistency test for the repository documents, README, app source code and evaluation task set"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    // testFixtures will put the core jar in front of the test class path; let the directory be in front, and the test of reading resources according to the directory can find the file
    classpath = sourceSets.main.get().output + sourceSets.test.get().runtimeClasspath
    include(repoTestClasses)
    // TaskSetTest reads the evaluation task set in the root directory of the warehouse
    inputs.dir(rootProject.file("eval")).withPropertyName("evalTasks")
    // DocsConsistencyTest, ReadmeTranslationsTest, and UiPagesDocumentedTest read the documents in the warehouse (the root directory README.md, the translations of each language under docs/readme/ are in docs), and compare them with the source code and manifest of the app; if the document or app source code changes, you must rerun it.
    inputs.files(rootProject.file("README.md"), rootProject.file("tools/sandbox/README.md")).withPropertyName("docsFiles")
    inputs.dir(rootProject.file("docs")).withPropertyName("docsDir")
    inputs.dir(rootProject.file("app/src")).withPropertyName("appSources")
    // RepoRulesTest also reads the core source code, the namespace of app, the third party signature, the catalogue of associated programs and tools, and the list of documents managed by git
    inputs.dir(file("src/main/kotlin")).withPropertyName("coreSources")
    inputs.file(rootProject.file("app/build.gradle.kts")).withPropertyName("appBuildScript")
    inputs.dir(rootProject.file("licenses")).withPropertyName("licenses")
    inputs.files(fileTree(rootProject.projectDir) { include("companions/**", "tools/**", "plugins/**"); exclude("**/build/**", "**/node_modules/**", "**/__pycache__/**") })
        .withPropertyName("otherSources")
    rootProject.file(".git/index").takeIf { it.isFile }?.let { inputs.file(it).withPropertyName("gitIndex") }
    // updateReadme rewrites README first, and tests in the same build need to read the rewritten
    mustRunAfter(updateReadme)
}

tasks.test {
    // Cross-language CLI Contract by cliTest Visible Run;Pure JVM The test does not require computer installation Python。
    exclude("**/RemoteCliContractTest*")
    // The real gateway cross-linguistic test is active, and regular JVM tests do not require the installation of Go.
    exclude("**/RelayGatewayIntegrationTest*")
    // Read the repository file test for repoTest (see above)
    exclude(repoTestClasses)
    dependsOn(repoTest)
    // testFixtures will put the core jar in front of the test class path; let the directory be in front, and the test of reading resources according to the directory can find the file
    classpath = sourceSets.main.get().output + classpath
    // updateReadme rewrites README first, and tests in the same build need to read the rewritten
    mustRunAfter(updateReadme)
    // Message sequence gold sample for circular scene; regenerated while-PupdateSnapshots (see LoopSnapshot)
    systemProperty("ultronpro.snapshotDir", file("src/test/resources/loop-snapshots").absolutePath)
    // Gold sample of the hint surface (systemic hints, tool definition, feedback text); regenerated with -PupdateSnapshots (see PromptSurface)
    systemProperty("ultronpro.promptSurfaceDir", file("src/test/resources/prompt-surface").absolutePath)
    val updateSnapshots = project.hasProperty("updateSnapshots")
    inputs.property("updateSnapshots", updateSnapshots)
    if (updateSnapshots) {
        systemProperty("ultronpro.updateSnapshots", "true")
        outputs.upToDateWhen { false }
    }
}

val relayGatewayBinary = tasks.register<Exec>("relayGatewayBinary") {
    group = "verification"
    description = "Build a remote MCP gateway from hosting for cross-linguistic integration testing"
    val output = layout.buildDirectory.file("relay-check/ultronpro-relay")
    workingDir(rootProject.file("companions/relay"))
    inputs.files(fileTree(rootProject.file("companions/relay")) { include("*.go", "go.mod", "go.sum", "web/**") })
    outputs.file(output)
    environment("GOCACHE", rootProject.layout.buildDirectory.dir("go-cache").get().asFile.absolutePath)
    doFirst { output.get().asFile.parentFile.mkdirs() }
    commandLine("go", "build", "-trimpath", "-o", output.get().asFile.absolutePath, ".")
}

tasks.register<Test>("relayTest") {
    group = "verification"
    description = "Real Go gateway connects to Kotlin mobile tunnel, verify remote CLI 3KT MCP full-link"
    dependsOn(relayGatewayBinary)
    inputs.file(layout.buildDirectory.file("relay-check/ultronpro-relay")).withPropertyName("relayGatewayBinary")
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/RelayGatewayIntegrationTest*")
    systemProperty("ultronpro.relayBinary", layout.buildDirectory.file("relay-check/ultronpro-relay").get().asFile.absolutePath)
}

val cliContractTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Real Python CLI docking Kotlin task API, checking only /api/v1"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.main.get().output + sourceSets.test.get().runtimeClasspath
    include("**/RemoteCliContractTest*")
    inputs.dir(rootProject.file("companions/ultronpro/scripts"))
    inputs.dir(rootProject.file("companions/ultronpro-feishu/src"))
    systemProperty("ultronpro.python", providers.gradleProperty("ultronproPython").getOrElse("python3"))
}

// To Python 3.10+, not on check; to run visible if needed. /gradlew:core:cliTest
val cliTest by tasks.registering(Exec::class) {
    group = "verification"
    description = "CLI Processes, false ADB, independent Skill and real HTTP contract test (Python 3.10+)"
    dependsOn(cliContractTest)
    workingDir(rootProject.projectDir)
    commandLine(providers.gradleProperty("ultronproPython").getOrElse("python3"), "-m", "unittest", "discover", "-s", "companions/ultronpro/tests", "-v")
}
