---
name: purge-method
display: tiptips correction method
description: changes a system hint that is written by others, / host configuration, which is followed before and after: first, then back up, change one place only, finish, and roll back. This applies to any local tip file.
---

# Prompt word review and modification method

The first thing you want to do is to change the hint. The first thing you want to do is not break the ** with the things that are still in use.
The process was derived from the host patch, which removed the offensive component and left the engineering component behind.

## Entrance

- The user says, "Look at this hint, " " "help me change the setup, " " why does it always go back to this?"
- The user mentions a certain directory, a certain `.md`/`.json` configuration, or a certain App prompt word file.
- Before you move any files that are not in the plugin directory.

## Steps

1. **: Sweep the directory with `scan`, get the candidate files and hits; and use `read_part` to read only the first dozen lines.
   The first thing to say is whether this is a "system-based hint" "user data" or "procedure code" -- the three things are completely different.
2. ** says what to change: "Now, this is how it is, and why it is."
   The unalterable (e.g. in APK, in read-only partitions) said on the spot, don't try hard.
3. ** backup **: `backup` copys the original file to the plugin's own backup directory and notes the path you return.
   Do not take step 4 without backup.
4. ** is replaced by one **: one paragraph at a time, `patch` is replaced by ** (not regular) ** and `expect` is filled:
   You expect only 1s to appear here. `patch` will be back-up first; the match does not equal to `expect` when it doesn't write a word, it's intentional.
5. **: Say "how to change the judgment." Run the run. If you can't run, at least compare it: read it before, read it after.
6. **: Tell the user the backup path. To return, use `restore` (it will leave one copy of the current content, and the rollback itself can be withdrawn).

## Where to go wrong

- ** considers "not found" as "not present" **: the scan has suffixes and keyword limitations, but the failure to scanned means it has not been scanned.
- **Too many changes at once**: When three changes are broken, you don’t know which one is broken.
- **: This is the only irreversible error, and the rest can be re-played. `patch` will automatically back up, but do not bypass it by hand.
- **`find` It's a regular writing.**：`patch` It's a word match. Write. `.*` They'll find the two characters, not the matching.
- **`expect` Not filled**: 20 words appear in the sentence list.
- **The program code was changed but treated as a prompt**: Strings in the code are often compiled into the product, and the source code will not take effect if it is changed.
- **Expanding scope beyond authority**: The user asks for a file, do not change the entire directory.

## How to calculate it?

- Explain clearly which file and paragraph were changed, and what they were before and after the changes.
- The backup path has been written out and users can restore it according to it.
- The change has been verified: the number of matches printed by `patch` is in line with expectations, and it has been read back using `read_part` after the change.
- The user gets the backup path and knows how to use `restore`.
- Do not touch files that the user did not ask you to touch.

## When to stop and hand it over to the user

- The file is not in the readable range (in APK, read-only partition, root required).
- There are several interpretations of the position to be changed, and the wrong choice is costly.
- The user wants the effect of "freedom" and this is more than a text file can do — simply, don't go around.
- The file to be moved is the user ' s own data (chat records, photos, accounts), not configuration.
