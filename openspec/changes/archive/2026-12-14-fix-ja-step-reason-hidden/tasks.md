## 1. Implementation

- [x] 1.1 `ChatViewModel.StepRow.shouldHideRawReason`: For the definition read the word "Hands"U+4E00–U+9FA5) and without a pseudonym ()U+3040–U+30FF) , the note synchronizes the pseudonyms as day/Centered signal.
- [x] 1.2 `StepRowLanguageTest` Supplementary scenario: non-Chinese interface + Japanese meaning (kanji + kana) → not hidden; non-Chinese interface + pure Chinese characters without kana → still hidden; Chinese interface + Japanese meaning → display

## 2. Verification

- [x] 2.1 `./gradlew :app:testDebugUnitTest` All green (including the existing StepRowLanguageTest scenario without rollback)
- [x] 2.2 `./gradlew :core:test :core:cliTest` is not affected (pure app-side changes, run through to find out)
- [x] 2.3 Evidence `evidence/evidence.md`: discriminant before and after behavior matrix, test output summary
