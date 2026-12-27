---
name: xiaohongshu.com
display: Xiaohongshu
domains: ["xiaohongshu.com", "xhslink.com"]
aliases: ["Xiaohongshu", "Xiaohongshu", "XHS", "xiaohongshu", "xhs"]
apps: ["xiaohongshu"]
open: xiaohongshu.com
mode: desktop
description: A community of images, text, and video notes, where you can search for notes and read the main text, interaction counts, and comments
---
## What is it?
A content community centered on user notes, which are images, text, or videos, including advertisements and recommendation posts.

## Pages and URLs
- Search: `https://www.xiaohongshu.com/search_result?keyword=<Encode keywords>&source=web_explore_feed`, just open it directly.
- Note details: `/explore/<Note ID>` with `xsec_token` parameters, cannot be opened without a token.
- `xhslink.com` is a sharing short chain.

## Features
- **Search**: The result is a card containing title, author, likes, cover, text or video type, and link. The first screen has about 20 lines; scrolling down two or three times can get to fifty or sixty. A valid login session is usually required.
- **Note Details**: main text, posting time, IP location, likes, favorites, number of comments, and comments (author, original quote, number of likes). Opening a card in the search results brings up a detail layer, and the card link comes with a built-in `xsec_token`.
- **Mobile App**: Corresponding instructions are shown in `xiaohongshu`.

## Known Phenomena
- Some cards have no titles; they display the opening paragraph of the main text.
- Reviews initially load only the first page; Comments showing as 0 means there are no comments.
- Abbreviations like "12,000" are counted as is.
- Publish time and update time are two separate fields; some notes only display the latter.
- There are ad cards in the search results, not notes.
- When the service is busy, it will notify you that the network is busy; retrying after a few seconds usually restores the system.
