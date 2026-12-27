---
name: slack
display: Slack
packages: ["com.Slack"]
aliases: ["Slack", "slack"]
open: Slack
description: Workspace communication and collaboration: workspaces, channels, private messages, and thread reposts
---
## What is it?
Slack is a communication and collaboration app for enterprise and team workspaces, with the package name `com.Slack`. Content is separated by workspace, and internally organized by public/private channels, DM, and threads.

## Interface
The bottom navigation usually consists of four tabs: "Home," "DMs," "Activity," and "You" (some versions include a Catch Up to-do).
- **Home and Channel Drawer**: The top left side displays the current workspace avatar and name (click or swipe left to bring up the workspace switch panel and settings); The search bar or magnifying glass is in the center or on the right; Below, categorized displays: Unread messages, Threads, Public channels (prefix `#`), Private channels (prefix locks 🔒), External shared channels and canvases.
- **Channel Chat Page**: Displays channel name, number of members, search and headset icons at the top (Huddle on demand); The middle is the message timeline; At the bottom is the message input box, supporting quick input, `@` members, emoji reactions, and attachment files (+).
- **Thread Reply Page**: Click "X Reply" below the message in the channel to enter. At the top, there is a "Thread" and affiliated channel name, with a follow bell on the right; The bottom input box has a "Send to #Channel at the same time" checkbox.

## Features
- **Confirm current workspace and channel**:
  - Users may join multiple business or community workspaces simultaneously. When opening the app, be sure to check the workspace avatar in the top left corner with the current channel title. If the target channel is in another workspace, tap the avatar in the upper left corner to bring up the sidebar to switch to the target workspace.
- **Thread Reply**:
  - Team communication emphasizes replying within the topic thread. Long press a message or tap the reply count below the message card to enter the Thread. Type the content in the input box and send it; Unless necessary, **do not check "Also send to #channel#Channel"** to avoid spamming on public channels.
- **Sending messages with rich text**:
  - The input box supports bold, italic, strikethrough, code blocks, and item list formats. Mention specific members or `@here`/`@channel` to prompt everyone via `@`.
- **Search Location History**:
  - Click Global Search to support syntax filtering: `in:#Channel name` Limit Channels, `from:@Members` Specify Speakers, `has:link` Find Links.

## Known Phenomena
- **Status Retention and Deep Threads**: Exit and restart often remain stuck in a deep thread or private message, causing the homepage channel list to be invisible. Click the "←" in the upper left corner to gradually return to the higher-level level.
- **Accidentally Touch Huddle**: The headset switch at the top right of the channel is an instant voice room. Tapping it will immediately activate the microphone and broadcast a prompt sound. Do not turn it on arbitrarily.
- **Permissions and Archiving Restrictions**: Channels archived by administrators will display "This channel has been archived and is read-only" at the bottom, and no new content can be entered.
- **Two-factor authentication and SSO interception**: May trigger browser or authenticator for SSO login authentication upon first use or token expiration.
