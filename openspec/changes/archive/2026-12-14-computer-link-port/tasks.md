## 1. Setup and runtime

- [x] 1.1 `McpSettings`: `port` variable + `setPort()` (1024–65535 verification, disk placement), app single test (save/out-of-bounds/default read, manual old value compatible)
- [x] 1.2 `McpRuntime.setPort()`: write settings + `writeUsbScript()` + `apply()`; `sync()` rebinds when `boundPort != settings.port`
- [x] 1.3 `McpScreen` Advanced Area "Audience Port" Line + Dialogue (default) 8765 Shortcuts + The number of people who have been killed is not a problem.`ComputerAccessUi.onPortChange` Connect

## 2. Copywriting and documentation

- [x] 2.1 string ×10 (port line, dialog title/description/scope prompt/restore default/apply)
- [x] 2.2 Add a sentence in docs/mcp.md (or corresponding paragraph) that the port can be changed

## 3. Verification

- [x] 3.1 `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` All green; i18n verification, updateReadme confirmation
- [x] 3.2 Real machine: change port 9123 → script/`mcp-usb.json`/notification/`curl :9123` full link verification → restore 8765 and verify again; evidence collection `evidence/`
- [ ] 3.3 Submit, Push fork, Build PR Link #392
