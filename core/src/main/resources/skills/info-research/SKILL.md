---
name: info-research
display: Find out one thing
description: Check one thing online clearly: find the direction, read the original source, verify from multiple sources, and specify the source and time
aliases: ["Research", "Check it out", "Help me understand"]
apps: ["xiaohongshu", "zhihu", "bilibili", "weibo"]
sites: ["zhihu.com", "tieba.baidu.com", "weibo.com", "douban.com"]
terms: ["Research", "Check it out", "Understood", "Background", "Contrast", "Is it reliable?", "Source", "Latest"]
---
## Entrance

First, specify the target to be checked: full name, region, time period, version, or model. If there are duplicate names or ambiguous statements, ask the user once, and while waiting for an answer, first check the parts not affected by the issue. For conditions not provided by the user (such as time range), choose a common set yourself, and state at the beginning of the conclusion which group is used.

Start by opening the search page with `web_navigate` (Baidu, Bing), or search within the relevant app using the site search.

## Steps

1. **Find direction**: First, conduct two or three broader searches to see what claims exist about the matter, which websites are talking about it, and whether there are authoritative publishers. Use two to four keywords for on-site searches, no need to ask a whole sentence.
2. **Find the original source**: For the fact directly asked by the user, trace it to the earliest place where it was published: the publisher's own website, official announcements, original documents, original papers, or the product or service itself. News and reprints should only be treated as clues; follow the links or names they provide to find the original text.
3. **Supplementary Experience and Negative Aspects**: For real user experience, look at communities and video platforms (Xiaohongshu, Zhihu, Tieba, Weibo, Bilibili, Douban); for issues, check complaint platforms. I specifically searched for negative words once ('problem,' 'complaint,' 'shortcoming').
4. **Cross-check**: Key conclusions should be read in the original text in at least two unrelated sources. When the two sides disagree, look at the release date, see which side is closer to the issue, and state the disagreement itself.
5. **Write the conclusion**: After each conclusion, state the source (website or publisher) and the time of the content; Write separately from what you said in the original text and what you have inferred; For those that have been checked but not found, write down which areas have been checked and what is still missing.

## Places prone to errors

- The search result summaries are not in the original text and are often truncated or outdated; Use `web_read_page` to open Read the main text and see which website it ultimately lands on.
- The same press release can be reposted by many websites. It seems there are many sources, but in reality, there is only one source.
- Promotional posts, reviews with purchase links, and anonymous reports are not credible; they must be indicated when used.
- The date on the page may be the date of reprint or update, not necessarily the time when the event occurred.
- Not found, page not open, blocked by login page—all just mean it wasn't read this time, and shouldn't be taken as 'nothing happened.'

## How to Calculate Completion (Verify Evidence)

Each conclusion can point back to a page you actually read this time, with the source and time; There are two independent sources for the key conclusions; Weak or contradictory points explain the reasons.

## When to stop and hand over to users

If you need to log in to view content, or if the next step is to make a reservation, purchase, or sign up—something that requires the user to decide or pay for it—the result of the search is handed over to the user.
