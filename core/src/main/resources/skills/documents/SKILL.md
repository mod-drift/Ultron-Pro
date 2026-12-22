---
name: documents
display: Process PDF documents
description: Read it. PDF ,Split merge and hand the file to the user
aliases: ["Documents"]
terms: []
---
## The entrance.

Let's see where the document is.:
- Open links on the Internet:Use `web_navigate` Open,Internal browser can be displayed directly,
- Attachments from Users:Yes. `/workspace/inbox/`
- Downloaded files on the web page:Yes. `/workspace/downloads/`,Yes, it is. `web_downloads`

## Steps

1. Text Type PDF Use `run_bundled_script` Run! `scripts/extract_pdf.py`,`source` Fill `skills/documents`,File Path Relative `/workspace` Write:
- Full text:`args: ["inbox/a.pdf"]`
- Specify Page(From 1 Number,Writable `3``1-5``1,4,7-9`):`args: ["inbox/a.pdf", "--pages", "1-5"]`
- (JSON):`args: ["inbox/a.pdf", "--metadata"]`
- Long document saved as text:`args: ["inbox/a.pdf", "--out", "a.txt"]`,Again. `read_file` Segment reading,Or use it. `search_files`
- It's got a password.:Add `--password`
2. Output of every page by `--- page N ---` Start,
3.  `run_command` Write a little bit. Python,Call pypdf;New file in `/workspace` Down.
4. The files are for good use. `share_file`

## It's a place where you can make mistakes.

- Script exit code as 3,It means it's a scanned image. PDF;There's no text recognition on this machine.,,
- ,
- Scripts directly misspt page range when page range exceeds document page size,First `--metadata`

## How do you get it done?(Verification of evidence)

The text given corresponds to the original page in the script output,And it's written the page number.;The papers. `share_file` Success,Number and content of pages aligned with expectations(We can run over the new files again. `--metadata` Check page pages)

## When to stop, give it to the user.

The document has a password and the user has not given it.,,
