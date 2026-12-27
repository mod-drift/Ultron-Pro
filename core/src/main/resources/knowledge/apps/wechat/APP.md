---
name: wechat
display: WeChat
packages: ["com.tencent.mm"]
aliases: ["WeChat", "weixin", "WeChat", "wechat"]
sites: []
open: WeChat
pace: careful
description: Chatting, public accounts, and social media
---
## What is it?
WeChat is a chat and social app, and the package name is `com.tencent.mm`.

## Interface
The main structure is usually chat lists, address books, discovery, and personal pages, with specific layouts varying by version, account status, and font settings. The top search will simultaneously return contacts, group chats, chat history, mini programs, and official accounts, with results displayed in groups.

## Features
- **Sessions**: Unread marks, pinned items, drafts, service notifications, and regular messages are all listed and can easily get confused. Contact display names, note names, group names, and avatars may be similar; the actual subject is the title after entering the conversation. The text in the input box is just a draft; after sending it, the conversation only shows the user's bubble. Each message in the group chat has a spokesperson.
- **Official Account**: Content and personal conversations are separate.

## Known Phenomena
- The conversation list and chat page are self-drawn interfaces; on some models, the accessibility tree may not read content (`treeQuality=unusable`): elements are empty, screen reading, tapping, typing, and scrolling are unusable; you can only revert to "screenshot + visual positioning coordinates" to click. This is related to WeChat's default disabling of "Accessibility Mode."
- Enabling WeChat's "Accessibility Mode" significantly improves readability: Enable accessibility-related options in WeChat's "My → Settings → General → Accessibility" (menu names may vary slightly between versions). Once enabled, controls on lists and chat pages can basically be read.
- When the tree is empty or tapping has no response, first confirm that the window/page is selected correctly and not stuck in the system popup (such as the "Select Apps to Use" clone selector on some models), rather than repeatedly changing coordinates and retrying the same position.

## Common Processes
- **Post to Moments**: Go to 'Moments' from the bottom by clicking 'Discover', select a photo from the camera in the top right corner, or long-press the camera to send only text; The menu name for each step before sending is shown in `references/send-moments.md`.
