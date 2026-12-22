# Use ULTRON-PRO in WeChat, Telegram, Discord, and Slack

CREDIT Chinese

ULTRON-PRO has four channels of information: Weclid, Telegram, Discord, Slack. After the connection, text it on any device, it works on this Android phone, and sends back text and photo results. The entry is "Set up the Zilong Message Channel" with one page from each channel.

All channels are the same:

- Each channel is directly connected with your own account or robot, without going through any shared relay server; the robot token and binding information are only stored on the mobile phone.
- The default is to talk privately, to recognize only the account number you pair or bind, and the information from the group chat, the channel and others is ignored. Telegram, Discord, Slack can open the chat in their respective pages (see below, "@ULTRON-PRO"); Twitter and the flyer are currently only private.
- Every page has a "receiving message" switch, and if you close it, you suspend it, and you turn it on and you resume it.
- The task is done as the screen is locked, looking at the "lightscreen and unlock" (defaultly open, all channels share this switch), the lock screen, the PIN or the password. Only the task you have had in your private conversation will unlock it.
- Messages sent when Discord and Slack are disconnected (the phone is not connected to the network, ULTRON-PRO is stopped by the system) will be re-received after reconnecting; replies in the Slack message column, and @ messages in groups and channels cannot be re-received. WeChat and Telegram are originally pulled, and offline messages can still be received after being connected.
- Long replies are automatically divided into several entries by the individual upper limit of each channel, with priority given to disconnecting paragraphs and sentences. The format (grain, title, links, lists, codes) in the response is converted by channel: Discord as it stands, Slack is converted to its format, micro-letters and Telegram are removed and marked only in text (links are written as text (web site)).
- Only text and pictures are currently processed, and other types of messages ULTRON-PRO will reply: "Such messages are not supported, please send text or pictures".
- On the phone, he said, "Send me the results. / Telegram / Discord / Slack」，ULTRON-PRO The results are sent to that channel; none of them are sent to the recently used closed channels. Once either channel is tied, the scheduled alarm and call summary is pushed over.
- The result of the ULTRON-PRO mission ( "8 sends me the weather every morning") can also be sent back to the channel where it was built.

## WeChat

No sign. Scanning.

1. Open Settings › Channels › We'll get a little "scanning."
2. The 2D code is used to scan the 2D code with a micro-mail and confirm the authorization.
3. After binding, open this Bot chat in a micromail, send text or pictures.

- The message is "meself alone".
- The first version supports: private chat text, pictures and real tasks; ULTRON-PRO’s questions, task results and notifications. Payment confirmation and phone takeover can only be processed on mobile. Voice, files, group chats, and multiple accounts will be done later.
- Each message has a maximum of 10 images, each of which does not exceed 10 MiB (if the maximum attachment size limit in the settings is smaller, it will be calculated accordingly).
- Only your own twitter mission will try to wake up and unlock your cell phone. It will not use the wi-fi documentation.
- Untie the message, which will stop receiving new messages and remove the binding information that this machine keeps.
- Messages still go through the WeChat backend, and the cloud model is networked according to your existing configuration.

## Telegram

Using your own Telegram robot, it's used in private conversations; it's also used in groups; it's also used in groups (see below, "@ULTRON-PRO").

1. Opens the "Setting ›Telegram" message channel. The "Open" of the 1 step (which automatically copys `/newbot`) is sent to @BotFather, starting with a display name and then starting with a single user name (e.g. `my_ultronpro_bot`) at the end of `_bot`.
2. Copy the HTTPK2KT tokens that @BotFather returns, pasting them to the "Robator tokens" and "validating and matching".
3. Match your Telegram account: dot "open in Telegram" (or use another device to scan) and click Start. The robot then defaults on your account only, and when it's matched, the robot will say "connected to ULTRON-PRO!"

- Support: text tasks and follow-up replies, sending and receiving pictures, automatic segmentation of long replies, mobile phone automation and remote unlocking.
- The page offers "send test messages" and "open the dialogue"; "de-robate robots" remove the saved tokens and untie the current account, and can re-match it whenever possible.

## Discord

Using your own Discord robot, you can talk to ULTRON-PRO in private mail; you can also talk to @ on server channels; it's also available (see below, "@ULTRON-PRO in a group").

1 Step Create and verify robots:

