---
name: google-maps
display: Google Maps
packages: ["com.google.android.apps.maps"]
aliases: ["Google Maps", "Google Maps", "Google Maps", "maps", "Maps"]
sites: ["maps.google.com"]
open: Google Maps
description: Map navigation, route planning, location search, and nearby exploration
---
## What is it?
Google Maps is Google's Maps and Navigation app, with a package name `com.google.android.apps.maps`. Website knowledge can be found in `maps.google.com`. Provides global map browsing, location search, multi-method route planning, and real-time voice navigation.

## Interface
At the top is a global search box called "Search here," with a microphone and personal account avatar on the right. Below the search box are quick capsule categories (dining, fuel, convenience stores, coffee, hotels, etc.).
- **Base Map Master**: There are layer toggle buttons in the upper right corner of the map (default, satellite, terrain, bus, real-time traffic conditions), and a compass and a "Position to Current Location" scope icon in the lower right corner.
- **Bottom navigation**: includes "Explore," "Go," "Saved," "Contribute," and "Updates."
- **Location Information Drawer**: After tapping a landmark pin on the map or searching for a selected location, a half-screen detail card appears from the bottom, displaying the location name, total overall ratings and reviews, business status, category, directions, start, call, save, and share. Drag up to expand detailed business hours, official website, menu, user photos, and crowd charts.
- **Route Planning Panel**: At the top, there are two input boxes (starting point defaults to "Your Location," and the end point is the destination), and below are the mode switching icons (driving, bus/subway, walking, ride-hailing, cycling). Each method lists recommended routes, estimated travel times, mileage, and road condition colors (green for smooth traffic, yellow for slow driving, red for congestion).
- **Turn-by-turn Navigation**: Click the green "Start" to enter the full-screen dark HUD navigation. The top displays the next turn-in arrow and distance, the bottom shows remaining time, estimated arrival time, and distance. On the right side, there is a muted speaker, traffic condition search, and a red "Exit (X)" button.

## Features
- **Prevent lingering residue and close shields**:
  - If you are stuck on the large card or a route panel from the last query location during startup, the base map will be covered extensively. Click the top left corner to return to "←" or tap the horizontal bar at the top of the half-screen card to scroll down to collapse to resume global search.
- **Location Search and Detailed Reading**:
  - Type merchant, building, or full address in the search bar, then click the target directly in the dropdown matching list.
  - To view business hours and phone numbers, you need to swipe up to expand the location details page and click the "Business Hours" dropdown arrow to see the exact opening hours from Monday to Sunday.
- **Multi-mode route comparison**:
  - Click the blue "Directions" button to enter the planning page, then click the bus, walk, or drive icon according to your task requirements.
  - In bus mode, clicking on a specific plan opens detailed transfer stops, schedules, walking directions, and fare information.
- **Start-Stop Navigation**:
  - Click "Start" to enter real-time simulation or real machine booting; If you only want to view the route description without entering the navigation, click "Steps and More" to view the full text node.
  - **Exit Navigation**: On the HUD interface, you must click the cross "X" at the bottom left or bottom right and confirm "Exit Navigation." Do not perform other unrelated tasks directly in the navigation stream.

## Known Phenomena
- **Location Permissions and GPS Activation Popups**: When precise positioning is not authorized or when system GPS is disabled, a low-level system dialog often pops up. You need to click "OK" or "Allow when using the app."
- **Map pin overlap and multiple targets**: Multiple red dot pins will appear in dense commercial area searches. Swipe left or right on the bottom card to switch between them to see different results.
- **Offline Map Reminders**: During network fluctuations or when planning a long-distance route for the first time, you may be prompted to "Download offline maps." Click "Later" to skip it.
