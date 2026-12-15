# Android Home Screen Widgets

- [Adding a Widget](#adding-a-widget)
- [Widget List](#widget-list)
- [Refreshing](#refreshing)
- [Troubleshooting](#troubleshooting)

The CWOC Android app provides home screen widgets that show your chits without opening the app. Widgets read from the app's local database, so they work offline and show whatever was last synced (see [Mobile Sync](/frontend/html/help.html#mobile-sync)). Widgets are an Android-only feature. The web and mobile browser versions have no home screen widgets.

## Adding a Widget

1. Long-press an empty spot on your phone's home screen and choose **Widgets**.
2. Scroll to **CWOC** and drag the widget you want onto the home screen.
3. **Checklist**, **Project Progress** and **Weather** open a picker when placed, so you can choose which checklist, project or location the widget shows. The others start showing data straight away.

Every widget except **New Chit** and **HST Time** shows **Please log in** until you sign in to the app.

## Widget List

| Widget (name in picker) | What it shows | Tapping it |
|---|---|---|
| **Omni View** | A scrollable list of up to 20 non-archived chits, using your [Omni View](/frontend/html/help.html#omni-view) locked filters. Sorted by priority, then by most recently modified. Each card shows the category color, title, status, due date and priority. Shows "No chits match current filters" when nothing matches. | A card opens that chit in the [Chit Editor](/editor). |
| **Checklist** | The unchecked items of one checklist chit you choose, with nesting shown as indentation. Tick an item's box to check it off right on the home screen; the change syncs like any other edit. If the checklist chit is deleted, it shows "Checklist unavailable — reconfigure". | **+** opens the checklist in the editor to add items. An item's text opens the editor. |
| **Today's Calendar** | Up to 5 of today's calendar chits, in start-time order, with their start time (or "All day"). Shows "No events today" when there are none. | An entry opens that chit in the editor. |
| **Upcoming Tasks** | Up to 5 tasks with status ToDo or In Progress, sorted by due date, with the due date. Shows "All caught up!" when there are none. | A task opens it in the editor. |
| **Upcoming Alarms** | The next 3 alarms with a live countdown. It refreshes every minute when the nearest alarm is under an hour away, and every 15 minutes otherwise. Shows "No upcoming alarms" when there are none. | An alarm opens its chit in the editor. |
| **Project Progress** | One project you choose: its title, a progress bar of completed child chits (in the project's color, or brown by default) and "X of Y" complete. If the project is deleted, it shows "Project unavailable — reconfigure". | Opens the project in the app. |
| **Weather** | Current temperature (in your [unit system](/frontend/html/settings.html#unit-system)), a condition icon and a short description for the location you choose (from your [Saved Locations](/frontend/html/help.html#saved-locations)). If the latest fetch fails, it keeps showing the last reading with an "Updated: HH:mm" time. | Opens the [Weather](/frontend/html/help.html#weather) page in the app. |
| **Weekly Overview** | A 7-day strip with the number of chits on each day. Today is highlighted. The week starts on the day set in [Settings → Views](/frontend/html/settings.html#calendar). It moves to the next week automatically at midnight when the week ends. | A day opens the calendar on that day. The strip as a whole opens the week view. |
| **HST Time** | The current [Holeman Simplified Time](/frontend/html/help.html#clocks) as a bar that fills across the day, with the time as text (e.g. `52.431 sd`). It updates every second while the screen is on. | — |
| **New Chit** | A small hexagonal **+** button. | Opens the editor to create a new chit. |

## Refreshing

Widgets refresh on their own:

- after every sync with the server,
- after you create, edit or delete a chit in the app,
- every 30 minutes in the background.

Upcoming Alarms, Weekly Overview and HST Time also run the extra timers described in the [Widget List](#widget-list).

## Troubleshooting

- **A widget is blank or says "Couldn't add widget":** update to the latest app version, then remove the widget and add it again.
- **Weather: "Location could not be found":** the widget looks up a saved location's address through your CWOC server. It tries the same simplified versions of the address the web uses (without the zip code, just city and state, and so on). If every version fails, check the address in [Saved Locations](/frontend/html/help.html#saved-locations), or type a city into the custom location box instead.
- **"Please log in":** open the app and sign in. The widget updates on the next sync.
- **"... unavailable — reconfigure":** the checklist or project the widget pointed at was deleted. Remove the widget and add it again to pick a new one.
- Every widget writes what it does to the client log, with lines starting `[Widget:<name>]`. When reporting a widget problem, the server's client log will show exactly what the widget did.
