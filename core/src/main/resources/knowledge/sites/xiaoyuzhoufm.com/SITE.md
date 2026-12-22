---
name: xiaoyuzhoufm.com
display: Xiaoyuzhou
domains: ["xiaoyuzhoufm.com"]
aliases: ["Xiaoyuzhoufm.com"]
apps: []
open: xiaoyuzhoufm.com
mode: desktop
description: Chinese Podcast Platform,
---
## What is it?
,

## Pages and Web sites
Single-Stamp Pages `https://www.xiaoyuzhoufm.com/episode/<id>`,`<id>` Yes. 20 Present. 32 BitCase Hexadecimal(`[0-9a-f]{20,32}`)

## Interface
Single-part page whole page HTML About 300KB,Just three fields.,In the sandbox. `wget` After Page `grep -oE` Filter:

```sh
wget -qO- 'https://www.xiaoyuzhoufm.com/episode/<id>' | grep -oE '<meta property="og:audio" content="[^"]+"|"duration":[0-9]+|<meta property="og:title" content="[^"]+"'
```

- `og:audio`:Real address of audio files,Usually. `https://media.xyzcdn.net/` Down.
- `duration`:Single-System Length,
- `og:title`:

## Known phenomena
Possible missing page change `og:audio`,
