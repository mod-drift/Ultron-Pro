# design: Adjustable sandbox storage limit (follow-up to #774)

## Context

PR #780 has accumulated the time of sandbox commands into a " Job Run" page in a slot-select mode:
FeatureFlags New Key (value in slot only, default for dropout of slot) → Call on point read flags overwrite →
Sets the page slot bullet window (`SandboxBudgetDialog` mode) for a new string x 12 language.
This time, two death limits were created for #774:

- Single file 200 MiB: `Attachments.MAX_BYTES`, checked when accumulating block by block in `copyOne`;
- Workspace 4 GB: `Attachments.WORKSPACE_MAX`, in `roomFailure` (chat attachments) and
  `WechatImageFiles`/`PhoneTaskFiles` with its room check match.

All three import paths are remitted. `Attachments.importInto` / `Attachments.withTaskFiles`。

## Goals / Non-Goals

**Goals**
- The two limits are adjustable by gear, and the default behavior is consistent with the status quo byte by byte (not set = 200 MiB / 4 GB).
- The stall covers the import of chat attachments and device files (`DeviceWorkspaceImports` of #800: SAF authorization directory + mobile assistant),
  The current slot (not a tectonic snapshot) is imported every time you enter.
- The over-limit prompt contains the actual gear value, no longer hard-coding 200 MiB.

**Non-Goals**
- Computer Transfer (fixed workspace check for `MAX_BYTES` 3KT MiB, app `PhoneTaskFiles`)
  No slots - no interfaces on the side of the computer to which the CLI belongs, the separation of the limits on both sides is misleading; fixed and written into the settings (PR #797K3KT).
- WeChat images are not connected to the file level - the protocol layer `WechatImages.MAX_BYTES` (10 MiB) takes effect independently in the download/verification stage, and the entire section
  The memory of `ByteArray` is also not suitable for release to hundreds of MB; room checks on app side keep `WORKSPACE_MAX` fixed.
- Security line `MIN_FREE` for remaining space on immobile devices (500 MiB, device security).
- Upload staging without using the browser `UploadStaging` (web automation domain, another story), sharing limit
  `ShareRules.MAX_BYTES` / `SHARE_MAX_BYTES` (sandbox user exported, for use in the prevention of dementia),
  `AttachSources.MAX_BYTES` (UI decoded cache, non-user contract).
- No custom value input is required, only the gear level (consistent with the gear level convention of task steps/duration/token budget).

## Decisions

1. ** limit injects a small value object without dissipation. **
   `Attachments` Riga `data class AttachmentLimits(val maxFileBytes: Long, val workspaceMaxBytes: Long)`
   . `importInto`/`withTaskFiles`/`roomFailure`KTK+
   `limits: AttachmentLimits = AttachmentLimits.DEFAULT` parameter.
   Alternative (two Long parameters per method) to be three layers in a chain of `withTaskFiles`, reading tired;
   The alternative (to turn Attachments into a class with a state) is too big. Constant body is kept--
   The current references for `MIN_FREE`, test and WechatImageFiles/PhoneTaskFiles continue to be used.

2. ** slot extraction value: single file 200/512/1024/2048K2KT, workspace 4/8/16/32 GB. **
   Like the long slot, "Default doubles the first tranche up." 32 GB top: rootfs shares with all workspaces
   Cellular user partitions, with easy access to the system; single file 2 GiB cap: big enough to guide users away
   Computer connection to / file manager, chat attachment channel is not suitable for carrying GB.
   prefs saves MB numbers (`attachment_max_mb`) and GB numbers (`workspace_max_gb`), and the number of `workspace_max_gb`s is a very small number of people who are not allowed to use the `workspace_max_gb`s
   When reading `takeIf { it in Trail } ?: Default`— with `sandboxBudgetMinutes` Same defense.

3. ** Sets the entry for "Pilot Run" page (DuringWorkScreen), which is a long slot immediately below the sandbox
   #774 user view is a group of three items of Sandbox Limit (/ space / file) long since
   DuringWorkScreen; remove and break up. UI copying `SandboxBudgetDialog` (single slot,
   No " unlimited " . Show values to re-format the existing capacity of `SandboxCopy.size`.

4. ** hyper-scaling: `chat_attach_too_large` plus `%2$s` (actual slotting value), rendering point take
   Current slot formatting. ** rendering point (ChatScreen)
   Branch) already has context, read FeatureFlags format only; no
   bytes in `AttachmentFailure` (cause number of entries is mapd by ChatViewModel, extension model)
   . The slot is read by SharedPreferences at a time, which is low-frequency, non-performance.

5. ** connection point: two entry points, slots are now taken
   Injection during `UltronProApp.importAttachments` (Chat Attachment) and `TaskRun` construction of `DeviceWorkspaceImports`
   `limits: () -> AttachmentLimits` provider, `copy()` is now transferred to `Attachments.importOne` at each import
   (#800 to bring the device in, SAF `fromFolder` shares with an assistant `fromHelper`, one connection to two paths.
   The wi-fi path is not connected to the computer (see Non-Goals). The change is immediately effective (the next import is new) - storage limit is not available
   The question of consistency in "work in progress" is instantaneous.

## Risks / Trade-offs

- →`MIN_FREE` 500 MiB security line at copyOne per 16 MiB
  One review, independent of the slotting, and kept to the bottom.
- [Change `chat_attach_too_large` to add placeholder and miss a certain language] → Parity of `tools/i18n`
  Check Red, CI block.
- • Set a subtitle to "Exit only chat attachments and device files; micro-credit / computers keep fixed limits";
  `DeviceWorkspaceImportsTest` asserts that provider is now taken in turn (effective with the retrofitting of the example, pre-regression into a tectonic snapshot).

## Migration Plan

Add a new prefs key, default = currently in, no migration; roll back = delete settings line (the remaining key in prefs is unread).

## Open Questions

None - Slotting collection and entry position follows the #780 model that has been accepted by the maintainer.
