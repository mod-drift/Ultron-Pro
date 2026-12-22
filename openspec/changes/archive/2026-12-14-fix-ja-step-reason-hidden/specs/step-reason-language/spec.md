## ADDED Requirements

### Requirement: Non-Chinese interface only hides the "Chinese-like" step

The intended step of the model writing when the interface language is not Chinese (reasonThe only thing that is judged is "like Chinese":**Ham CJK Han (King)U+4E00–U+9FA5) and without a pseudonym ()U+3040–U+30FF）**— the whole article hides and retreats to a localized action title; text with a pseudonym is considered Japanese and is shown as usual. The interface language is Chinese (simplified)./It's not like you're hiding anything.

#### Scenario: Japanese interface displays Japanese meaning
- **WHEN** The interface is Japanese, and the purpose of one step is to "show the Chinese and the Chinese".
- **THEN** This step displays this sentence in the step line and closed summary, and does not fall back to the localized title.

#### Scenario: Non-Chinese interface still hides Chinese meaning
- **WHEN** Interface language is English, and the purpose of a step is to "click the search button to find the contact" (Hands, no aliases)
- **THEN** This step returns to the localized action title (such as Tap · WeChat) without displaying the original intention.

#### Scenario: Chinese interface does not hide any intention
- **WHEN** The interface language is Simplified or Traditional Chinese, and the intention is any language
- **THEN** Always show the original intention (the existing behavior remains unchanged)

#### Scenario: Texts with pure Chinese characters and no pseudonyms are still processed as Chinese
- **WHEN** interface is not Chinese language and is intended to be "set confirmation" (Hands, no aliases, cannot be distinguished from Chinese)
- **THEN** Maintain hidden fallbacks (remaining limitations of the actual preservation, such intentions are rare)
