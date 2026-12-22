# Computer-link-port verification and forensics (issue #392)

Branch `feat/392-computer-link-port` (based on main `8d61573e`).

## Unit test (all green)

- `:core:test :core:cliTest :app:testDebugUnitTest` passed; i18n verification (2187 resources × 10 languages),
  `updateReadme` (no difference) passes.
- Added use case (`McpSettingsTest`):
  - `portChangePersistsAndReloads`: Change 9123 persistence, reread takes effect, does not affect the switch
  - `portOutsideRangeIsRejected`: 1023/65536/0/-1 throws IllegalArgumentException and does not place the order.
  - `handEditedPortInFileStillRead`: Manually write the port in mcp.json before changing and continue to read it (stock compatible)

## Real device verification (Huawei Mate X2, TET-AN50, 2026-11-08)

- Package: `:app:assemblePerf` arm64 perf package, `adb install -r` covers the installation (0.1.38 → this branch).
- Verify that the full USB computer connection is open (booted via `connect-computer.sh`), i.e. the hot path.

| # | Steps | Result | Evidence |
| --- | --- | --- | --- |
| 1 | Baseline: Default port-led connection | `mcp-usb.json` port 8765，`adb forward tcp:8765` Back `/api/v1/tasks` Return normal | — |
| 2 | Setup, tweak, connect, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, tweak, twet, tweak, twet, twet, ttt, twet, t, twet | Add a new "Audience Port" line to display 8765, with the footnote "port 8765". The phone is closed when restarted | 01-port-row-default.png |
| 3 | Click to open dialogue box | Default (8765) shortcut + Custom input box (number only, 5 bit limit) indicating text full | 02-port-dialog.png |
| 4 | Custom 9123 Apply | Line Value Change 9123；`connect-computer.sh` Content to `tcp:9123`；`mcp-usb.json` It's... `port`/`api_url`/`forward` ♪ All for ♪ 9123;old mouth 8765 Connection refused (hotly re-locked);`adb forward tcp:9123` Back API Normal; Front desk service announcement "passed" USB Connection,Port 9123(Just listening on this machine.)」 | 03-port-changed.png |
| 5 | Restore Default (8765) | Line values back to 8765, script /info/ Notifications back to 8765, API restore available | 04-port-restored.png |

- In the middle of the process 8765, curl failed for a while. The troubleshooting was that `adb forward` on the computer side was lost after the phone locked the screen and returned (`adb forward --list`
  Only 9123, phone-side listening has been going on
  The case is recorded here to avoid miscalculation.
- The screenshot is a ULTRON-PRO home set page, no personal information; it is checked on a peri-studies basis.
- After verification, the USB connection has been closed, all adb forwarding has been cleared, and no status changes will be retained on the phone.
