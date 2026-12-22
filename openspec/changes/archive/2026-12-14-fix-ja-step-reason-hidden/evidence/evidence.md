# fix-ja-step-reason-hidden Forensics

Date: 2026-11-21 . Branch: `fix/ja-step-reason-hidden` (based on main 7101e997, v0.1.50)

## Defect location (code reading + character interval fact)

- Introducing commit: f010acab (#765, v0.1.50 release).
- `ChatViewModel.kt` original `shouldHideRawReason`: `reason.any { it in '\u4e00'..'\u9fa5' }` is hidden under non-Chinese interface.
- `languageDirective("ja")`(and submission for introduction) requires that the model be written in Japanese with all intents; Japanese written language is mixed (suspect)/Settings/The contact... it's all here. U+4E00–9FA5) ,Fake Name ()U+3040–30FF♪ The only day that's safe ♪/.
- Conclusion: In the Japanese interface, the intention of the model to be written according to instructions is almost always hidden, and `StepRow.text` (two entries for step row and collapsed state summary) is degraded into a localized title.

## Behavior matrix (before revision → after revision)

| Interface | Intention | Before the repairs | Fix it |
|---|---|---|---|
| ja | Japanese (Hands + Name) | Hide | Show |
| en et al. non-Chinese | Chinese | Hide | Hide (No change) |
| en et al. non-Chinese | Japanese | Hide | Display (unique default scene, showing smaller information loss) |
| zh Jane / Multiplication | Any | Show | Display (No change) |
| Non-Chinese | Pure Hanja without a pseudonym (set confirmation) | Hide | Hide (cannot distinguish from Chinese, keep true) |

## Test verification

Add / modification: `app/src/test/java/com/wangzan101/ultronpro/ui/StepRowLanguageTest.kt`
- `testShouldKeepJapaneseReasonInNonChineseLocale`: The non-Chinese interface "The Zings of the Soo-Sho is in contact with the Zingshu" "The Zings of the Zhusai" "The Zings of the Zhusai" is not hidden; the Chinese interface is shown in Japanese as usual.
- `testShouldHideKanjiOnlyReasonInNonChineseLocale` "Setting confirmation" is still hidden (remnant limits).
- `testStepRowTextShowsJapaneseReasonUnderJapaneseUi`: `StepRow.text` directly returns the Japanese meaning when ui_locale=ja (end-to-end assertion).

**Counterfactual verification** (anti-idling test): After temporarily turning the discriminant back to the old version `reason.any { it in '\u4e00'..'\u9fa5' }`,
`StepRowLanguageTest > testShouldKeepJapaneseReasonInNonChineseLocale FAILED`、
`StepRowLanguageTest > testStepRowTextShowsJapaneseReasonUnderJapaneseUi FAILED`（BUILD FAILED in 8s）；
All green after restoration (in the case of the restoration)BUILD SUCCESSFUL in 6s. The temporary changes are replaced by the precise string/Back, useless git checkoutAfter that, `git diff` Review only formal changes (refer to the4 Lines Achieved + 34 All right, let's go.

## Full local testing

- `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` → BUILD SUCCESSFUL（5m；cli 89 tests OK）
- `python3 -m unittest discover -s tools/i18n` → 12 tests OK
- `python3 tools/i18n/translations.py check` → 3699 resources across 12 UI languages passed
- relayTest (Go) is not running locally: the change only involves app side display judgment, does not touch the core/relay code, and will be reviewed with CI.

## Unfinished part (truthful)

- No real machine walkthrough: Japanese interface + end-to-end task of real model output in Japanese is required, which is costly and relies on model behavior; the judgment logic has been covered by a single test (including counterfactual) injected into the ui_locale stub.
