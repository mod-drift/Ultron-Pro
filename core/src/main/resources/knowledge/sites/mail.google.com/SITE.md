---
name: mail.google.com
display: Gmail
description: Gmail web version email search, reading, composing, and tags
domains: ["mail.google.com"]
aliases: ["Gmail", "Google Mail", "Google Mail"]
apps: ["gmail"]
open: mail.google.com
mode: desktop
---
## What is it?
Google's webmail requires logging into your Google account.

## Pages and URLs
Entrance `https://mail.google.com/`. Interface: The top is the search box; on the left are Compose and Inbox, Sent, Drafts, Spam, Deleted, and Custom tags; in the middle is the mailing list. The interface language is set according to the account, and button names do not necessarily have to be in English. After the current account address, you can directly search by `#search/<Encoded query>`. The account serial number in the address (e.g., `u/0`) corresponds to the account you previously logged into. The search syntax is shown in `references/gmail-search-syntax.md`.

## Features
- **List and Search**: Each line has the sender, subject, date, whether unread, and no body text. The list scrolls virtually; scrolling down removes the top rows, and the number of rows you roll at once is not the total number of emails in your mailbox.
- **Email Body**: Open the email to see the sender, subject, body, time, and attachment. Opening the email may change the unread status.
- **Write, reply, forward**: Compose for new emails; To reply or forward, open the corresponding email first. Recipients and subjects are automatically filled in when replying. After sending, the email appears in Sent; closing the Write window does not indicate that it has been sent.

## Known Phenomena
Logging into your Google account and "Confirm you are yourself" are two different verification steps.
