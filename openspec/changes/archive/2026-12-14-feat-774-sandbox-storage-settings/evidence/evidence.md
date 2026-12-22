# Real machine inspection and evidence collection: sandbox storage gear setting (#774 follow-up)

Equipment: China Mate X2 (TET-AN50, API 31); package: app-debug.apk (this branch is constructed on main 3ad11d66).
Confirm before going through: Unlocked mobile phone, ULTRON-PRO list of items on home page, no running tasks (stopchart 2026-11-22K2KT stays /tmp4KT not in library).

## Timeline (2026-11-22 07:29–07:32)

| Time | Steps | Result |
|---|---|---|
| 07:29 | `adb install -r app-debug.apk` later, set, Zilong, run | New settings for two rows appear: "One upload file cap = 200 MB" "One workspace cap = 4 GB", consistent with default slots |
| 07:30 | Dot "Each Uploader Maximum" | Box window four, 200/512/1024/2048 MB, subtitles to apply and default `02-attachment-dialog-tiers.png` |
| 07:30 | Choose 1024 MB | Line value back "1024 MB" |
| 07:31 | Point "Single Workspace Maximum" | - Four-barrel. - 4/8/16/32.GB. - `04-workspace-dialog-tiers.png` |
| 07:31 | Choose 16 GB | Line value back "16 GB" |
| 07:31 | `run-as … cat shared_prefs/feature_flags.xml` | `attachment_file_limit_mb=1024`, `workspace_limit_gb=16` |
| 07:32 | Recovery of 200 MB / 3KT GB | Line values and prefs return to default (`attachment_file_limit_mb=200`, `workspace_limit_gb=4`) → `06-restored-defaults.png` |

## Conclusion

- There is no change to the default behavior: when not set, the two lines display 200 MB / 4 GB, which is consistent with the existing hard-coded value.
- Slotting selection, line value echo, prefs drop-off, restore default full chain normal (line value is visible by applying prefs behavioral evidence without using a screenshot reading).
- The equipment is a user-day machine, which runs without task during the check-up and does not touch other App.

Local test: `:core:test` 1KT `:app:testDebugUnitTest` 3KT (Go) Green;
`python3 -m unittest discover -s tools/i18n`, `translations.py check` (3916 resource x 12 language),
`test_pull_logs.py`, `:app:assembleDebug`, `:app:compileDebugAndroidTestKotlin` pass.
The equipment is routinely used (connectedDebugAndroidTest) as a standard not running (the barrier-free binding of this machine ROM is hung up and see AGENTS.md).
