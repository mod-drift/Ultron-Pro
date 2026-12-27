---
name: netflix
display: Netflix
packages: ["com.netflix.mediaclient"]
aliases: ["Netflix", "netflix", "Netflix", "Netflix"]
open: Netflix
description: Streaming TV Shows: Movie search, episode selections, and my playlists
---
## What is it?
Netflix is a global streaming platform app for movies and TV shows, with the package name `com.netflix.mediaclient`. Offers online streaming and offline downloads of movies, TV dramas, documentaries, and anime.

## Interface
When opening or switching apps for the first time, you often see the question "Who is watching?" (Who's watching?)」 User profile selection page.
- **Home**: The top is always the capsule navigation under "Series," "Movies," and "Categories." The top right corner displays the casting icon and a search magnifier. The top display currently features a major poster for the current promotion; The main section is displayed sequentially: "Continue Watching," "Hot Picks," "Today's Top 10 List," and "My List."
- **Bottom navigation**: includes "Home," "New & Hot," and "My Netflix (including downloads and playlists)."
- **Film Details Page**: At the top is the trailer or poster image, below which are the movie title, release year, rating label, season, and resolution (HD/4K), followed by two large black and white buttons: the white "Play" and the gray "Download." At the bottom of the detail page, there is a series selection (select from a dropdown menu by season), similar works, and cast and crew information.
- **Full-Screen Player**: Tap the screen to bring up the control bar: pause/play, fast rewind 10 seconds, fast forward 10 seconds in the middle; The bottom is the progress bar; The toolbar below provides "Lock," "Episode List," "Audio & Subtitles," "Playback Speed (0.5x to 1.5x)," and "Next Episode."

## Features
- **Profile Selection**:
  - If you stay in the profile selection grid after opening, click the target user's avatar to enter the homepage of that configuration. If the profile has a 4-digit security PIN set, you need to enter the PIN on the numeric keypad to unlock.
- **Search for films and genres**:
  - Click the top right corner to search for the magnifying glass, enter the film's original Chinese or English title, or the name of the actor or director. Search results are displayed in a poster grid.
- **Anthology and Season Changes**:
  - Scroll down the TV drama airplay page to the "Episodes" section, click the "Season 1" dropdown menu to switch to the target season, then click the specific episode row to start playing.
- **Set audio and subtitles**:
  - In the playback control bar, click "Audio & Subtitles" to open the options panel, and select the target original audio track (e.g., English 5.1) and the target subtitle (e.g., Chinese Simplified). After setting, tap Apply in the top right corner.

## Known Phenomena
- **DRM Screen Recording Black Screen (FLAG_SECURE)**: Due to digital copyright protection, the video playback area appears completely black in the accessible screenshot. **This is a normal protective phenomenon; do not mistakenly interpret it as a loading failure or crash**. The control interface depends on the control element tree and screen operations to complete.
- **Exit Playback Page**: In full-screen playback, press the system back button or click the left arrow "←" in the upper left corner to exit the player and return to the movie details page.
- **Offline Download Restrictions**: Some videos do not have a download button due to licensing reasons; Under mobile networks, you may see a message saying "Wi-Fi download only," which is part of system protection.