1. Dot "Open Developer Backstage" and log in, dot New Application to name, enter the Bot page, dot ResetToken and copy the token.
2. Put the token on the "robots" and click "validation" card. Private conversations do not require any server privileges.

2 Step . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . 

1. Add the robot to a private server: Discord requires co-location or permission to use it before private conversation is allowed. Point "add robot" and choose a private server, point Authorize.
2. Copys a pair of instructions (like `!pair` plus one-time pairing).
3. Opens a chat with a robot, pastes and sends. When a pair is successful, the robot returns "a match with a ULTRON-PRO! "

- Support: text messages and multiple rounds of replies, picture sending and receiving and screenshots, automatic segmentation of long replies, and remote control of mobile phone tasks.
- When receiving Discord messages, ULTRON-PRO maintains a connection to Discord in the background.
- When Discord rejects the token, the page will indicate that the token is invalid, check or recreate it in the developers' backstage, and click "Replace the token".

## Slack

Use your own. Slack Apply, go. Socket Mode, no public network server is required.

1 Step . Create and validate Slack applications:

1. Dot "Replicate Apply Configuration" and copy the preset application configuration list without manually ticking permissions.
2. Dot "Open" Slack Backstage."→ Create New App → From a manifest, select the area, paste configuration, point Install to Workspace。
3. Paste two tokens: in Basic Information → App-Level Tokens Generate a belt `connections:write` Permissions `xapp-` Punctuation, fill in "App-Level Token@save: #egypt OAuth & Permissions Copy `xoxb-` Start Bot TokenFill inBot Token"Permit the badge."

2 Step . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . 

1. Copys a pair of instructions (like `!pair` plus one-time pairing).
2. Opens private chats with ULTRON-PRO applications, pastes and sends.

- Support: text messages and multiple rounds of replies, sending and receiving pictures, automatic segmentation of long replies, and remote control of mobile phone tasks.
- When prompted to turn on Socket Mode, go to Settings → Socket Mode in the Slack app backend to turn it on, and ULTRON-PRO will reconnect on its own.

## In the group @ULTRON-PRO (Telegram, Discord, Slack)

The three channels are used to open the switch in the "Stander and Talk" section. The three switches are set to level, and the lower level is followed when the upper level is closed:

- "Permit the server to talk to the group about @ reply": When it opens, there's a @ in the group or on the server channel, and no @ message is seen or missing; the reply is in the group or channel. Slack's reply is attached to the message of @ (in the message line), and the Discord's reply quotes the message. Each person in the group has a conversation, and others say "stop" only affects his own article, which does not touch your mission.
- "Accept anyone in the group to use @." The default is that only you can call it in the group. When it opens, anyone in the group will talk to and have it online; it will not use your phone for anyone else, nor will it use your personal information.
- "Assumption of control over mobile phones": When they open, they can also use your cell phones as you do. Before they open, there is a confirmation that any @ in the group can get your mobile phones to open, perform and see the results, and that ULTRON-PRO can also use the information you store for them. It is only open in the trusted small group.

The news never unlocks your screen: the flash screen and the lock only works for your own personal conversation. Payment confirmations are still only handled on the phone.

The preparatory steps for each platform (the same steps are also listed on the page):

- Telegram: pull the robot into the group → Adding members).Telegram The privacy mode is defaulted to open. The robots can't see the crowd. @Here. @BotFather Let's go. /setprivacyPick this robot, pick this robot. Disable; or set up the robot as a group administrator. Then it goes in the group."@Your robot. + "or to answer its message directly."
- Discord: Add the robot to the server with the "Added Robot" link that you used to match; most servers are defaulted to see the channel, to send messages in it (channel set-up access). On that channel, you send "@ your robot + to do."
- Slack: used ULTRON-PRO The new applications for configuration are now available @; early application to Slack Apply backstage OAuth & Permissions Add app_mentions:readYes. Event Subscriptions In-Subscription app_mention, re-install the area. /invite @Your app name "invite it and send it."@ULTRON-PRO + "The things to do."

## Feishu

The flybook is not configured in App, but is a computer-based connector, `companions/ultronpro-feishu`, which gives the task to ULTRON-PRO on a mobile phone via a local area network or a private group network. The steps are to be found in [Fai-Suk](feishu.md).
