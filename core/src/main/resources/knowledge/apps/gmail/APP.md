---
name: gmail
display: Gmail
packages: ["com.google.android.gm"]
aliases: ["Gmail", "Google Mail", "Google Mail", "gmail"]
sites: ["mail.google.com"]
open: Gmail
description: Google's Mail app organizes emails by category and tag, plus meetings
---
## What is it?
Gmail is Google's mail app, with the package name `com.google.android.gm`. You can also add other email accounts to manage together.

## Interface
The bottom two tabs: "Mail" and "Meetings."
- **Email**: The top left is the menu button ("Open drawer-style navigation bar"), the middle is the search box "Search Email," and the right side is the avatar ("Account and Settings"). The list begins with the current inbox name (e.g., "Main"), followed by summary rows for categories like "Dynamics" and "Promotions" (with new mail counts), followed by emails; There is a "Compose Email" button in the lower right corner.
- **Drawer**: Inbox categories (Main, Promoted, Social, Active); Under "All Tags," you can find starred, postponed, important emails, sent, scheduled, outbox, drafts, all emails, spam, deleted emails, manage subscriptions, create tags, and create custom tags; Under "Google Apps," there are calendars and contacts; At the bottom, there are "Settings" and "Help & Feedback," which you have to scroll down to see them.
- **Meeting**: There are options for "Start a new meeting" and "Join a meeting."

## Features
- **Mailing List**: Each email is on a single line, with element names linking "Unread," sender, subject, and summary; Date and star are separate elements. Click the sender's profile picture to select this one, not open it.
- **Search**: Tap the search box at the top to enter, which includes a back button, input box, and filter buttons: tags, sender, recipient, attachment.
- **Account**: Tap the avatar to open the account page: manage Google accounts, switch accounts, add other accounts, manage accounts on this device, and manage storage usage.
- **Settings**: At the bottom of the drawer, the first layer is "General Settings," one line per account, and "Add Account."

## Known Phenomena
- After opening or updating for the first time, the following will appear: the "Gmail Refreshed" introduction page ("Got it"), the page to manage all email addresses ("Go to GMAIL"), the system's notification permission prompt ("Forbidden," "Always Allow"), a card introducing meeting features ("Learn more," "Got it"), and a prompt card at the top of the list ("Close").
- System notification permission requests cannot read elements, and pressing the back button cannot close them; only buttons on the screen can be clicked.
- The first time I entered the "Meetings" tab, a pop-up popped up saying "Allow Gmail to get phone status" ("Cancel," "Grant permissions"), but the element could not be read.
- The account page cannot read elements, only the screen can be viewed.
- When the drawer or search page is opened, the mail list behind the element list is still there, and the drawer items are listed after the email.
- Pressing the back key in the mailing list will exit the app.
