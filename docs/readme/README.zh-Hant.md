<!-- translated-from: README.md @ 28c16505dc93 -->

# ULTRON-PRO

ULTRON-PRO is an Android personal AI agent built on an Apache-2.0 licensed Android architecture. This repository preserves its original core, Android integrations, tools, companions, sandbox, tests, and notices while introducing an independent product identity. It does not use film artwork.

The Android application ID is `com.ultronpro.app`. Android manifest component class names and integration contracts are preserved. A previous installation cannot be upgraded in place; permissions, pairings, and supported data must be set up or imported again.

## Architecture and capabilities

- **`:core`** — Kotlin/JVM agent loop, task/tool orchestration, guarded action execution, provider interfaces, memory, knowledge, skills, safety, and storage contracts. Android-specific capabilities are injected through `CapabilityProvider`.
- **`:app`** — Android host, Compose interface, `TaskService`, task registry, platform capability adapters, local persistence, permissions, and approval flows.
- **`plugins/` and `companions/`** — plugin packages, Python CLI/desktop client, Feishu connector, optional Go relay, and the Go Tailscale client packaged with the app.
- **`tools/`, `eval/`, `docs/`** — build/release tooling, evaluation fixtures, and inherited architecture and feature documentation.

The preserved implementation includes `AgentLoop`, `TaskService`, `TaskCenter`, `ToolDispatcher`, `ActionExecutor`, capability/provider boundaries, conversations and tasks, model integrations, memory/knowledge/skills, browser/CDP, Linux sandbox, and phone automation. See the [pre-migration inventory and migration risks](docs/dev/ultron-pro-migration.md) and the inherited [architecture guide](docs/dev/architecture.md).

## Build and test

Use JDK 17, Android SDK Platform 36, Build Tools 35.0.0, and Go for the Tailscale native binary. Set `ANDROID_HOME` (or `ANDROID_SDK_ROOT`); alternatively, put `sdk.dir=/absolute/path/to/Android/Sdk` in the untracked `local.properties`. Gradle downloads the pinned plugins and dependencies on the first build. No signing secrets are needed for debug builds.

```bash
./gradlew :core:test
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
tools/check.sh
```

For a signed release, configure a new ULTRON-PRO signing key in `~/.gradle/gradle.properties`; the signing lineage cannot authorize this new application ID. See [release build and signing setup](docs/dev/release.md). Android instrumentation tests require a connected device or emulator.

## Design and identity

The interface defaults to dark obsidian and graphite surfaces with electric-cyan accents, restrained amber warnings, and original circular launcher artwork. Users can still select light mode or follow the system setting. The empty chat screen shows an animated circular AI core driven by the real task state: idle, listening, thinking, executing, waiting for approval and speaking.

Approval is the default. Payments, calls, outward sends, deletions, app uninstall or data clearing, sensitive data access and permission changes always need user approval, even in autonomous mode. Low-risk actions can run autonomously. Final answers pass through the verification stage and are marked as unverified or unconfirmed when evidence is missing.

## License and attribution

The inherited source is Apache-2.0. Root `LICENSE` and `NOTICE`, `licenses/THIRD_PARTY_NOTICES.md`, companion notices, sandbox licenses, and pinned binary metadata are retained. Individual components and bundled assets may have additional terms; consult their notices before redistribution.

## Built-in knowledge

See README.md for the generated list.

## Supported model providers

See README.md for the generated list.
