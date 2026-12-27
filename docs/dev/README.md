# Development documentation

For anyone who wants to read, change, or contribute to the project. User documentation starts at the [project README](../README.md).

## Read first

| Document | What it covers |
| --- | --- |
| [architecture.md](architecture.md) | Overall structure by code area, with class names and file paths: main loop, tools, phone control, browser, sandbox, computer connections, knowledge and skills |
| [roadmap.md](roadmap.md) | Completed work, planned work, known problems and deferred items |
| [capabilities.md](capabilities.md) | Capability modules (6 sections): phone, web, sandbox, browser, video, subtasks, computer connections |
| [ui.md](ui.md) | UI and visibility (15 sections): themes, navigation, conversation pages, floating capsule, diagnostics, UI language and more |
| [voice-input.md](voice-input.md) | Voice input (16 sections): voice catalog, engine selection, offline recognition |
| [calls.md](calls.md) | AI phone calls and voice calls (19 sections) |

## Writing knowledge and skills

| Document | What it covers |
| --- | --- |
| [knowledge-format.md](knowledge-format.md) ([English](knowledge-format.en.md)) | Format for built-in App knowledge (`APP.md`), web knowledge (`SITE.md`) and skills (`SKILL.md`) |
| [skill-scripts.md](skill-scripts.md) | How to include your own scripts in knowledge and skills for use in the sandbox |

## Topic guides

| Document | What it covers |
| --- | --- |
| [phone-data.md](phone-data.md) | Direct reads: SMS, call log, contacts, calendar, health, settings, switches, App management, notifications, system sounds |
| [main-screen.md](main-screen.md) | Taking over the App on the user's screen and returning it to the user |
| [app-access.md](app-access.md) | App access rules, sharing authorizations, and boundaries for standard phone tools |
| [foldables.md](foldables.md) | Foldable screen layout rules, drag resistance, state continuity and device acceptance |
| [persona.md](persona.md) | Personas (named custom instructions): wording, storage, conversation binding and safety boundaries |
| [account-signin.md](account-signin.md) | Model provider account sign-in design (not API keys) and what is intentionally not done |
| [chatgpt-signin-check.md](chatgpt-signin-check.md) | Checking ChatGPT sign-in on a computer with the same code before using it on the phone |
| [remote-mcp.md](remote-mcp.md) | Remote CLI / MCP deployment, phone authentication and relay semantics; see also the [English deployment instructions](../../companions/relay/README.md) |
| [teach-ultronpro.md](teach-ultronpro.md) | Manually demonstrating tasks to harvest reusable knowledge and skills |
| [anywhere.md](anywhere.md) | Read-only endpoints for the web console: conversation and status contracts, safety boundaries, known limits and authentication |
| [assistant.md](assistant.md) | Default digital assistant: handoff and speech recognition on long-press key calls, system-generated screens and capsule sharing |
| [capsule-controls.md](capsule-controls.md) | Floating capsule: half-round side handle, quick-fix disc, auto-hide in full screen, sector entries and small zoom on conversation pages |
| [model-groups.md](model-groups.md) | Model groups: one group with multiple models, selected by policy with failover |
| [doubao-asr.md](doubao-asr.md) | Doubao speech recognition: certificate configuration, real-time recognition path and cost boundary |
| [live-asr.md](live-asr.md) | Deploying the self-hosted recognition service and connecting it to Alibaba Cloud |
| [wechat-images.md](wechat-images.md) | Receiving and sending images in private chat channels on WeChat |
| [adb-logs.md](adb-logs.md) | Reading full runtime logs from a USB-connected phone with the ULTRON-PRO Logs option |
| [release.md](release.md) | Release process: version bump, signing, publishing to GitHub; release key, certificate and backups |

## Records

One-time records are dated descriptions of a situation and are not updated with the code.

| Document | What it covers |
| --- | --- |
| [remote-device-access-check.md](remote-device-access-check.md) | Remote screen viewing and unlock authentication log (2026-10-31) |
| [flashphone-v1.1.6-v1.1.12.md](flashphone-v1.1.6-v1.1.12.md) | Ported FlashPhone v1.1.6–v1.1.13 call changes (English) |
| [triage-2026-11-18.md](triage-2026-11-18.md) | Remote issue analysis (2026-11-18) |
| [triage-2026-11-29.md](triage-2026-11-29.md) | Open issue review (2026-11-29) |
| [miniapps-acceptance-2026-12-01.md](miniapps-acceptance-2026-12-01.md) | Mini-app acceptance (2026-12-01) |

## Development documentation elsewhere in the repository

- [`eval/README.md`](../../eval/README.md): real-device evaluation.
- [`docs/experience/README.md`](../experience/README.md): project experience — symptoms, mechanisms, and how each class of investigated problem was verified.
- [`tools/sandbox/README.md`](../../tools/sandbox/README.md): rebuilding sandbox native programs and the bundled runtime environment.

The Android application UI is English-only. Multilingual speech recognition and spoken-language settings remain separate and preserved; the voice call language is chosen by the call language tag and the voice catalog, not by the UI language. English and Chinese call personas are supported, with a safe English fallback for missing or unknown language tags; see [calls.md](calls.md) for details.
