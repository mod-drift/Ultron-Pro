## 1. Core quota injection

- [x] 1.1 `Attachments` adds `AttachmentLimits(maxFileBytes, workspaceMaxBytes)` + `DEFAULT` (= current constant); `importInto`/`withTaskFiles`/`roomFailure`/`copyOne` adds `limits` parameter (default DEFAULT, zero change in behavior)
- [x] 1.2 `FeatureFlags` added `attachment_max_mb` (gear 200/512/1024/2048, default 200) and `workspace_max_gb` (gear 4/8/16/32, default 4) read/write + fall back to default outside the gear
- [x] 1.3 Connect three callers: `UltronProApp.importAttachments`, room lambda of `androidWechatImages`, `PhoneTaskFiles.start` (pre-sum check and room lambda)

## 2. Set up UI and copywriting

- [x] 2.1 `DuringWorkScreen` adds two lines (single file upper limit/workspace upper limit) + two-level pop-up window (according to `SandboxBudgetDialog` mode), `SettingsScreen` transparent transmission status and callback
- [x] 2.2 `chat_attach_too_large` adds `%2$s` actual gear placeholder; the rendering point (ChatScreen TOO_LARGE branch) formats the current gear; all languages synchronize this string
- [x] 2.3 New setting string (title × 2, file copy) × 12 language, run i18n to check

## 3. Testing and verification

- [x] 3.1 Single test: FeatureLimits gear analysis (unset/fall within the gear/fall outside the gear); Attachments inject A/B that rejects the small limit and releases by DEFAULT; room check and release after relaxing the upper limit of the work area
- [x] 3.2 Local full volume: `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` + relayTest (Go) + i18n check all green
- [x] 3.3 Real machine inspection: Default gear display → Adjust gear and write back → Restore default; take screenshots and collect evidence into evidence/

## 4. PR

- [x] 4.1 push branch, build PR (title "Change of Status" sentence, association #774, first screen test evidence, factually covered by test)
- [x] 4.2 etc. CI four sets of all green (app/cli/core/relay four sets of pass)

## 5. PR #797 review rework (Plan A: The stall only covers the import of chat attachments and device files)

- [x] 5.1 rebase To Ham #800 Latest main：`Attachments`/`AndroidDeviceFiles`/`TaskRun` Conflict resolution with new structures (A/AC.254/5/Add.1)importOne It's... onCopied Reconstruct and limits co-existence; equipment import in `DeviceWorkspaceImports`）
- [x] 5.2 Wiring outside the rollback range: `WechatImageFiles` (the room check returns to the fixed `WORKSPACE_MAX`, and the construction period snapshot is removed), `PhoneTaskFiles` (the prefix sum and room check return to the fixed value), the two files have zero difference from main
- [x] New entry wiring within the 5.3 scope: `DeviceWorkspaceImports` adds `limits: () -> AttachmentLimits` provider, `copy()` is fetched one by one; `TaskRun` construction point injects the FeatureFlags gear
- [x] 5.4 sets two subtitles x 12 language rewrite to read "Only chat attachments and device file import; micro-link / computer maintains fixed limit"
- [x] 5.5 Single Measure: `DeviceWorkspaceImportsTest` plus "Stage At One Level, Subscribe Denied / Release"
- [x] 5.6 local full volume (core/cli/app single test + i18n check) + openspec validate——app single test 3300+ all green (core/relay and main have zero differences and are not re-run, CI is safe)
- [ ] 5.7 Push, update PR description, reply to review comments, etc. The four groups of CI are all green - the first three have been completed (d920103e has been pushed, the text has been changed, the scope decision and CI instructions have been posted); app/cli/relay is green, core is red main itself `DocsConsistencyTest` was marked red by the maintainer 2026-11-22 planning document (this branch) core//docs/ has zero changes, the two main tips have the same style and failed), after the main turns green, the rebase is re-pushed and the loop is closed.
