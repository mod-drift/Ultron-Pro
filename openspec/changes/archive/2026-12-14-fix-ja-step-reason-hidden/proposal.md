## Why

v0.1.50 #765 added two offsets to the same submission:

1. The `SystemPrompt.languageDirective("ja")` indicator model "Thought, Intense, Dingy, Dingy, Jianxi" - the intent of the next step in the Japanese-language interface (reason) is written in Japanese as instructed
2. `ChatViewModel.StepRow.shouldHideRawReason`(app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatViewModel.kt:142) hides and retreats to localized action titles of any ** with U+4E00–9FA5 for "Standing in Chinese when not following a command for model under a non-Chinese interface".

The symmetrical style is only one sign between the Chinese characters, and almost every sentence of the ** written language contains the Chinese word ** (snake, set, link first ... only a pseudonym can distinguish between the Japanese and the Japanese). Results: Users of the Japanese interface can hardly see the interpretation of the model's steps - the model is more consistent and the information is less clear. Languages other than Japanese are not affected (Korean proverbs, Spanish are not in the Hannese; Chinese interface is always available).

The step is intended to show that both `StepRow.text` (ChatViewModel.kt:135) is taken: the step is based on the end of the line (`:254`), and the hidden is eaten both times.

## What Changes

- `shouldHideRawReason` It's..."It's like Chinese.""and to be severed from "Hands of Man."**It's a han and it doesn't contain a false name.*** (Phone name) U+3040–U+309FIt's a fake name. U+30A0–U+30FFJapanese sentences must be mixed with pseudonyms (assist)/(Perhaps) and no further miscalculation.
- Behavior matrix (revised):

| Interface Language | Language of intent | Before the repairs | Fix it |
|---|---|---|---|
| ja | Japanese (following instructions) | Hide the Zip | Show Quills |
| en et al. non-Chinese | Chinese (default) | Hide the Queen | Hide thallium (retain original purpose) |
| en et al. non-Chinese | Japanese (default) | Hide | Display (unique corners; showing less loss than discarding information) |
| zh (Simply /-Mix) | Any | Show Quills | Show thallium (no change) |

- The remaining limitations are well documented: the Japanese short string, which is not symmetrical (e.g. "Specific confirmation"), is still not able to distinguish from the Chinese and maintains its cover - such a title is rarely intended and has itself been localized.

## Capabilities

### New Capabilities

- `step-reason-language`: In non-Chinese interface, the step reason will only be hidden and fall back to the localized title when it is "like Chinese (including Chinese characters and excluding kana)"; text containing kana (Japanese) will no longer be misjudged as Chinese.

### Modified Capabilities

(N-`StepRow`'s hidden retreat is #765 with v0.1.50's newly introduced behavior, no earlier than the existing specifications
