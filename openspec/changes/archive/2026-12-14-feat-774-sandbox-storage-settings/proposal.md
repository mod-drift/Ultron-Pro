## Why

issue #774 reported three death-written sandbox limits: budget time (PR #780 has been made adjustable slot), workspace (4 GB),
Single upload file volume (200 MiB). The latter two are still written in the `Attachments` constant: Chat attachment / micro-mail image /
The computer task belt file will hit the 200 MiB single file and the 4 GB workspace limit, without any easy access for users, and will only open their eyes
Watching "Upload Failed: Over 200 MiB." Opens these storage limits to the same pattern as long slots in the already integrated sandbox
Sets the slots in the slots.

## What Changes

- Added FeatureFlags key and read: `attachment_max_mb` (gear 200/512/1024/2048, default 200, zero change in inventory behavior),
  `workspace_max_gb` (send to 4/8/16/32, default to 4).
- The single file limit and workspace limit of `Attachments` were changed from object constants to injectable parameters (default = current constants, existing callers and
  Tests without reference are done without change. The slot covers only two devices side import: chat attachments (UltronProApp.importAttachments) and
  (a) Device file import (#800 `DeviceWorkspaceImports`, SAF authorized directory and mobile phone assistant) with each import currently available;
  Computer Transfer (Physical Transfer)`RemoteTaskFiles`/`PhoneTaskFiles`) and Micro-Mercure Level ()`WechatImages` 10 MiBThe blogger says:
  Keep fixed limit (%2)PR #797 review Clear scope decision-making)
- Add two-line single slots (in SandboxBudgetDialog mode) to the Job Runners Page: Single file cap, Workspace cap.
- The failed file for chat "over 200 MiB" was replaced with the actual upper limit value (`chat_attach_too_large` plus placeholder and sync)
  All translated.
- The lower limit of the remaining space of the device `MIN_FREE` (500 MiB) is the device security line and is not open.

## Capabilities

### New Capabilities

- `sandbox-storage-limits`: The upper limit of the size of a single uploaded file and the upper limit of the workspace space can be adjusted by the user according to fixed gears in the settings.
  Default and Existing 200 MiB / 4 GB Consistent; slots limit only chat attachments to device files to import two entry points, computer transfers and micro-infograms
  Maintain a fixed limit and set a written range.

### Modified Capabilities

(N-`sandbox-time-budget` is the last capacity that has been integrated, this time do not move its needs

## Impact

- `app/src/main/java/com/wangzan101/ultronpro/cap/sandbox/Attachments.kt`: constant → inject parameter.
- `app/src/main/java/com/wangzan101/ultronpro/settings/FeatureFlags.kt`: two new keys + gear verification.
- `app/src/main/java/com/wangzan101/ultronpro/UltronProApp.kt`: Chat attachment calling point is connected to FeatureFlags.
- `app/src/main/java/com/wangzan101/ultronpro/task/DeviceWorkspaceImports.kt` (#800 new): injection during construction
  `limits: () -> AttachmentLimits` provider, `copy()` is now being passed on to `Attachments.importOne`;
  `TaskRun.kt` Construct Point Connect FeatureFlagsWe're not gonna get away with this./Computer path unchanged (%2)`WechatImageFiles.kt`、`PhoneTaskFiles.kt`
  @unicable scene: @scmcmc
- `app/src/main/java/com/wangzan101/ultronpro/settings/ui/SettingsSubPages.kt`, `SettingsScreen.kt`: Setting line + gear pop-up window.
- `app/src/main/res/values*/strings_chat.xml`: `chat_attach_too_large` added `%2$s` placeholder, all languages are synchronized.
- `app/src/main/res/values*/strings_settings.xml`: New strings ×12 language.
- Single test: FeatureFlags file analysis, Attachments limit injection (small limit rejection/release after relaxation), copy formatting.
