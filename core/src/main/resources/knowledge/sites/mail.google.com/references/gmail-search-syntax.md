# Gmail Search Syntax:

You can enter top search boxes，It can be encoded and placed at the address. `#search/` ，

| What are you looking for? | Writing |
|---|---|
| Location | `in:inbox``in:sent``in:drafts``in:trash`；`in:anywhere` Even spam and deleted. |
| Status | `is:unread``is:starred``is:important` |
| Labels and Classifications | `label:work``category:promotions``category:social` |
|  | `from:alice@example.com``to:``cc:` |
| Theme | `subject:invoice` |
| Annex | `has:attachment`；`filename:pdf` By Annex Name or Type |
| Size | `larger:5M``smaller:1M` |
| Relative Time | `newer_than:7d``older_than:30d`；Units d m y Year |
| Absolute date | `after:2026/02/01``before:2026/03/01` |
| Either | `from:alice OR from:bob` |
| Exclude | `-from:noreply@` |
| Group | `(from:alice OR from:bob) subject:meeting` |
| Full sentence | `"exact phrase"` |

Example：Unread emails for the last day，Exclude Promotion Classification：`is:unread newer_than:1d -category:promotions`
