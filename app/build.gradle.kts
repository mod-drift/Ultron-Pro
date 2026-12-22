// ULTRON-PRO branding and package identity; upstream ULTRON-PRO namespace retained for component compatibility.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // Plugin manifest/ registration form for kotlinx.serialization (dependent already in libs and core also used)
    alias(libs.plugins.kotlin.serialization)
}

// Build number on the about page: short hash of the current commit; write dev when there is no git (such as compiling from a source package)
val gitHash: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: "dev"

android {
    namespace = "com.wangzan101.ultronpro"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ultronpro.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 70
        versionName = "0.1.69"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        // About the Beta mark after the version number of the page; change it to false when the official version is released
        buildConfigField("boolean", "BETA", "true")
        buildConfigField("boolean", "ADB_LOGS", "false")
    }

    // The sandbox program is only a arm64 version (jniLibs/arm64-v8a); APK is not limited to ABI, and other devices are installed and shown "This device does not support sandboxes".
    // Sandbox program to be executed directly from nativeLibraryDir and must be detached to disk at installation
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Offline recognition (sherpa-onnx AAR) is only used by arm64-v8a; several other structures in AAR do not enter APK, and other devices show that "this device does not support offline recognition".
            // Excludes by file name prefix (excludes the sherpa/onnxruntime library in later versions); incomplete catalogue excludes the libraries like ML Kit, which are always accompanied
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi -> listOf("lib/$abi/libsherpa-onnx*.so", "lib/$abi/libonnxruntime*.so") }
            // Tesseract4Android (Arabic-script screen reading) likewise ships arm64-v8a only
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi ->
                listOf("libtesseract.so", "libleptonica.so", "libpngx.so", "libjpeg.so").map { "lib/$abi/$it" }
            }
        }
    }

    // The release package (perf, release) is then made by structure: a small package with only the original arm64-v8a library, in addition to the full architecture package.
    // The two package codes, resources, version numbers, and signatures are the same, except for other architectures under lib/; each is a complete APK, not a split package installed together.
    // Products:app-universal-<Type>.apk、app-arm64-v8a-<Type>.apk. Splits are effective for all build types,
    // So it only opens this time when the build is going to be made of the perf/release package, and the debugging product is still app-debug.apk.
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { Regex("(?i)(perf|release)").containsMatchIn(it) }
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }
    // Self-carried operating environment (assets/runtime/rootfs.tar.xz, tools/sandbox/build-runtime.py generation) is already xz, no more pressing
    // The development page of the assembly library, assets/miniapp-lib/1/test.html, remains in the source code (openable locally from that directory), not in APK;
    // Write this default rule for aapt, with previous defaults (hidden files, version library catalogues, backup files)
    androidResources {
        noCompress += "xz"
        // Tesseract assets.openFd() requires an uncompressed entry; traineddata is already compressed
        noCompress += "traineddata"
        ignoreAssetsPatterns += listOf(
            "!.svn", "!.git", "!.ds_store", "!*.scc", ".*", "<dir>_*", "!CVS", "!thumbs.db", "!picasa.ini", "!*~",
            "!test.html",
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // assets, which is the source of the evaluation mission set (store root directory eval/tasks) and which is the source of the test package, where the real machine gauger reads the questions
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("eval/tasks"))
    // The "Tailscale" remotely connected subprocess (companions/tailscale, Go): libultronts.so is now made of arm64 when built, and is placed in APK,
    // As with the sandbox program, you can execute directly from nativeLibraryDir. Other structures are not available, and remote pages are only for self-built gateways.
    sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/tailscale/jniLibs"))

    buildTypes {
        // The real machine is installed side by side, with distribution and user data maintained; the default build identifier remains unchanged.
        if (providers.gradleProperty("devInstall").isPresent) getByName("debug") {
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "ULTRON-PRO Dev")
        }
        // The fluidity package: it is as non-modified as the release version (debugging package without pre-compilation, interfaces many times slow, hand feelings few times slow),
        // Debug the signature to directly overwrite the debugging package, preserve the data; beamable for sampling by performance tools.. /gradlew:app:assemblePerf
        create("perf") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
            // The real machine is more smooth-knit, and optimizes the package, still covering the .dev test version and retaining its data.
            if (providers.gradleProperty("devInstall").isPresent) {
                applicationIdSuffix = ".dev"
                resValue("string", "app_name", "ULTRON-PRO Dev")
            }
        }
        // Local log check package: install side by side, allow adb run-as, first start, recording details of Trace.
        create("logs") {
            initWith(getByName("perf"))
            applicationIdSuffix = ".logs"
            versionNameSuffix = "-logs"
            isDebuggable = true
            isProfileable = false
            resValue("string", "app_name", "ULTRON-PRO Logs")
            buildConfigField("boolean", "ADB_LOGS", "true")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    // Stock problem frozen at lint-baseline.xml, CI only to add; regenerated: ./gradlew:app:updateLintBaseline
    lint {
        baseline = file("lint-baseline.xml")
        lintConfig = file("lint.xml")
    }
}

