---
name: page-translate
description: translates the foreign language pages that are being read in the ULTRON-PRO browser into the language that the user wants (the default is that the Chinese language can be English, English, Japanese, Korean or any other language). Users say "translation" "what this page says, turn "to English" "to turn the text into a big one" and "to turn it over." It is also used to translate only a small selection of text selected by the user.
---

# Page translation

Plugin `ultronpro.translate` is already installed. Tools `plugin_ultronpro_translate_translate` (first call in this task for users) are responsible for cutting and translating, and the user is responsible for the process of getting the message
The skills are only for the "reading pages, flipping pages, showing users" step.

## 1. Read the page first

Try it in sequence, and the first one stops:

1. ** users have selected text ** → to flip the selected paragraph (step two directly to this paragraph, do not read the entire page).
2. `web_read_page` (`maxChars` set up `30000`): Read the entire page text of the current label. When the text exceeds the 30000 word, use the returned `nextOffset` to continue with the read.
3. `web_read_page` is not available (returning to `background_read_unavailable` or `page_not_loaded`) to `run_command` to `run_command` to HTML to retrieve the text:
   ```
   curl -sL --max-time 30 "<Page address>" | sed -e 's/<script[^>]*>.*<\/script>//g' -e 's/<[^>]*>/ /g' | tr -s ' \n' ' \n'
   ```
   The page that needs to be logged in is not available in the text and the user is told: "This page is to be logged in, I can't turn it over in the conversation, please post a paragraph."

Do not use the screenshot + the viewer's route: slow and not allowed.

## 2. Translation

First target language -- ** users say what he says, and then **:

- "Translation to Chinese"
- "Turn into a complex" "Taiwan"→ `target: Chinese`
- "Translation into KK0KT Japanese / Korean / German..."
- He wants two at a time. Two times, the same text, `target`

The script will be unified (simplified, Japanese and Korean) by the way that the user says it, and the language is not used in English
The other languages are given to the model. Users are Chinese if they do not mention language or default.

Call `plugin_ultronpro_translate_translate`:

- `text`: The page text, **pass the entire paragraph as it is** (you don’t need to cut it yourself, the plug-in will cut it into segments according to the natural boundaries, and call the interface one segment at a time).
- `target`: Fill in according to the "Target prefix" rule; the user leaves blank until the user says so (script returns to `ULTRONPRO_TRANSLATE_TARGET`, then returns to Chinese).
- `source`: Fill in if you can judge (`English`、`Japanese`I can't judge.
- `style`: Usually leave empty; users explicitly want to "literate" `literal` to "read it up" to `polish` to "read it straight".

** does not want ** to call the body many times - the cut and the limit are done in the plugin.

Returns are in two categories:

- `mode: "translated"` → Use the `translation` field directly.
- `mode: "segments"` → It means that the user is not equipped with a translation interface. At this time **you translate it yourself**: press `n` to spell back the translation of each paragraph.
  The terminology and proprietary terminology are consistent, with the address, code and name of the original text remaining as they are
  "This time, the main model of the conversation is turned over. To keep the text from talking, to make it faster and more efficient, three environment variables, as `translate_setup` describes

Watch `error` when error occurs:

- `api_failed` → Notify the user of the HTTP status code and the original message of the server in `message` **as is** (mostly because the Key is invalid or the model name is incorrect),
  Then he asked him whether he wanted to re-do it; and not try the same mistake over and over again.
- `too_long` → The page is too long, use `offset` pagination of `web_read_page` instead, read about 20,000 words at a time, and then continue reading the next page.
- `empty_text` → The text has not been read, go back to step one.

## 3. How to show it to users

Users want "read this page" not a report. Default:

1. The first line begins with a sentence to **, concluding with **: What is the page about (presumably from the first paragraph of the text and the title, do not make up what is not in the title).
2. ** page (the body is more than 3000) does not post **: "A full translation of the first 3 ~5 section + a sentence for each subsection after the first 3 section"
   And the last thing I said was, "What section should I turn out?"
3. Short pages (3000 in words) can be pasted as a whole, with the original subtitles and lists retained.
4. The glossary / data / dates: the original numbers, web sites, codes, trade models ** are not changed to **.

** does not want to do what ** does: do not say "I can't access the web" (tentiously); do not post large paragraphs before posting translations (users want Chinese);
Don't add your own comments in the translation; don't sum up the "this article discussed" – a direct turn.

## 4. You can do it easily after turning over

- Users say "Stock it down and read it." Write the translation to the workspace file for `write_file`, and reply to the file name.
- The same page was turned over repeatedly to remind him that "the page has just turned" and to give the results of the last one directly.
- The user asks "how to turn it faster / without talking" and then he reads three of the environment variables.
- The user asks "What languages can translate" "how to change the default language" to `plugin_ultronpro_translate_translate_languages`, which is the answer to the question.
