# How to choose language

There is no "language switch" layer in the plugin: ** translates into what language you say in the conversation, **, ULTRON-PRO transfers it as a parameter to `translate`.
So any language can be turned over, not just those in the list.

## How to say

| You want to | You just say it | ULTRON-PRO |
|---|---|---|
| Default Chinese | "Translator this page." | `target: CREDIT Chinese` |
| Volatile | "Turn into a big one."/"Taiwan's words are changed." | `target: Chinese (Taiwan)` |
| English | "Translation into English." | `target: English` |
| Japanese | "Turn into Japanese." | `target: Japanese` |
| Korean | "This page turns to Korean." | `target: 한국어` |
| Any other language | "To the German language/French/Vietnamese/Arabic... | `target: German` Wait, just in Chinese, in the original. |

## What is the default translation of the page?

Default ** CREDIT **. Want to change to a different default to create new in [Setup Query Environment Variable](minis://settings/environments):

| Variables | Role | Example |
|---|---|---|
| `ULTRONPRO_TRANSLATE_TARGET` | Default target language | `Chinese`、`English`、`Japanese` |

When set up, the phrase “translation this page” is used in this language; the language is clearly stated in the conversation and remains in the same language.

## Translate the same page into two languages

Just say it, "Read it in Chinese and give me a copy of it in English."ULTRON-PRO It'll be the same page twice. `translate`On both occasions, in the same text.

## What is the language of the original text?

Never mind. `translate` will judge by itself; if you're not comfortable, add the word "in Japanese," and ULTRON-PRO will be passed in as `source`
The terminological and proprietary terms would have been better returned.

## Bilingual comparison

ULTRON-PRO will put each paragraph in pairs, not just the translation.
(Default only for translations — users want to read, not practice translation
