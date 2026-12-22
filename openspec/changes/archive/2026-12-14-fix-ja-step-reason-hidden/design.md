## Context

`StepRow.shouldHideRawReason`(app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatViewModel.kt) is the pure function classification introduced by #765(v0.1.50): Non-Chinese interface + is intended to contain Chinese characters. The caller `StepRow.text` and the final line summary of the collection state are both dependent on it. The `StepRowLanguageTest` (app/src/test/.../ui/StepRowLanguageTest.kt) already has a single test that covers the en interface by injecting `isChineseLocale` parameters.

## Goals / Non-Goals

- Goal: The Japanese intention written according to the command in the Japanese interface will no longer be misjudged as Chinese and hidden; the original purpose of hiding the Chinese breach of contract intention in the non-Chinese interface remains unchanged.
- Non-Goal: Do not do "whitelist one by one according to the interface language" (such as the ja interface allows everything); do not do translation; do not change the `languageDirective` and the prompt word side.

## Decisions

- ** has been tightened to **, not a pseudonym, but a "K2KT-`\u30ff`" (a section covering two parts of the plain and the fake), rather than a specific sentence in the language of the interface:
  - Kana is the only reliable character-level discrimination signal for Japanese/Chinese, regardless of language;
  - Special judgment that the release of the ja interface will also release the Japanese breach of contract under the en interface. The rules are more convoluted and still cannot solve the problem of "what language is this text?"
- Residual limitations (Japanese strings with pure Chinese characters and no kana are still hidden) are accepted and recorded truthfully in the proposal/spec: character-level distinction cannot be made, and the fallback title itself has been localized, with limited information loss.
- By the way, should I fix the implicit global dependencies in the default parameters? **Don’t fix it**. `isChineseLocale: Boolean = uiLocale().language == "zh"` depends on `UiText.source` (the stub has been injected in the single test), maintaining the status quo with minimal changes.

## Risks / Trade-offs

- Model default in the en interface is written in Japanese (originally hidden, displayed after revision): Displaying foreign languages causes less information loss than discarding model explanations, and this scenario is far rarer than the main path of the ja interface.
- The reference to a single pseudonym in Chinese (e.g., the Chinese sentence with the word "single") is used to suggest that the Chinese text is Japanese: the Chinese text is not pseudonyms, but only theoretical.

## Migration Plan

No status migration; the behaviour is directly effective with the next release. The historical steps shown are not affected (which is measured when read).
