# Design: Output percent sign decoding of reference link targets

## Context

- Output reference link: `MarkdownModel.workspaceRefs` (commonmark-java traverses Link/Image target) →
  `outputRefsParsed` (`SandboxPaths.normalize` filtering across) → `AttachmentMessage.Item(path)` →
  / thumbnail (`AttachImage.Sent` →`AttachFiles.relative`+ File Gate)
  (`AttachFiles.openSent` same gate).
- Empirical (native JDK + project using commonmark-java 0.30.1): `[x](/workspace/my%20file.csv)`
  destination returns as it is, `my%20file.csv`, `[](<...>)` returns as it is - the decipher does not decode,
  The application layer is used for whatever it takes. The current code is not decoded, and the encoded target does not match the real filename.
- Warehouse precedent: `ProxyAddress.decodeCredential` uses `URLDecoder.decode(v.replace("+", "%2B"),
  "UTF-8")`；`WebUrlPolicy`/`SearchEngine` Use `runCatching { URLDecoder.decode(...) }` Mistake.

## Goals / Non-Goals

**Goals:**
- The model can display the correct file name and click on it when escaping references such as `%20` and `%E6%8A%A5` written according to the CommonMark/URL convention.
  Thumbnails can be loaded.
- The sequence of literal `+` and illegal literal `%` in the file name will not be destroyed.

**Non-Goals:**
- Do not change the path resolution of `openSent`/thumbnails (they already get the final path, no need for double candidate fallback).
- Do not process the `/opt/ultronpro/skills` reference to unopenable boundaries (other thing, this change is not touched).

## Decisions

1. ** decoded points are located at the `workspaceRefs` extraction point of ** (not `outputRefsParsed` or downstream).
   Reason: Single caller (`WorkspaceRef.kt`), a decoding of the entire chain (name, classification, thumbnail, open)
   Get the right path; and re-number it after decoded, `a%20b` and `a b` will not double count two cards.
2. ** pre-replaced with `java.net.URLDecoder` + `+`. Failed to retain the original string **, following the `ProxyAddress` precedent:
   `runCatching { URLDecoder.decode(dest.replace("+", "%2B"), "UTF-8") }.getOrDefault(dest)`。
   - `+` must be protected: the file name can contain the literal `+`, which will be treated as a space by URLDecoder.
   - Failure (Illegal `%` sequence throws IllegalArgumentException) Keep the original string: the file name contains `%` (such as
     `100%.csv` is still available for nudity reference in `[](<...>)` and will not be discarded in its entirety.
3. ** decoded before `SandboxPaths.normalize`**: `%2F` deciphered that `/` would be standardized by path separator and still
   Circle in `/workspace`, no new side across the border.
4. ** main answer wired to `StatusCard`**:`Done` answers and
   `Cancelled`'s accounts (summary) are "soft text" under `MarkdownText`, in the operating area
   （`ReplyActions`) Draw `OutputRefs`Light a photo. `FinishedReply` It's...
   `AttachFiles.openSent`+ failed. `conversationId` as new `StatusCard` entrants
   `exchange()` is imported (where the value already exists). `Failed.reason` is the reason for failure, not the answer, not the answer;
   The current draft (`DraftText`) is not answered (`FinishedReply` is also only painted after the speech).
   Precedents for testing caliber photo-maintenance function (7edc0747): Decoding layer JVM monometry + real-time check-up, rendering layer undignified
   Compose test.

## Risks / Trade-offs

- [Literal `%20` file name with `<>` naked reference will be misinterpreted as a space] → Accept: `%` in the link target is semantically correct according to URI
  Transpose (same as browser); Models generate a written `%` filename much less likely than the rule-coded space in /.
  The boundary is recorded in the design and test.
- [After decoding `Item.path` has changed, will the old card rendered in the historical session become invalid] → The old card is from the old version rendering, which is
  The same flaw (can't be opened); the re-scratching after decoded is not open, but rather it is open and it does not turn back.

## Migration Plan

+ single measure; no data migration. Return roll-back returns one `workspaceRefs`.

## Open Questions

(none)
