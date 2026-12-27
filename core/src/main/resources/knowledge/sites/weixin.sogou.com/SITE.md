---
name: weixin.sogou.com
display: Sogou WeChat
domains: ["weixin.sogou.com"]
aliases: ["Sogou WeChat", "Sogou Weixin"]
apps: []
open: weixin.sogou.com
mode: desktop
description: Search for official account articles and accounts, and the results will include summary cards and redirect links
---
## What is it?
Content search provided by Sogou on WeChat public accounts. The result is an article summary card, which does not include the full text.

## Pages and URLs
- Article search: `https://weixin.sogou.com/weixin?type=2&query=<Encode keywords>`.
- Use full names or core keywords with business restrictions; common short words cause a lot of noise.

## Features
- **Official Account Article Search**: Each card contains an article excerpt, the official account name, and a redirect link.

## Known Phenomena
- The links inside the cards are encrypted redirects that will expire, and multiple cards may point to the same address, which is not a stable article URL.
- Methods to distinguish cards can be found in `references/article-links.md`.
