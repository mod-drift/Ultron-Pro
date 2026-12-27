---
name: discord
display: Discord
packages: ["com.discord"]
aliases: ["Discord", "discord", "DC", "Start the game"]
open: Discord
description: Community and voice chat: servers, channels, private messages, and friends
---
## What is it?
Discord is a community communication app named `com.discord`. Content is organized by server (Guild) and channel, and also supports private messaging (DM) and voice calls.

## Interface
The bottom navigation usually has four tabs: "Server," "Private Message," "Notifications," and "You (Personal Profile)" (some versions have separate search tags).
- **Servers and Channel Drawer**: The left side shows the server list (top is the private message entry, below is the added server icon, and at the bottom are "+" add and "explore"). Click on the server and expand its categories and channel list (#Text channel, 🔊 voice channels, 📢 announcements, 💬 forums).
- **Chat Interface**: The top displays the current channel name (`#channel-name`) or private message recipients; on the left is the back/drawer burger button; on the right are search, notifications, and member lists. The bottom is the input area: with additional files like "+", Nitro gifts, GIFs, stickers, and a text input box "Send message to #...".
- **Private Message Page**: At the top, there is a search and "New Private Message" button to display friends' online status and recent private message sessions.

## Features
- **Determine current position (to avoid being misled by residual status)**:
  - When opening the app, it often directly restores the last exit interface (such as deep channels, posts, or private messages on a specific server).
  - **Do not send irrelevant messages or search for irrelevant content directly on the channel you are currently on**. For private messages, first switch to the bottom "Private Messages" tag; To go to another server, first click the Back/Drawer button in the upper left corner to return to the server list and switch to the target.
- **Find and send channel messages**:
  - Select the text channel from the server channel list to enter.
  - Type text in the bottom input box and click Send. If you need to reply to a specific message, long-press the message and select "Reply."
- **Search scope differences**:
  - The search bar at the top of the channel default scope to the current channel (`in:#...`) or current server.
  - To globally search people or servers, use the search/explore entry in the bottom navigation.
- **Voice Channel**: Clicking the voice channel will bring up a preview panel. Click "Add Voice" to connect; A green call bar will always appear at the top; click the hang-up button in the upper right corner to disconnect.

## Known Phenomena
- **Status Retention**: Exiting and reopening will leave the last channel in place. To perform a new task, be sure to first check the top header and the back button in the upper left corner, then retreat to the top level before navigating.
- **No Speaking Permission**: In read-only channels (such as announcements or rules), the bottom input box will change to "You do not have permission to send messages in the current channel" and be grayed out. Do not attempt to enter messages here.
- **Slow Mode**: A countdown bar appears below the input box; messages cannot be sent continuously until the countdown hits zero.
- **New Server Rules Confirmation**: When you first join a new server, a popup often appears at the bottom saying "How many steps need to be completed before speaking." Click "Complete" and check to agree to the rules to unlock typing.
- **Forums and Threads**: Forum channels require clicking on the specific post topic to access before replying within the post.
- **Full-Screen Image/File Picker**: When pressing the "+" to expand the media selector, pressing the back button usually closes the selector first.