kotlin {
    jvmToolchain(17)
}

val tailscaleBinary = tasks.register<Exec>("tailscaleBinary") {
    description = "Cross-compiles companions/tailscale into jniLibs/arm64-v8a/libultronts.so (needs Go)"
    val output = layout.buildDirectory.file("generated/tailscale/jniLibs/arm64-v8a/libultronts.so")
    workingDir(rootProject.file("companions/tailscale"))
    inputs.files(fileTree(rootProject.file("companions/tailscale")) { include("*.go", "go.mod", "go.sum"); exclude("*_test.go") })
    outputs.file(output)
    environment("GOOS", "android"); environment("GOARCH", "arm64"); environment("CGO_ENABLED", "0")
    environment("GOCACHE", rootProject.layout.buildDirectory.dir("go-cache").get().asFile.absolutePath)
    doFirst { output.get().asFile.parentFile.mkdirs() }
    commandLine("go", "build", "-trimpath", "-buildvcs=false", "-ldflags=-s -w", "-o", output.get().asFile.absolutePath, ".")
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(tailscaleBinary) }

dependencies {
    implementation(project(":core"))
    implementation(libs.protobuf.lite)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.window)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.xz)
    implementation(libs.commonmark)
    implementation(libs.haze)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    // Both recognition models are installed with the APK; first use does not rely on Play services download.
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)
    // The 2D code is bound by the wi-fi, which is coded only on this machine, and is not called to the online photo service.
    implementation(libs.zxing.core)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // Offline voice recognition: sherpa-onnx 2.0.3 (static link onnxruntime), not on Maven, placed on app/libs, verified value as app/libs/README.md
    implementation(files("libs/sherpa-onnx-2.0.3-static.aar"))
    // The Arabic alphabet on screen(ML Kit The automap is not recognized.):Tesseract4Android 4.9.0,Only JitPack Go, go, go!,Put it on. app/libs
    implementation(files("libs/tesseract4android-4.9.0.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // Sandbox Path Compact (core): AndroidSandbox runs on both JVM and real machines
    testImplementation(testFixtures(project(":core")))
    androidTestImplementation(testFixtures(project(":core")))

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // The old pass-through version of the Compose BOM called InputManager.getInstance which has been removed on Android 17.
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
}

// JVM single test only runs on debug: the code of release/perf/logs is the same as that of debug. Compiling it and running it once is just repetition (bare :app:test will not have enough memory)
androidComponents {
    beforeVariants { variant -> if (variant.buildType != "debug") variant.enableUnitTest = false }
}

// ULTRON-PRO has a new application ID, so ULTRON-PRO's signing lineage cannot authorize upgrades.
// Configure a new release key in ~/.gradle/gradle.properties; without it, release APKs remain unsigned.
val releaseSigning: Map<String, String?> =
    listOf("ultronReleaseStoreFile", "ultronReleaseStorePassword", "ultronReleaseKeyAlias", "ultronReleaseKeyPassword")
        .associateWith { providers.gradleProperty(it).orNull }
val signReleaseApks by tasks.registering {
    description = "Signs the release APKs with the ULTRON-PRO release key."
    onlyIf { releaseSigning.values.all { it != null } }
    val version = android.defaultConfig.versionName
    val dir = layout.buildDirectory.dir("outputs/apk/release")
    val apksigner = android.sdkDirectory.resolve("build-tools/${android.buildToolsVersion}/apksigner")
    doLast {
        val out = dir.get().asFile
        mapOf("universal" to "Ultron-Pro-v$version.apk", "arm64-v8a" to "Ultron-Pro-v$version-arm64.apk").forEach { (abi, name) ->
            val signed = out.resolve(name)
            val process = ProcessBuilder(
                apksigner.path, "sign",
                "--ks", releaseSigning.getValue("ultronReleaseStoreFile"),
                "--ks-pass", "env:ULTRON_RELEASE_STORE_PASSWORD",
                "--ks-key-alias", releaseSigning.getValue("ultronReleaseKeyAlias"),
                "--key-pass", "env:ULTRON_RELEASE_KEY_PASSWORD",
                "--out", signed.path, out.resolve("app-$abi-release-unsigned.apk").path,
            ).inheritIO()
            process.environment()["ULTRON_RELEASE_STORE_PASSWORD"] = releaseSigning.getValue("ultronReleaseStorePassword")
            process.environment()["ULTRON_RELEASE_KEY_PASSWORD"] = releaseSigning.getValue("ultronReleaseKeyPassword")
            check(process.start().waitFor() == 0) { "apksigner failed for $name" }
            out.resolve("$name.idsig").delete()
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(signReleaseApks) }

// LicensesTest reads the licenses/THIRD_PARTY_NOTICES.md of the warehouse: let it participate in the incremental judgment of the test
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("licenses/THIRD_PARTY_NOTICES.md")).withPropertyName("thirdPartyNotices")
}
