## 1. Fix

- [x] 1.1 `MarkdownModel.workspaceRefs`: Extract the Link/Image target and follow the `ProxyAddress` precedent
  Decoded as percentage of tolerance (%)`+` Replace with `%2B`、`runCatching` Failed to keep the string) decoded and re-returned
- [x] 1.2 Confirm that `WorkspaceRef.outputRefsParsed` does not need to be changed (normalize filtering is still checked after decoding
  `..` and Transboundary)

## 2. Test

- [x] 2.1 `MarkdownModelTest`: `%20`, Chinese `%E6%8A%A5`, literal `+`, illegal `%` sequence,
  `<>` nudity unaffected. `%2F` decoded and is still surrounded by normalize
- [x] 2.2 `WorkspaceRefTest`: The `Item.path` parsed from the encoding reference is the decoding path and the photo classification is correct.
  Cross-border code references (e.g. `%2E%2E`) discarded
- [x] 2.3 Run `:app:testDebugUnitTest` related filtering and `:core:test` in full to confirm that there is no regression

## 3. Main answer wiring (real machine inspection found: Done/Cancelled does not render reference cards)

- [x] 3.1 `StatusCard` adds `conversationId` parameter (passed in when `exchange()` is called), `Done`’s answer
  summary with `Cancelled` under `MarkdownText`, `ReplyActions` on `OutputRefs`,
  `openSent`+ failed with a click on `FinishedReply`
- [x] 3.2 Re-test of the reinstalled and repaired version of the real machine: the task answer contains `%20`/`%E6`. When quoting, the card appears, the name is decoded, and it can be opened by clicking on it.
  - I'm gonna take a forensics

## 4. Delivery

- [ ] 4.1 Submit (Chinese submission information), push branch `fix/workspace-ref-percent-decode`, establish PR association
  Output citation functional background, text with a single test result and a statement of the evidence of commonmark 0.30.1 behaviour
- [ ] 4.2 etc. CI four groups (app/core/cli/relay) are all green; real machine walk-through and evidence collection are stored in `evidence/` and PR is added
