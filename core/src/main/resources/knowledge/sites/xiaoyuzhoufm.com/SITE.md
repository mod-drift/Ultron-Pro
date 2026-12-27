---
name: xiaoyuzhoufm.com
display: The cosmos
domains: ["xiaoyuzhoufm.com"]
aliases: ["The cosmos", "Xiaoyuzhou"]
apps: []
open: xiaoyuzhoufm.com
mode: desktop
description: Chinese podcast platforms, allowing each episode page to retrieve audio address, title, and duration
---
## What is it?
Chinese podcast platform. Each episode has a public page for each episode, which includes audio addresses and meta information.

## Pages and URLs
Single-episode page `https://www.xiaoyuzhoufm.com/episode/<id>`, `<id>` is 20 to 32 characters in lowercase hexadecimal (`[0-9a-f]{20,32}`).

## Interface
The entire HTML page for a single episode is about 300KB. You only need to select three fields, use `wget` to fetch the page in the sandbox, and then filter `grep -oE`:

```sh
wget -qO- 'https://www.xiaoyuzhoufm.com/episode/<id>' | grep -oE '<meta property="og:audio" content="[^"]+"|"duration":[0-9]+|<meta property="og:title" content="[^"]+"'
```

- `og:audio`: The real address of the audio file, usually under `https://media.xyzcdn.net/`.
- `duration`: Episode length, measured in seconds.
- `og:title`: Episode title.

## Known Phenomena
After page redesign, `og:audio` may be missing, and audio addresses cannot be found on the page.
