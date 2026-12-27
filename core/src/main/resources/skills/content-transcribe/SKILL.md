---
name: content-transcribe
display: Organize the content into text
description: Organize videos, podcasts, and articles into text: abstracts, chapters, quotes, or rewrite them into articles
aliases: ["Summary video", "Organize the podcast", "Article summary", "Extract subtitles"]
apps: ["bilibili", "xiaohongshu"]
sites: ["youtube.com", "xiaoyuzhoufm.com"]
terms: ["Abstract", "Summary", "Transcription", "Subtitles", "Podcast", "Chapter", "Key points", "Citation", "Transcript"]
---
## Entrance

First, ask clearly which outcome you want: full transcript, abstract, chapter, citation, or rewrite it as an article. When the user doesn't speak, create a summary of five to ten sentences.

Text is taken from the place where the content is located: articles read the main text of the webpage; Video subtitles or transcripts from the synopsis; The podcast watch page contains transcripts or program notes. If only audio is available, transcribe it (`/workspace/inbox/` or downloaded files with `audio_transcribe`; This tool is not provided, which means the user has not yet configured the service provider's transcription model, then asks the user to provide the transcript or subtitle file.

## Steps

1. **Extract Full Text**: Use `web_read_page` to read the main text of the page; Subtitles or transcript files sent by users are in `/workspace/inbox/` and read with `read_file`; Transcription with `audio_transcribe` when audio is present.
2. **Read by paragraphs**: When the content is long, read it in several sections, leaving some overlap between paragraphs. Remove repetitions after reading and ensure no paragraphs are missed from beginning to end.
3. **Write in the required format**: See `references/transcript-output-formats.md` for various forms and examples. Read once before writing. The framework of the summary is: a one- or two-sentence summary; Three to eight themes in order of appearance, each with a general start time and two or three sentences; Finally, list the viewpoints, figures, and referenced books or works worth jotting.
4. **Write in the original language**; if the user requests otherwise, follow the user's instructions.
5. **Reread**: After finishing, read it against the original text: is the order correct? Are there any missing topics? Can the time and quotations be found in the original text?

## Places prone to errors

- Subtitles contain only text; charts, presentations, and text on the screen cannot be read, so when writing, it cannot be said that the screen has been seen.
- Automatically generated subtitles often contain typos and punctuation errors; proper nouns, personal names, and numbers must be checked in context or descriptions.
- The time is estimated based on the subtitle position, so write 'about the 23rd minute', not exact to seconds.
- Paragraphs that are unclear or missing subtitles should be marked out, not rewritten.

## How to Calculate Completion (Verify Evidence)

The result covers all paragraphs of the original content; Every quote and time can be found in the retrieved subtitles or main text.

## When to stop and hand over to users

Content requires login or payment to view, or only audio or `audio_transcribe` is provided. If transcription fails, tell the user what is missing and ask them to provide the transcript.
