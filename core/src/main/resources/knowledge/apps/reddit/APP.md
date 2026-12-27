---
name: reddit
display: Reddit
packages: ["com.reddit.frontpage"]
aliases: ["Reddit", "reddit", "Red Di"]
open: Reddit
description: Community forums: Sections, posting, voting, comment replying, and private messages
---
## What is it?
Reddit is a global community forum and content aggregation app, named `com.reddit.frontpage`. Content is organized by subreddit (prefix `r/`), where users build community reputation (Karma) through posting, likes, polls, comments, and follow-up interactions.

## Interface
The bottom navigation includes five tabs: "Home," "Communities," "+ (Create Post)," "Chat," and "Inbox."
- **Home**: At the top left, you can switch between "Home (Choose Follow)", "Popular", and "Watch (Video Stream)"; On the right are the search magnifier and personal avatar. Post cards display the section name (`r/...`), poster, posting time, title, body or image/video, upvote/downvote button, total comments, and shares.
- **Community List**: You can view "Recently Visited," "Joined Communities," and "Custom Feeds." At the top of each section, you'll find a section banner, introduction, number of members, and a "Join" button.
- **Post Details Page**: Click the card to enter. The top is the full post body or full-width media, the bottom has sorting switches (Best, Top, New, Controversial), and the bottom half is a multi-level nested comment tree. Each comment has a folded vertical line to the left, with likes, downvotes, replies below, and shares.
- **Posting Editor**: Click the '+' in the bottom bar to enter. At the top is the section selector "Select a community," below is the post type selection bar (Text, Images, Video, Link, Poll), the middle is the title and body box, below is "Add tags and flair" as well as NSFW and Spoiler switches, and the upper right corner is the "Next / Post" publishing button.

## Features
- **Views and Upvote/Downvotes**:
  - Both posts and comments have up and down arrows: clicking the upvote arrow turns orange to indicate support; Click the downvote arrow to turn purple to oppose; Click the highlighted arrow again to revoke the vote.
- **Create a Post Process**:
  - Click the "+" bar at the bottom, then search for and select the target section under "Select a community" at the top.
  - Enter the required "Title"; Type the body, add images, or paste external links according to the selected type.
  - **Add Required Flair Tags**: Many sections require labeling. If the "Next" or "Post" in the upper right corner is grayed out and unclickable, you need to click "Add tags and flair" to select one (such as Discussion, News, etc.) from the sliding tab list at the bottom, then click "Apply" to apply.
  - Click "Post" in the top right corner to send it.
- **Post main post comments and tiered replies (Comment & Reply)**:
  - **Comment Posts**: Enter your content in the permanent "Add a comment" text box at the bottom of the post details page, then click the blue paper airplane/arrow on the right to appear.
  - **Reply to others' comments**: Click the arrowed "Reply" button below a specific comment card, then write and send in the pop-up reply box to generate a nested tree reply.
  - **Collapse Comment Tree**: Tap or long-press the comment body to collapse the comment and all its subordinate sub-replies into one line, making it easy to quickly skip to the next standalone main comment.
- **Ways and Operations to Accumulate Karma (Reputation Points)**:
  - Reddit Points are divided into Post Karma and Comment Karma.
  - New accounts should first accumulate points in the popular sector with a low entry barrier (such as `r/AskReddit`, `r/casualiama`, `r/aww`). Write constructive, highly resonant comments under active discussion posts (sorted by Rising or Hot) to get Upvotes, or share high-quality graphic content in sections that allow new users.
- **Search Scope**:
  - Homepage search is site-wide and global; After entering a specific section, the search bar prefix shows `r/Sector name`, and searches are limited to the current community's historical posts and comments.

## Known Phenomena
- **Status Residual**: If you stayed on a post or deep comment section last time, reopening it will directly return to that post. Press the "←" button at the top left to return to the upper section or homepage.
- **Adult and Spoiler Content Masking (NSFW / Spoiler)**: Content involving sensitive or spoilers is default to Gaussian blur. The card is marked with "18+" or "Spoiler"; you must click the middle "Yes / View" to confirm to remove the blur.
- **New Account and Karma Threshold**: Strict sectors (such as specific trades, questions, or technical sections) have registration days or minimum Karma filtering rules. If you don't meet the requirements, your post will be automatically removed by the AutoModerator bot, and you'll send a private message in Inbox explaining why.
- **Rating and notification pop-ups**: Frequently pops up in-app guidance cards like "Rate Reddit" and "Enable notifications"; you need to close them by clicking "Not now" or "No thanks."
