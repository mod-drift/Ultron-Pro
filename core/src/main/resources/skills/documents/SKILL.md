---
name: documents
display: Processing PDF documents
description: Read PDF text, retrieve and view document information page by page, split and merge files, and then deliver them to users
aliases: ["Read PDF", "PDF to text", "Merge PDF"]
terms: ["PDF", "Document", "Extract text", "By page", "Merged", "Split", "Scanned copy"]
---
## Entrance

First, let's look at where the documentation is:
- Public links online: Open with `web_navigate`, which can be directly displayed by the built-in browser, just read the page.
- Attachments sent by users: in `/workspace/inbox/`.
- Files downloaded from web pages: In `/workspace/downloads/`, you can use `web_downloads` to check download history.

## Steps

1. For text-type PDFs, run `scripts/extract_pdf.py` with `run_bundled_script`, `source` fill in the `skills/documents`, and the file path is relatively `/workspace` Write:
   - Full text: `args: ["inbox/a.pdf"]`
   - Specify the page (count from 1, can write `3`, `1-5`, `1,4,7-9`): `args: ["inbox/a.pdf", "--pages", "1-5"]`
   - Title, author, page number, and other information (JSON): `args: ["inbox/a.pdf", "--metadata"]`
   - Long documents are first saved as text: `args: ["inbox/a.pdf", "--out", "a.txt"]`, then read in `read_file` sections, or use `search_files` to find keywords.
   - With password: add `--password` and password.
2. In the output, each page starts with `--- page N ---`, and when quoting, write the page number accordingly.
3. Split, merge, and pull pages to write a short Python section using `run_command`, then call pypdf; The new file is placed under `/workspace`.
4. Submit the completed file to the user using `share_file`.

## Places prone to errors

- The script exit code is 3. No selectable text is available, indicating it is a scanned image-type PDF; The device does not have text recognition; it can only look at page images or inform users of this. When some pages have no text, the script will report those pages separately.
- The order in tables and multi-column layouts is often messy; before quoting numbers from tables, you have to compare them with the original page.
- If the page number range exceeds the document page count, the script will immediately throw an error. Use `--metadata` to check the page count first.

## How to Calculate Completion (Verify Evidence)

The provided text can be mapped to the original page in the script output, with page numbers written; The submitted file `share_file` succeeded, with the number of pages and content matching expectations (you can run the new file again `--metadata` check the page count).

## When to stop and hand over to users

If the document has a password but the user hasn't given it, or if the user needs to decide which pages to keep and in what order to merge, ask the user first.
