---
name: google-calendar
display: Google Calendar
packages: ["com.google.android.calendar"]
aliases: ["Google Calendar", "Google Calendar", "Google Calendar", "Calendar"]
sites: ["calendar.google.com"]
open: Google Calendar
description: Scheduling and time management: event creation, multi-view switching, and reminders
---
## What is it?
Google Calendar is Google's official calendar and time management app, with the package name `com.google.android.calendar`. Website knowledge can be found in `calendar.google.com`. Supports creating calendar events, to-do tasks, and viewing schedules on your phone.

## Interface
On the left side of the top bar is the hamburger sidebar menu, in the center is the current month title (click to expand calendar to quickly jump to date), and on the right are a back to "Today" button (with a calendar icon with the current date), a search magnifier, and an account avatar.
- **Side drawer**: Toggle the main view: "Schedule (continuous stream)", "Day", "3 Days", "Week", "Month"; Below is a list of multi-choice boxes for each Google account and its sub-calendars (Personal Events, Tasks, Tasks, Birthdays, Public Holidays).
- **Floating Create Button (+)**: The colorful "+" button at the bottom right corner pops up the "Event" and "Task" options.
- **Event Details Page**: Click any calendar block to slide to a full-screen page, displaying the title, start and end time periods, location, Google Meet meeting link, participant list (including response status: accepted/pending/declined), and detailed notes. At the top, there is a pencil edit icon and a three-dot delete menu.

## Features
- **Switch view to view schedules**:
  - To find a day's schedule, it is recommended to switch to the "Day" or "Schedule" view in the sidebar and scroll vertically along the timeline to read event details and conflicting periods.
- **Create a new event**:
  - Click the "+" at the bottom right to select "Events," then enter the schedule title at the top.
  - **Time Setting**: By default, it is not an all-day event. For specific time schedules, click the start and end time scroll wheels to adjust precisely; For all-day tasks, enable the "All-day" switch.
  - **Add Location and Notifications**: Type the address in "Add Location" and set it to push reminders 10 minutes or 1 day in advance.
  - Click "Save" at the top right to complete the creation.
- **Delete and modify duplicate events**:
  - Click the event card to enter, then tap the three-dot menu in the upper right corner and select "Delete." For recurring schedules, the system will pop up confirmation boxes: "This event only," "This event and all subsequent activities," and "All activities." You must select exactly according to the task instructions.

## Known Phenomena
- **Multiple accounts and hidden calendars**: If your phone is logged into multiple Google accounts, events may belong to different work or personal calendars. If a scheduled schedule is not visible in the main view, first open the side drawer to ensure the target calendar checkbox is active.
- **Permission Interception**: For the first time, you may request the "Calendar Read and Write" system permissions.
