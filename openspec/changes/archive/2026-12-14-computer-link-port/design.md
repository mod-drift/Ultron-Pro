# Design: The computer connection port can be customized (issue #392)

## Context

`McpSettings` (mcp.json) has supported `port` (1024-65535, default 8765) when read, but does not write a password; full chain dynamics at running:
- `McpRuntime.startServer` uses `settings.port` to build `RemoteHost` (binding failure throws an exception → `McpServerState.Failed`)
- `sync()` publishes `mcp-usb.json` with the actual bound port when USB is on (same source of `McpUsb.info(port,…)`, `forward` command)
- `writeUsbScript()` uses `settings.port` to generate `connect-computer.sh` (the content contains the port and will only be rewritten when it changes)
- CLI reads the port from `mcp-usb.json` every time, no need to change
- `McpService` notification copy has port, `onStartCommand` is rebuilt every time

## Goals / Non-Goals

**Goals:** The port can be changed in the advanced area, and it will take effect immediately after saving (rebinding/rewriting scripts/republishing/changing notifications); the existing manual configuration is fully compatible.

**Non-Goals:** CLI/Skill side, relay gateway (relay), automatic port change and retry (just report an error and display it when occupied, consistent with the status quo).

## Decisions

1. **`McpSettings.setPort(port: Int)`，`port` From `val` For `@Volatile private var` + getter。**
   Read the validation rule (1024-65535) as it is for silent correction outside setter:`require` - Scope is limited to the UI dialogue box, first stop, and then the storage layer is under. `save()` already writes the `port` field without changing the format.

2. **Retouch port changes `sync()`：`host != null && (hostListen != want || host!!.boundPort != settings.port)` Just... `stopListener()`。**
   `RemoteHost` binds the exact port (occupancy-discard), which is the actual listening port, and is the basis for the change. No additional hostPort fields are included.

3. ** entrance `McpRuntime.setPort(port)` = `settings.setPort` + `writeUsbScript()` + `apply()`
   `apply()` follows the established path for switches: there is a re-start service with →`ensureRunning()` →`onStartCommand` reconstruction notification + `sync()` (tweak + re-issue info); all are closed only with settings and scripts. `writeUsbScript` & so on (the content is not changed).

4. **UI In the "higher" section. USB/) two web switches and port footnotes.**
   Upgrade port footnotes to a pointable "interview port" line + dialogue box: Preset "Default" 8765」+ Number Input (%1)5 In-bit, only number) 1024–65535 .`ComputerAccessUi` Increase `onPortChange: (Int) -> Unit` Pass it to the bottom, with other echoes.

## Risks / Trade-offs

- [Change the port during operation, and the session connected to the computer is disconnected] → This is the purpose of changing the port (change to an available port); `mcp-usb.json` is republished + the script prompts a new `forward` command, and the computer can be reconnected; it is consistent with the destructiveness of changing the token and is less.
- → Thermal retweeting is short-lived, and the change of concern is stopped by /, with the same path; when the binding fails, `McpServerState.Failed` will always show the reasons and the user will be able to change.
- [Two places for scope verification (UI + require)] → The UI is responsible for the experience and storage layer, and the rules have the same source of constants (1024..65535 is already on the reading side).

## Migration Plan

Pure increment: Default behaviour remains unchanged; users who have written `port` manually do as they do. Roll back and return the code, and the old port field code can be read as well.
