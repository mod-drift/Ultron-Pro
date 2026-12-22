# ULTRON-PRO source inventory and migration risks

> **Source reviewed before migration:** [wangzan101/ULTRON-PRO](https://github.com/mod-drift/Ultron-Pro), `fa9e538eb62e421ddf8c5afb06bfe6ad09978461` (2026-12-20). ULTRON-PRO is licensed under Apache-2.0. This document records the upstream architecture before ULTRON-PRO changes.

## Module map

| Area | Role and main entry points |
|---|---|
| `:app` (`app/src/main/java/com/wangzan101/ultronpro`) | Android host, Compose UI, `UltronProApp` process container, `MainActivity`, foreground `TaskService`, Android adapters, resources, app-private persistence and platform services. Feature packages include `chat`, `frontdesk`, `task`, `calls`, `voice`, `channel`, `browser`, `web`, `cap`, `mcp`, `miniapp`, `memory`, `skills`, `knowledge`, `settings`, `plugin`, `backup`, `takeover`, `a11y`, and `assist`. |
| `:core` (`core/src/main/kotlin/com/wangzan101/ultronpro/core`) | Pure Kotlin/JVM orchestration, domain contracts, tools, safety, providers, memory/knowledge/skills, scheduling, persistence contracts, traces and evaluation. `core/assembly/RunAssembler.kt` injects `CapabilityProvider`s; core does not depend on Android or concrete platform capabilities. |
| `plugins/` | Independently installable plugin packages and examples. A manifest can contribute skills, shell-script tools and prompt transforms; installed scripts run with app-level access and are security-sensitive. |
| `companions/ultronpro/` | Python phone CLI and desktop companion; no runtime dependencies declared for the CLI. |
| `companions/ultronpro-feishu/` | Python Feishu connector (`lark-oapi`, `qrcode`). |
| `companions/relay/` | Optional standalone Go remote gateway; not packaged in the APK. |
| `companions/tailscale/` | Go Tailscale client cross-compiled to `arm64` and included in the APK as `libultronts.so`. |
| `tools/` | Development/build tooling: checks, release and translation tests, plugin/MCP catalogs, icon generation, voice-model publishing, and sandbox runtime build/patching. |
| `eval/` | Structured task fixtures for core and Android instrumentation evaluations. |
| `docs/`, `openspec/` | Multilingual user docs, architecture/operations docs, design artifacts and change proposals. |

The upstream checkout contains 5,885 tracked files. The Gradle build includes only `:core` and `:app`; plugins, companions, tools, documentation and eval data have separate execution/build workflows.

## Dependency and build map

| Scope | Build and notable dependencies |
|---|---|
| Build | Gradle wrapper 8.11.1; Android Gradle Plugin 8.7.3; Kotlin 2.1.20; protobuf Gradle plugin 0.9.5; JDK 17 toolchain. Repositories are Google Maven, Maven Central and a Maven Central GCS mirror. |
| Android app | `compileSdk 36`, `minSdk 29`, `targetSdk 35`; Compose BOM, Activity Compose, AndroidX Window/WebKit, coroutines, OkHttp, protobuf-lite, Kotlin serialization, XZ, CommonMark, Haze, ML Kit text recognition, ZXing and Shizuku. Two pinned local AARs are sherpa-onnx 2.0.3 and Tesseract4Android 4.9.0; source records their SHA-256 values in `app/libs/README.md`. |
| JVM core | Kotlin/JVM, protobuf-lite and generated schemas, OkHttp, Kotlin serialization/coroutines, Commons Compress, SnakeYAML Engine and jsoup. JUnit, MockWebServer, coroutines-test, SQLite JDBC and Conscrypt support tests/fixtures. Knowledge and skill resources are validated and indexed at build time. |
| Other runtimes | Python >=3.10 for companions/tools; Go 1.23 for relay and Go 1.27.4 for Tailscale. CI is split into `core`, `cli`, `app` and `relay` checks in `tools/check.sh` and `.github/workflows/ci.yml`. |

Third-party terms are tracked in `licenses/THIRD_PARTY_NOTICES.md`, separate companion `LICENSE`/`NOTICE` files and bundled AAR metadata. The repository includes Apache-2.0 plus GPL/LGPL texts for independent sandbox programs; preserve all of these and the upstream root `LICENSE`/`NOTICE`. Do not replace source/runtime assets or dependencies without checking their individual notices.

## Feature inventory

- **Task and agent loop:** `TaskService` owns the Android foreground execution lifecycle; `TaskCenter` is implemented by `app/task/TaskRegistry.kt`, with per-conversation runs, queueing, phone-seat/resource coordination, recovery, triggers and outbox delivery. `AgentLoop` schedules model turns, interruptions and user input. `ToolDispatcher` resolves tools and common post-processing. `ActionExecutor` is the single guarded action entry point.
- **Capability/model boundaries:** `CapabilityProvider` (`core/assembly/RunAssembler.kt`) opens platform implementations for a `RunSpec`; `RunAssembler` filters by run origin, read-only state, attendance and allowed capabilities. Providers/models, HTTP/proxy, MCP, remote tasks and channels are separate ports/adapters.
- **Safety and approvals:** action-risk classification, irreversible-action confirmation, user approval gates, app-access policy, operation guards, screen locks, call/payment confirmation, script/tool restrictions, evidence provenance, redaction and recovery behavior.
- **Memory, knowledge and skills:** core `MemoryStore` with app-layer persistence/encryption adapter; generated knowledge/skill index (`KnowledgeIndex`); personal skill creation, editing, import, trial/approval, script dependency discovery and plugin-supplied skills.
- **Browser and web:** built-in WebView browser, DevTools/CDP control, web capabilities, page/file download/upload, takeover, site knowledge and domain policy.
- **Sandbox and files:** isolated arm64 Linux runtime with Python/Node/shell, workspace scoping, file import/export, skill scripts, package/dependency checks and sandbox service. PRoot/talloc are independent runtime programs with separately tracked licenses.
- **Phone automation and data:** wireless ADB/Shizuku/root setup, virtual/background display, accessibility service, screen observation/OCR/vision, shell helper, app-specific knowledge and maps; phone data capabilities include messaging, calls, contacts, calendar, location, settings and Health Connect where granted.
- **Product capabilities:** calls/voice, schedules and conditional triggers, mini-apps, remote computer/MCP access, messaging channels (WeChat, Telegram, Discord, Slack), Feishu connector, notifications, backup/restore, traces, plugins, and on-device evaluation.

Primary architecture references are `docs/dev/architecture.md`, `docs/features.en.md`, `docs/setup-guide.en.md`, `docs/models.en.md`, `docs/mcp.en.md`, `docs/computer.en.md` and `docs/README.en.md`.

## Android component and permission inventory

The manifest declares a broad, optional-per-feature permission set: network; SMS/call log/phone/contact/calendar/health; media/storage; audio/camera/location; notifications, exact alarms, wake lock and foreground-service types; package visibility; install packages; settings/usage access; and secure settings. Some elevated permissions are provisioned only through the paired helper or system roles. Runtime access is gated by feature setup and platform checks.

Manifest components include the launcher and supporting activities, accessibility and voice-interaction/recognition services, `TaskService`, notification listener, call services, channel keep-alive services, sandbox/MCP services, exact-alarm/boot receivers, Quick Settings tile and content providers. Their names are protected by `core/src/test/resources/repo-rules/manifest-components.txt`; `RepoRulesTest.manifestComponentsKeepTheirNames` checks them against the Android namespace.

## Migration risks and decisions

1. **Keep the Kotlin namespace and component class names.** `namespace = "com.wangzan101.ultronpro"` determines existing manifest component FQCNs and is intentionally retained. Do not rename `UltronProApp`, accessibility, assist, notification, call, task, receiver or provider classes as part of branding.
2. **A new application ID cannot preserve the old Android identity.** Changing `applicationId` to `com.ultronpro.app` makes this a different installed package. Android will not treat it as an in-place ULTRON-PRO update; accessibility/voice-assistant/notification-listener/default-assistant grants, runtime permissions, alarms, ADB/Shizuku pairing and notification state must be re-established. Keeping class names and namespace minimizes code/system contract churn but cannot preserve those grants across package IDs.
3. **App-private data does not move automatically.** Conversations, task state, memory, settings and workspaces are under the old package's private storage. Export/import can move supported non-secret data; Android Keystore credentials and pairing authorization are intentionally not portable and must be configured again. Do not silently copy encrypted files across package IDs.
4. **Update package-aware integrations, not Kotlin packages.** The desktop CLI, diagnostics, self-checks, update metadata and tests may use the old package ID; audit each concrete `applicationId` use and preserve the `com.wangzan101.ultronpro` source namespace/component names.
5. **Branding assets are generated.** Replace the ULTRON-PRO icon/logo via `tools/brand/build_icons.py` and regenerate the launcher, notification and in-app marks. Preserve the generator and asset licenses; do not retain ULTRON-PRO artwork as the ULTRON-PRO mark or introduce movie artwork.
6. **Keep the feature architecture and licenses intact.** Do not remove unfamiliar modules, binary AARs, runtime programs, fixtures or notices. Plugins execute with app-level access; sandbox code has a distinct runtime and licensing boundary.
7. **Build validation has environmental prerequisites.** Core requires JDK 17 and Maven access; Android tasks additionally require Android SDK Platform 36 and Build Tools 35.0.0; app packaging cross-compiles Tailscale with Go. Instrumentation tests require a device/emulator. Baseline commands are `tools/check.sh core`, `tools/check.sh cli`, `tools/check.sh app`, and `tools/check.sh relay`.

## Applied ULTRON-PRO foundation

- Imported the complete upstream working tree from commit `fa9e538eb62e421ddf8c5afb06bfe6ad09978461`; only upstream `.git` metadata was excluded. The local Git repository and origin remain `mod-drift/Ultron-Pro`.
- Retained `:core`, `:app`, plugins, companions, sandbox/runtime artifacts, tests, evaluation fixtures, Gradle configuration, local AARs, dependency locks/catalogs, and all root/third-party/license notices. No unfamiliar feature module or dependency was removed.
- Set `applicationId` to `com.ultronpro.app`; retained namespace `com.wangzan101.ultronpro` and every manifest component class name. Updated package-aware CLI defaults, issue/update endpoints, release tooling, dev workflow, and user-facing Android strings. The companion CLI adds `ultron` while retaining `ultronpro` as a compatibility command.
- Replaced the generated launcher, notification, in-app, documentation, and desktop marks with an original obsidian/cyan concentric design. `tools/brand/build_icons.py` now renders PNGs with Python's standard library, so regenerating assets does not require Pillow.
- Updated the central theme palette to obsidian/graphite with electric cyan and subdued amber, and made dark mode the default for new/invalid theme settings; saved user-selected modes remain honored. Light and system-following modes remain available.
- Replaced ULTRON-PRO signing-lineage reuse with a single new ULTRON-PRO release key. Required properties and the per-release certificate fingerprint check are documented in `docs/dev/release.md`; debug builds do not need signing credentials.

## Baseline verification status

- Upstream Go tests passed for `companions/relay` and `companions/tailscale`.
- The Python companion CLI suite passed 117 tests. A separate Feishu test invocation initially did not resolve its package path; rerun it with the companion's documented environment before treating it as validated.
- The original Gradle wrapper could not download Gradle because Java TLS certificate verification failed in this environment. Using a previously downloaded Gradle 8.11.1 distribution then failed plugin resolution (`com.android.application:8.7.3` was unavailable). Android SDK Platform 36 is also absent. Consequently, the original core/app Gradle test tasks and APK build were not established here; these are environment blockers, not passing checks.
- Build prerequisites and reproducible commands are listed in the root README. Device/emulator instrumentation tests require a separate Android runtime.
