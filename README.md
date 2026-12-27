<div align="center">

<img src="docs/media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**An autonomous personal AI agent for Android — operates apps in the background, browses the web, runs Linux tools, answers calls, and respects your approval at every sensitive step.**

[![License](https://img.shields.io/badge/License-Apache_2.0-36D9FF?style=flat-square&labelColor=080B10)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B%20(14%2B%20Recommended)-36D9FF?style=flat-square&labelColor=080B10)](#requirements)
[![Stack](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-36D9FF?style=flat-square&labelColor=080B10)](#architecture)
[![Version](https://img.shields.io/badge/Version-0.1.69--beta-F59E0B?style=flat-square&labelColor=080B10)](app/build.gradle.kts)
[![App ID](https://img.shields.io/badge/App%20ID-com.ultronpro.app-36D9FF?style=flat-square&labelColor=080B10)](#identity--migration)

[How It Works](#how-it-works) · [Capabilities](#capabilities) · [Architecture](#architecture) · [Safety](#safety--verification) · [Companions](#remote-access--companions) · [Build & Test](#build--test) · [Docs](#documentation)

</div>

---

## Overview

Tell **ULTRON-PRO** what you want in plain language and it carries out the work on your phone. It combines a pure-Kotlin agent core (`:core`) with a native Android host (`:app`) that can operate third-party apps on a background virtual display, read and write phone data directly, automate a persistent built-in browser, execute scripts in an on-device arm64 Linux sandbox, handle voice and AI phone calls, and connect to messaging channels or your computer over CLI / MCP.

- **Approval-first by default:** Sensitive actions — payments, calls, outward sends, deletions, uninstalls, clearing app data, sensitive data access, and permission changes — always require your approval, even in autonomous mode.
- **Keep using your phone:** On Android 14+, background virtual screens maintain independent focus so ULTRON-PRO works without interrupting what you're doing.
- **Model-agnostic & local-friendly:** Bring your own API key, local server (Ollama, LM Studio), account sign-in, or custom OpenAI-compatible / Anthropic / Gemini / OpenAI Responses endpoint.
- **No shared relay required:** Messaging channels connect directly with your own account or bot, and remote access works over USB (ADB), Wi-Fi/LAN, Tailscale, or an optional self-hosted Go relay.

---

## How It Works

Every request — whether typed in chat, spoken on a voice call, triggered by a schedule, sent from WeChat/Telegram/Discord/Slack, or dispatched from a computer over CLI/MCP — flows through a single unified task pipeline:

```mermaid
flowchart TD
    subgraph Entry["Entry Points"]
        UI["Chat UI (DeskChatOps)"]
        VC["Voice Call (VoiceDeskBridge)"]
        CH["Channels: WeChat · Telegram · Discord · Slack"]
        TR["Scheduled & Conditional Triggers"]
        PC["Computer: CLI / MCP"]
    end

    UI --> FD["FrontDesk\n(conversation routing & replies)"]
    VC --> FD
    FD --> DTP["DeskTaskPort"]

    CH --> TS["TaskService & TaskCenter\n(concurrency limits · queues · RunStore · Outbox)"]
    TR --> TS
    PC --> TS
    DTP --> TS

    TS --> RUN["TaskRun\n(assembles capabilities & launches loop)"]
    RUN --> LOOP["AgentLoop\n(ModelCaller · ContextBuilder · ContextCompressor · TurnPolicy · StopRules)"]
    INBOX["RunInbox\n(live steer · redirect · answer · confirm · hand back · cancel)"] --> LOOP

    LOOP --> TD["ToolDispatcher → ActionExecutor\n(single guarded execution gate)"]
    TD --> CAP["CapabilityProvider Boundary"]

    subgraph Caps["Platform & Remote Capabilities"]
        PH["phone\n(virtual screen · a11y · OCR · vision)"]
        PD["phonedata\n(SMS · contacts · calendar · toggles)"]
        WB["web\n(WebView / CDP browser)"]
        SB["sandbox\n(arm64 Linux · Python · Node · shell)"]
        CA["calls & audio\n(AI calls · STT · TTS)"]
        MC["mcp\n(external tool servers)"]
    end

    CAP --> PH
    CAP --> PD
    CAP --> WB
    CAP --> SB
    CAP --> CA
    CAP --> MC

    LOOP --> VER["Verification & Source Check"]
    VER --> OUT["Outbox\n(Pending → Attempting → Delivered / Uncertain)"]
```

### Runtime highlights

- **One run per conversation, parallel across conversations:** `TaskCenter` lets different conversations run concurrently (capped by `TaskCapacity` and phone-screen seats), persisting state atomically while queuing excess runs FIFO.
- **Live steering without losing work:** Messages sent mid-task enter `RunInbox` as steers/redirects. Unconsumed steers can be withdrawn or edited before the model picks them up, and any interrupted streamed reply is preserved in context so the model sees exactly what you saw.
- **Reliable delivery (`Outbox`):** Outbound results, questions, and notifications are recorded with durable delivery states (`Pending` → `Attempting` → `Delivered` / `Failed` / `Uncertain`) so unknown-outcome sends are never blindly duplicated.
- **Stop with context:** Pressing Stop ends the run immediately (cancelling subtasks too) and appends a concise wrap-up of what was done, what was seen, how many outward actions occurred, and what remains — so saying *"continue"* picks up where it left off.

---

## Capabilities

| Area | What it does |
|---|---|
| **Background Phone Control** | Operates installed Android apps on a background virtual display using accessibility trees, bundled OCR, and optional vision models. Supports splash-ad skipping, *"do this on this page"* handoff, and clean takeover for logins, verification codes, and payments. |
| **Direct Phone Data** | Reads/writes SMS (including OTPs), contacts, call logs, calendar, health data, photos, files, notifications, clipboard, location, and system toggles (Wi-Fi, Bluetooth, mobile data, DND) through the built-in helper when permissions are granted. |
| **Built-in Browser** | Runs a persistent-login background WebView/CDP browser in desktop mode with real click/input automation, pacing, downloads/uploads, and anti-bot block detection that hands back to you instead of forcing through. |
| **Linux Sandbox (`arm64`)** | Gives each conversation an isolated workspace with Python, Node.js, and shell commands, an interactive user terminal, Android share-sheet ingestion, workspace cleanup, and network/proxy controls. |
| **Floating Capsule & Screen Context** | Edge capsule shows live task progress, orange reminders when input is needed, and a radial shortcut arc (*Ask about this screen*, region capture with mosaic/annotations, *Talk*, *Type*, *Saved tasks*, *Hide*). |
| **Voice & AI Phone Calls** | Hold-to-talk (system ASR, provider STT, or offline `sherpa-onnx` voice packs), streaming read-aloud TTS, in-app voice calls, and AI phone calls (Standard STT → LLM → TTS or Realtime voice models) with auto-answer rules, call templates, and post-call summaries/drafts. |
| **Mini Apps** | Generates lightweight local tools backed by SQLite with version history, undoable actions, data sources (scheduled, web condition, notifications), capsule/home-screen pinning, and shareable export/import packages. |
| **Memory, Skills & Plugins** | Explicit local memory (*About you*, *Preferences*, *How-tos*), trial-to-promoted skills, record-by-doing (*Teach ULTRON-PRO*), GitHub/URL/text skill import, and zip plugins with optional script tools and environment variables. |
| **Scheduled & Conditional Tasks** | Time-based and condition-based triggers (including comparisons against the last triggered value), multi-time daily/weekly schedules, run history, and cloneable tasks. |
| **Messaging Channels** | Direct WeChat (QR link), Telegram, Discord, and Slack bot integrations with private-chat owner pairing, optional group `@mention` policies, and per-channel remote unlock checks. |
| **Notification Digests** | Opt-in encrypted reading of selected app notifications to surface important alerts and build daily/weekly/monthly digests under a dedicated daily token cap. |
| **Model Groups & Failover** | Combine models across providers with *Switch in order*, *Rotate by conversation*, or *Fastest recently* strategies, plus per-chat model and thinking-effort overrides. |
| **Traceability & Export** | Step-by-step run records, source verification, latency/token summaries, daily usage breakdown, and redacted conversation export to Markdown, JSON, HTML, or PDF. |

For the full user walkthrough of every feature, see [`docs/features.en.md`](docs/features.en.md).

---

## Architecture

ULTRON-PRO splits its codebase into two Gradle modules plus standalone companions and tooling:

```
Ultron-Pro/
├── core/                   # Pure Kotlin/JVM agent engine (no Android dependency)
│   ├── agent/              # AgentLoop, ContextBuilder, ContextCompressor, TurnPolicy, StopRules
│   ├── run/                # Run contracts, RunInbox, RunStore, Outbox, subtasks, tracing
│   ├── tool/ action/       # ToolDispatcher, ActionExecutor (single execution gate)
│   ├── cap/ capability/    # CapabilityProvider boundary & protocol clients
│   ├── frontdesk/          # Conversational FrontDesk, DeskTaskPort, task routing
│   ├── safety/             # Confirmation gates, irreversible action detection, verification
│   ├── screen/             # UI state, observation, vision, screen maps
│   ├── learn/              # Memory, knowledge, skills, teach, replay
│   ├── miniapp/ trigger/   # Mini-app runtime contracts & scheduled/conditional triggers
│   ├── mcp/ remote/        # JSON-RPC MCP adapter & remote HTTP/task interfaces
│   └── src/main/resources/ # Built-in app/site knowledge, skills, and prompts
├── app/                    # Android host (Kotlin + Jetpack Compose + Material 3)
│   ├── ui/ chat/           # Main UI, themed surfaces, animated AI core, DeskChatOps
│   ├── task/ frontdesk/    # TaskService, TaskCenter, TaskRun, persistent queues/stores
│   ├── cap/ device/        # Android capability adapters (phone, web, sandbox, phonedata)
│   ├── calls/ voice/       # AI phone calls, VoiceDeskBridge, STT/TTS, offline voice packs
│   ├── wechat/ telegram/   # Direct messaging channels + shared channel/ keep-alive layer
│   │   discord/ slack/
│   ├── miniapp/ capsule/   # SQLite mini-app host, floating capsule, assistant panel
│   ├── settings/ backup/   # Provider presets, FeatureFlags, encrypted backup/restore
│   └── mcp/ plugin/        # MCP server/client, plugin installation & terminal hub
├── companions/             # Optional standalone programs (outside APK, except tailscale)
│   ├── ultronpro/          # Python CLI + Agent Skill
│   ├── ultronpro-feishu/   # Feishu bot connector
│   ├── tailscale/          # Go Tailscale client packaged into arm64 APK builds
│   └── relay/              # Optional self-hosted Go WSS remote gateway
├── plugins/                # Bundled & example plugin packages
├── eval/                   # On-device & web evaluation task fixtures
├── tools/                  # Build, i18n, MCP catalog, sandbox runtime, and release scripts
└── docs/                   # User guides, architecture, migration & design docs
```

Strict package dependency rules inside `:core` (capabilities cannot depend on each other; core never imports concrete capabilities; tool engines stay decoupled from UI state) are enforced automatically by `PackageDependencyTest`. See [`docs/dev/architecture.md`](docs/dev/architecture.md) for the deep dive.

---

## Remote Access & Companions

| Component | Path | Purpose |
|---|---|---|
| **CLI & Agent Skill** | [`companions/ultronpro/`](companions/ultronpro/) | Python CLI (`ultronpro`) and self-contained Skill so computer AI agents can submit tasks, inspect progress, answer questions, and steer runs. |
| **MCP Integration** | [`docs/mcp.en.md`](docs/mcp.en.md) | Connect MCP clients over USB (ADB forwarding + token auth), Wi-Fi/LAN, Tailscale, or a self-hosted relay. |
| **Tailscale Client** | [`companions/tailscale/`](companions/tailscale/) | Go subprocess packaged as a native library in arm64 builds for serverless private remote access. |
| **Self-Hosted Relay** | [`companions/relay/`](companions/relay/) | Optional single-user Go WSS gateway with Docker/Caddy/Nginx deployment templates. |
| **Feishu Connector** | [`companions/ultronpro-feishu/`](companions/ultronpro-feishu/) | Companion connector for linking a Feishu bot to private-message tasks and results. |

> **Install with a computer AI agent:** Connect your phone over USB with USB debugging enabled and point your agent at [`docs/install-with-agent.en.md`](docs/install-with-agent.en.md). API keys are entered directly on the phone and never pass through the agent.

---

## Safety & Verification

- **Ask mode (default):** Ordinary screen actions run normally, while risky steps pause for confirmation.
- **Autonomous mode:** Skips step-by-step prompts for routine actions, **but mandatory approvals always remain active.**

| Action category | Approval required? |
|---|---|
| Reading screens, browsing, sandbox analysis, routine navigation | No (Autonomous) / Ordinary flow (Ask) |
| Payments & purchases | **Always ask** |
| Phone calls & outward sends (messages, posts, emails) | **Always ask** |
| Deletions, app uninstalls, or clearing app data | **Always ask** |
| Sensitive data access & permission changes | **Always ask** |
| Logins, verification codes, CAPTCHAs | **Handed to user takeover** |

Final answers pass through a verification stage that checks sources (pages read, screenshots, tool outputs) and explicitly flags claims as unverified or unconfirmed when evidence is missing.

---

## Requirements

| Use case | Requirement |
|---|---|
| Chat, web browsing & file tasks | Android 10 or later (API 29+) |
| Phone app control | Android 12+ (wireless debugging paired once or USB helper); **Android 14+ recommended** for independent background focus and parallel phone tasks |
| Linux sandbox & offline ASR | `arm64-v8a` device (app still installs cleanly on other ABIs) |
| Language model | Any model supporting tool calling (API key, local server, or account sign-in) |

---

## Build & Test

### Prerequisites

- **JDK 17**
- **Android SDK** — Platform `36`, Build Tools `35.0.0` (configure `ANDROID_HOME` / `ANDROID_SDK_ROOT`, or add `sdk.dir=/absolute/path/to/Android/Sdk` to untracked `local.properties`)
- **Go** (for building the packaged Tailscale native binary in `companions/tailscale/`)

### Commands

```bash
# Run pure-Kotlin core unit tests (including architecture & docs consistency checks)
./gradlew :core:test

# Run Android unit tests
./gradlew :app:testDebugUnitTest

# Build debug APK (no signing secrets required)
./gradlew :app:assembleDebug

# Run repository checks
tools/check.sh
```

For signed release builds (using your own ULTRON-PRO keystore in `~/.gradle/gradle.properties`), see [`docs/dev/release.md`](docs/dev/release.md). On-device instrumentation tests require a connected Android device or emulator.

---

## Design & Identity

ULTRON-PRO defaults to dark obsidian (`#080B10`) and graphite surfaces with electric-cyan accents (`#36D9FF`), restrained amber warnings, and original circular core artwork — with light mode and system-follow options available. On an empty conversation, an animated circular AI core reflects real task state: **idle**, **listening**, **thinking**, **executing**, **waiting for approval**, and **speaking**.

### Identity & migration

The Android application ID is `com.ultronpro.app`, with preserved manifest component class names and integration contracts. Because this is an independent application ID, a previous installation cannot be upgraded in place — permissions, pairings, and supported data must be configured or imported again. See [`docs/dev/ultron-pro-migration.md`](docs/dev/ultron-pro-migration.md).

---

## Built-in Knowledge & Model Providers

<details>
<summary><strong>View built-in app, website & how-to knowledge</strong></summary>

<!-- generated:knowledge:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
| Category | Built in |
|---|---|
| **Apps** | Alibaba, Alipay, Amazon, Android settings, Baidu, The Hundred Families are called 'Baijia', Bilibili, BOSS Zhipin, ChatGPT, Chrome, Obtained, Dianping, Discord, TikTok, A letter was sent by air, GitHub, Gmail, Google Calendar, Google Maps, Instagram, JD.com, Immediately, Quick, LinkedIn, Meituan, Meituan Waimai, Netflix, Pinduoduo, QQ, QQ Mailbox, QQ Music, Reddit, Slack, Spotify, Taobao, Telegram, TikTok, Today's Headlines, Uber, Uber Eats, WeChat, Weibo, WhatsApp, X, Idle fish, Little black box, Xiaohongshu, YouTube, Zhihu |
| **Websites** | Railway 12306, 1688, Amazon, Search on Baidu, Bilibili, Google Calendar, Ctrip travel, Dianping, Douban, TikTok, GitHub, Instagram, JD.com, Gmail, Google Maps, Meituan, Taobao, Telegram, Baidu Tieba, Baidu trending search, Weibo, Sogou WeChat, WhatsApp, Xiaohongshu, The cosmos, QQ Music, YouTube, Zhihu, BOSS Zhipin |
| **How-to skills** | The app comes with built-in functions, Change ULTRON-PRO's own settings, Organize the content into text, Processing PDF documents, Find out one thing, Messages and mail, Make small apps, Write skills |
<!-- generated:knowledge:end -->

</details>

<details>
<summary><strong>View supported model provider presets</strong></summary>

<!-- generated:providers:start -->
<!-- Generated by ./gradlew updateReadme; do not edit by hand -->
Presets for DeepSeek, Qwen, Alibaba Cloud Bailian Token Plan, Kimi, Zhipu, Zhipu Coding Plan, SiliconFlow, Volcengine Ark, Volcengine Ark Coding Plan, Volcengine Ark Agent Plan, MiniMax, StepFun, Tencent Hunyuan, Baidu Qianfan, OpenRouter, OpenCode Go, Anthropic, Gemini, OpenAI, xAI, Mistral, Groq, Cloudflare Workers AI, Ollama, LM Studio and more; for any other provider pick Custom (Custom), which takes any OpenAI-compatible, Anthropic, Gemini or OpenAI Responses endpoint.
<!-- generated:providers:end -->

</details>

---

## Documentation

| Category | Guide |
|---|---|
| **Getting started** | [Models & sign-in](docs/models.en.md) · [Phone control setup](docs/setup-guide.en.md) · [Autonomous & Ask modes](docs/modes.en.md) |
| **Using ULTRON-PRO** | [Features in detail](docs/features.en.md) · [Backup & data](docs/backup-export-import.en.md) · [FAQ](docs/faq.en.md) · [Disclaimer & privacy](docs/disclaimer.en.md) |
| **Remote & channels** | [Computer overview](docs/computer.en.md) · [CLI / Skill install](docs/computer-install.en.md) · [CLI reference](docs/cli.en.md) · [MCP access](docs/mcp.en.md) · [Messaging channels](docs/channels.en.md) · [Feishu bot](docs/feishu.en.md) |
| **Development** | [Architecture guide](docs/dev/architecture.md) · [Release & signing](docs/dev/release.md) · [Migration inventory](docs/dev/ultron-pro-migration.md) · [Sandbox build notes](tools/sandbox/README.md) |

---

## License & Attribution

Licensed under the **Apache License 2.0**. Root [`LICENSE`](LICENSE), [`NOTICE`](NOTICE), [`licenses/THIRD_PARTY_NOTICES.md`](licenses/THIRD_PARTY_NOTICES.md), companion notices, sandbox licenses, and pinned binary metadata are retained. Individual components and bundled assets may carry additional terms; consult their notices before redistribution.
