---
name: content-transcribe
display: Organize content into text
description: :
aliases: ["Content-transcribe"]
apps: ["bilibili", "xiaohongshu"]
sites: ["youtube.com", "xiaoyuzhoufm.com"]
terms: []
---
## The entrance.

Let's see what we want first.:,,

Text from the content:Read the text of the article;Video subtitles or text in profile; `audio_transcribe` Transmitting(`/workspace/inbox/` or downloaded files);This tool is not available.,It means that the user has not configured the service provider's transfer model.,

## Steps

1. **Take full text**:Use `web_read_page` Read the main text of the page;The user sent a subtitle or text file in the `/workspace/inbox/`,Use `read_file` Read it.;Only for audio. `audio_transcribe`
2. **Segment reading**:It's a long reading.,Leave a little overlap between paragraphs and paragraphs,After reading, remove the repetition.,
3. **Write as requested**:All forms of writing and sampled examples `references/transcript-output-formats.md`,:A sentence or two.;Three to eight themes in order of appearance,Each with a rough start time and two or three sentences;
4. **In the language of the original content**,
5. **Repeat**:Read it in the original.:The order is right.,Did you miss the subject?,

## It's a place where you can make mistakes.

- Subtitles only text,,
- Automatically created subtitles often have errors and hypes,
- Time is estimated based on the subtitle location., 23 ,
- ,

## How do you get it done?(Verification of evidence)

Result overwhelms all paragraphs of the original contents;

## When to stop, give it to the user.

It's not readable until it's entered or paid for.,`audio_transcribe` It's not available./Other Organiser,Tell the user what's missing.,
