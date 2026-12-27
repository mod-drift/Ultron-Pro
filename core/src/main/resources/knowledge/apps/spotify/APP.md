---
name: spotify
display: Spotify
packages: ["com.spotify.music"]
aliases: ["Spotify", "spotify", "Sound field"]
open: Spotify
description: Music and podcast streaming: song playback, playlists, search, and library
---
## What is it?
Spotify is a music and podcast streaming app named `com.spotify.music`. Supports listening to global singles, albums, custom and recommended playlists, and various podcasts.

## Interface
The bottom navigation usually consists of three tabs: "Home," "Search," and "Your Music Library" (some versions have four, including "Create").
- **Home**: The top left side shows the avatar (go to Settings and Profile), with the 'All', 'Music', and 'Podcasts' filter capsule in the middle; The main content is the recently played album/playlist grid and personalized recommendation streams.
- **Search Page**: At the top is the search bar "What do you want to hear?" , click to enter the input interface, where various browsing categories (trend, podcast, charts, etc.) are laid out below.
- **Your Music Library**: At the top, you can filter by "Playlists," "Podcasts," "Artists," and "Albums" to display your favorites, custom playlists, and podcasts you follow. The "+" in the upper right corner allows you to create a new playlist.
- **Mini Playback**: Hovers above the bottom navigation bar, showing the current cover, song title, artist, and play/pause buttons.
- **Full-Screen Player**: The top features a large cover, the middle shows the song and artist name, plus sign/heart icon for favorites, and below is the progress bar, shuffle play, previous track, play/pause, next track, and single loop icons. Swipe up to expand real-time synchronized lyrics.

## Features
- **Anti-full-screen occlusion and state restoration**:
  - If the full-screen player was expanded when you exited last time, reopening it may directly stay on the large cover full-screen player, **blocking the bottom navigation bar**. At this point, you must first click the downward arrow "V" in the upper left corner or swipe down from the top to collapse the player into a mini bar at the bottom to see the Search and Music Library entrance.
- **Precise Search and Playback**:
  - Enter the song or artist name in the search bar. The results page uses the top capsule to precisely switch between "Singles," "Artists," "Playlists," and "Albums," avoiding mistakes in the overall results.
  - Click on the artist to enter their homepage, where the "Popular" chart is listed above.
- **Manage Playlists and Favorites**:
  - Click the three-dot menu on the right side of a song to "Add to Playlist," "Add Liked Song," "View Artist," and "View Album."
  - In "Your Music Library," click "+" to enter the playlist name, then click "Create" to create a new playlist.
- **Device Connection**: Device icons (speaker/monitor icons) on the minibar or fullscreen page allow switching audio output devices (local, Bluetooth headset, LAN speaker).

## Known Phenomena
- **Free Version Limitations**: Free mobile accounts usually enter 'Shuffle mode' and cannot accurately play non-recommended singles; There is a limit to the number of cuts per hour (usually 6 times); after using it up, the next button is disabled and grayed out.
- **Audio/Video Ads**: Free accounts will display full-screen ads during song cuts or scheduled playback; skipping or dragging the progress bar is prohibited during ads.
- **Premium Promotion Blocker**: Frequently pops up full-screen pop-ups for "1 month free trial" or "upgrade to Premium." You need to click the "×" at the top right or the "No/Skip" button at the bottom to exit.
- **Offline and Downloading**: Downloading songs/playlists for offline listening is a Premium membership. The download switch for free accounts is grayed out or a payment prompt will pop up.
