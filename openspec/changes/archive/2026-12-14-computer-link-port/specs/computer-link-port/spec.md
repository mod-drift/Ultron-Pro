## ADDED Requirements

### Requirement: Users can customize the listening port for computer connection
Sets the › connection computer Advanced SHALL to provide the "hearing port" editing portal, allowing the port to be changed to the integer between 1024-65535 (default 8765 recoverable by one key). Illegally enter SHALL to stop in the dialogue box and not write to store.

#### Scenario: Modify the port and take effect immediately
- **WHEN** The computer connection (either USB or network) is open and the user changed the port from 8765 to 9123
- **THEN** The service re-listens on the new port; `connect-computer.sh` is rewritten to forward 9123; the USB connection information file `mcp-usb.json` is re-published (`port`/`api_url`/`forward` are all new ports); the foreground service notification is displayed 9123

#### Scenario: Port not changed while listening
- **WHEN** The computer connection is closed and the user changes the port.
- **THEN** Save the settings and rewrite the script according to the new port; next time you open the connection, use the new port to listen directly

#### Scenario: Illegal port rejected
- **WHEN** The user enters 80 or 70000 or non-number in the dialog box
- **THEN** The apply button is unavailable and prompts the range; the settings are not saved.

### Requirement: Port reading is compatible with inventory behavior
All SHALLs without customisation remain status: Default 8765; valid `port` fields written in `mcp.json` (had previously only been manually edited) continue to read and listen to it.

#### Scenario: Custom port in old settings file
- **WHEN** `"port": 9123` has been manually written in `mcp.json`
- **THEN** The interface displays 9123 and monitors 9123, which is the same as before the change.
