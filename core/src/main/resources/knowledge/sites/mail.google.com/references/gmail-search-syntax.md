# Gmail search syntax

You can enter a search box at the top, or encode it and place it after the `#search/` of the address. Multiple conditions are separated by spaces and must be met simultaneously.

| What do you want to check | Writing method |
|---|---|
| Location | `in:inbox`、`in:sent`、`in:drafts`、`in:trash`； `in:anywhere` Even spam and deleted emails are checked |
| Status | `is:unread`、`is:starred`、`is:important` |
| Tags and Classifications | `label:work`、`category:promotions`、`category:social` |
| Sender, Recipient, CC | `from:alice@example.com`、`to:`、`cc:` |
| Topic | `subject:invoice` |
| Attachment | `has:attachment`； `filename:pdf` By attachment name or type |
| Size | `larger:5M`、`smaller:1M` |
| Relative time | `newer_than:7d`、`older_than:30d`； Units: d days, m months, y years | 
| Absolute date | `after:2026/02/01`、`before:2026/03/01` |
| Any of these conditions | `from:alice OR from:bob` |
| Exclude | `-from:noreply@` |
| Group | `(from:alice OR from:bob) subject:meeting` |
| The whole sentence | `"exact phrase"` |

Example: Unread emails from the most recent day, excluding promotion categories: `is:unread newer_than:1d -category:promotions`
