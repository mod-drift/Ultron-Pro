---
name: instagram
display: Instagram
packages: ["com.instagram.android"]
aliases: ["Instagram", "instagram", "IG", "ins", "Photo wall"]
sites: ["instagram.com"]
open: Instagram
pace: careful
description: Images and Reels short video socializing: feeds, stories, exploration, and private messages
---
## What is it?
Instagram is a global photo and short video social platform app, named `com.instagram.android`. Website knowledge can be found in `instagram.com`. Because the platform has strict anti-crawling mechanisms, browsing should maintain a moderate pace (`pace: careful`).

## Interface
The bottom navigation includes five tabs: "Feed," "Explore," "+ (Create)," "Reels," and "Profile."
- **Feed**: The top left side is the Instagram header, and the right side features a notification heart and private message chat entry (paper airplane/Messenger icon). At the top is a horizontally scrolling circular "Stories" profile bar; The main content is a single-column text/video information stream.
- **Post Card**: At the top are the publisher's avatar, username, location, and a menu with three dots; The middle section features single images, multi-image carousels (with small dot indicators at the bottom) or videos; Below are heart-shaped likes, bubble comments, paper airplane sharing, bookmark saves, and below that are the number of likes, the main caption, and 'View all X comments.'
- **Explore Page**: Grid tiles popular images and short videos, with a global search box at the top.
- **Reels Interface**: Full-screen immersive vertical video streaming, with vertical right columns for likes, comments, shares, favorites, and audio recordings.
- **Direct Messages**: Enter from the paper airplane at the top right of the homepage, containing a list of recent conversations, a follower activity circle, and a search box.

## Features
- **Prevent state residual and hierarchical returns**:
  - When opening the app, if you stay on a full-screen Reels playback page or an in-depth private message, the bottom navigation may be hidden. Click the back arrow "←" in the upper left corner or press the system back key to exit the current module and return to the main homepage.
- **Browse Stories**:
  - Tap the avatar circle to enter Stories. After displaying each photo for a few seconds, Kuaipai automatically cuts out the next one; Tap the right half of the screen to quickly jump to the next one, tap the left half to rewind the previous one; Swipe down from the top to close the Story.
- **Multi-image Carousel Browsing**:
  - When encountering carousel posts with small dot indicators, **swipe left** horizontally in the image area to browse multiple subsequent images or accompanying videos.
- **Interaction and Comments**:
  - Double-click the image or tap the heart icon to complete the like; Tap the bubble icon to slide out of the comments drawer, write a reply in the bottom input box, and click "Post."

## Known Phenomena
- **Screenshot Strategy and All-Black Confusion (FLAG_SECURE)**:
  - Most regular information feeds and public post pages can read the images normally on most devices, so you can still try screenshots and visual analysis as usual.
  - However, in Vanish Mode, View Once media, or strict privacy mode on some models, the system will enable `FLAG_SECURE` anti-screenshot protection, causing screenshots to appear completely black.
  - **If you encounter a completely black screen, do not be confused or mistakenly consider it a crash or freeze**: At this point, you can seamlessly switch to reading accessible node text (`interfaces`) to recognize interface elements and text content, or directly press the back key to exit the protected interface. A single media screenshot in a private message may also remind the other party not to trigger unless necessary.
- **Pace Careful**: Continuous high-speed likes, frequent rapid swiping, or mass private messages in a short period will trigger "Please try again later" actions and be intercepted. Leave a gap between actions.
- **Private message entry is not in the bottom bar**: Instagram has no separate private message tag in the bottom bar; the private message entry is fixed at the top right corner of the homepage. If you are not currently on the homepage tab, you must first switch to the first "Home" tab at the bottom to see the private message portal.
- **Save login info and sync with contacts pop-up**: After logging in or updating, you often get a pop-up asking "Do you want to save your login information?" The full-screen "Find your Facebook friends" prompt requires clicking "Not Now" to skip it.
- **Full-screen posting mode**: Click the middle "+" to enter the full-screen camera or gallery selector, then tap the "×" in the upper left corner to cancel and exit.
