# The computer connection port can be customized (issue #392)

## Why

System service occupancy for selected mobile phones 8765 Port,ULTRON-PRO Computer connection (in millions of US dollars)MCP/CLICould not be used if binding failed ()issue #392. Set up storage `McpSettings` It's actually supported. `port` Fields (read and verify) 1024–65535Default 8765) run-time full-link (service binding,`mcp-usb.json` Connect information,`connect-computer.sh``adb forward` Caution,CLI The dynamic reading port) has been removed from this value - only without writing: no setter, No Settings UII'll just fill this last ring.

## What Changes

- Sets the › connection computer Advanced Adds a new " listening port" line: Click on the dialogue box editor (1024-65535, restores the default KK2KT shortcut) to save it.
- After saving: the listening service is hot-rebounded according to the new port (both USB and network methods are included); `connect-computer.sh` is rewritten according to the new port; `mcp-usb.json` is republished when USB is on; the port in the foreground service notification is updated synchronously.
- Port verification follows the existing rules on the reading side (1024–65535); illegal input is blocked in the dialog box and will not be placed on the disk.
- Documents (docs/mcp.md, etc.) add that the port can be changed in the settings.

Do not: CLI/Skill side change (`ultronpro` command has been read dynamically from `mcp-usb.json`); relay gateway (relay, public network deployed, not related to local mobile phone port).

## Capabilities

### New Capabilities
- `computer-link-port`: Computer connection listening port settings, hot rebinding and script/information release linkage.

### Modified Capabilities

(No existing specs.)

## Impact

- `:app`
  - `settings/McpSettings.kt`: `port` is writable (`setPort`, range verification, disk placement)
  - `mcp/McpRuntime.kt`: `setPort()` (write settings + rewrite USB script + `apply()`); `sync()` rebinds the listener when the port changes
  - `mcp/ui/McpScreen.kt`: Advanced Area "Audience Port" line + Edit Dialogue (`ComputerAccessUi` Add `onPortChange`)
  - `res/values*/strings_mcp*.xml` (10 languages)
- `docs/mcp.md` (or corresponding paragraph in computer.md): one sentence
- Single test: McpSettings port access/verification (app); `McpUsb` If there is already a port transparent transmission test, add the script to include the assertion of the new port (core)
