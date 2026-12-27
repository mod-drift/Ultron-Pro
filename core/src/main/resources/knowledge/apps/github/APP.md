---
name: github
display: GitHub
packages: ["com.github.android"]
aliases: ["GitHub", "github"]
sites: ["github.com"]
open: GitHub
description: Code hosting and open-source collaboration: repository, issues, pull requests, and notifications
---
## What is it?
GitHub is a developer code hosting and project collaboration platform app, with the package name `com.github.android`. Website knowledge can be found in `github.com`.

## Interface
The bottom navigation includes four tabs: "Home," "Notifications," "Explore," and "Profile."
- **Homepage**: Displays the "My Work" shortcut: Issues, Pull Requests, Discussions, Repositories, Organizations, Starred. Below is a pinned warehouse (Pinned).
- **Repository Page**: Displays the repository owner/name and branch switcher at the top; Below are tabs labeled "Code," "Issues," "Pull Requests," and "Discussions."
- **Notification Page**: Categorized by Inbox, Saved, or Done, quickly swipe to mark notifications as Done or view later.
- **Pull Request (PR) and Issue Details**: Display title, status logo (Open, Merged, Closed), sender and timestamp, timeline dialogue, Reviewers, and Checks. The PR details page includes "Files Changed" and "Commits."

## Features
- **Browse code and branches**:
  - After entering the repository, click the branch dropdown menu to switch between specific development branches or tags. Click the directory in the file tree to dive deeper, then click the source file to read the rendered code or Markdown instructions.
- **Handling and responding to Issue/PR**:
  - Type your reply text in the comment box at the bottom of the issue or PR, then click "Comment" to submit.
  - Maintainers click "Close issue" at the bottom to close the issue; When the PR interface meets the merge conditions and CI is fully green, you can click "Merge pull request" and confirm the merge.
- **Two-Factor Authentication (2FA / GitHub Mobile)**:
  - When logging into GitHub on a computer, the mobile version often pops up in full screen with the prompt "Are you trying to log in?" Includes double-digit matching verification; authorization is completed by clicking the number on the phone screen that matches the computer.

## Known Phenomena
- **Status Retention**: Exit and reboot often remain in the Diff view of the last viewed specific Issue or line of code. Clicking "←" in the upper left corner returns layer by layer to the repository homepage.
- **CI Check Folding**:P If R's Checks module contains multiple automated workflows and only shows summary status (e.g., "13/14 passed"), you need to click the entire row to enter the secondary page to see which item failed.
- **Merge Method Selection**: When clicking Merge Pull Request, if the repository supports multiple merge strategies, menus like "Create a merge commit," "Squash and merge," and "Rebase and merge" will pop up. Be sure to select the target mode.
