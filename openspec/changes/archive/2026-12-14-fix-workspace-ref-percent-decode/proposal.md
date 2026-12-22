# Proposal: The `/workspace` link target referenced by the output cannot be decoded if it is escaped with a percent sign.

## Why

main `b63f358d` (output quote, not published with version) has two gaps, and the real machine (PR #748) has hit the following:

1. **'s main answer is that **: `OutputRefs` is not even republished on the quoted card, but only on the plugin reply (`FinishedReply`)
   Mission answer (`ExchangeStatus.Done`) and stop (`Cancelled.summary`) only
   `MarkdownText`, the hint of `6e927608`, was that it was said to the mission sandbox that "the outcome document was delivered with Markdown quotes" and that the result document was not a reference to the Markdown
   Models are done, and users do not see cards. Go check: Task answer contains
   `![…](/workspace/%E6%8A%A5%E5%91%8A.png)` with `[my report.csv](/workspace/my%20report.csv)`,
   The interface is only inline text, with no thumbnails, no file cards.
2. ** Link Target Percentage Number is not decoded to **:`MarkdownModel.workspaceRefs` against Markdown Link to / Photo Target
   No percentage decode (commonmark-java 0.30.1 actually returns `my%20file.csv`, `%E6%8A%A5%E5%91%8A.png`).
   The model must write to `%20` when using the file name with the space in the CommonMark rule (the naked space is illegal in the `[](...)` target)
   The Chinese file name is often used to be used to referencing a `%E6%8A%A5` - these references are coded by name even if they are rendered
   The card, which opens the file gate and cannot be found by the text path, must be "No file exists"; the thumbnails are empty. Fix them before they are released.

## What Changes

- `StatusCard` (`ChatScreen`) supplements `OutputRefs`: `Done` answer, `Cancelled` explanation (summary)
  Rendering reference cards below `MarkdownText`, clicking existing `AttachFiles.openSent` (photo `FinishedReply`)
  Looks like `conversationId` as new in.
- `MarkdownModel.workspaceRefs` The extracted link/image target is first **percent-tolerant decoding** (`%HH` according to UTF-8
  Unsolved; illegally transliterated as it is) and then re-introduced and followed up `SandboxPaths.normalize` Filter.
- Decoding follows the existing precedent in the warehouse (`ProxyAddress.decodeCredential`): replace `+` before `URLDecoder` with
  `%2B`, the script of a file name is not allowed to be converted to spaces; the original string is maintained when decoded abnormally (the font `%` filename is still available)
  `[](<...>)` nudist.
- Added `MarkdownModelTest` (decoded shape) and `WorkspaceRefTest` (decoded path into `Item.path`, photo
  The classification is correct; the connection is based on the maintenance test calibration of the function (desolation layer monometric + real machine check).

## Capabilities

### New Capabilities
- `workspace-ref-parsing`: `/workspace` output reference extraction and pre-rendering parsing in the answer (including percent sign escaping)
  Decoding syntax, filtering across borders.

### Modified Capabilities

(N-This feature has just landed in main and no corresponding specification exists under openspec/specs

## Impact

- `app/src/main/java/com/wangzan101/ultronpro/ui/MarkdownModel.kt` (workspaceRefs, about +10 lines)
- `app/src/test/.../MarkdownModelTest.kt`, `WorkspaceRefTest.kt` (new use case)
- Downstream `WorkspaceRef.kt`/`ChatAttachments.kt`/`AttachSources.openSent` does not need to be changed, after getting the decoding
  path is to restore display and open.
