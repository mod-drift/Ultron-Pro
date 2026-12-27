---
name: bilibili.com
display: Bilibili
domains: ["bilibili.com"]
aliases: ["Bilibili", "Bilibili", "bilibili", "Bilibili"]
apps: ["bilibili"]
open: bilibili.com
mode: desktop
description: On video sites, search for actual tests, teardowns, and review videos, and check the feedback section.
---
## What is it?

A domestic video community with extensive content coverage. 3C digital devices mostly feature disassembly, reviews, and long-term usage videos, while white goods, home goods, and mother-and-baby videos are relatively fewer. Among the video creators, there are independent reviewers as well as vendors or accounts with commercial partnerships. There is also a mobile app of the same name.

## Pages and URLs

- Search: `https://search.bilibili.com/all?keyword=<Keywords>`, keywords must be encoded by URL. To limit release time, add `pubtime_begin_s` and `pubtime_end_s`, with values in Unix second-level timestamps.
- Video page: `/video/BV…`. The address for the series and column is not BV Video.

## Features

- **Video Search**: Results include video links, titles, and release dates.
- **Video Page**: Introduction and release time; The main text contains no commentary.
- **Comments Section**: Comments are rendered in a separate shadow DOM, so reading the entire page or scrolling through the outer pages is often unreachable. The most readable items are usually ranked by popularity, with each post having the author, main text, number of likes, number of replies, date, and pinned status; There are also total comments on the page.

## Known Phenomena

- Comments not read, possibly due to comments being closed, no comments, or loading failure.
- The comment interface is signed, and direct requests outside the page are unstable.
