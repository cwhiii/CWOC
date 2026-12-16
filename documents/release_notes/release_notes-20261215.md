# Release Notes — 2026-12-15
- Overhauled badge detection: stricter label-based detectors for flights, hotels, rentals, events, restaurants and packages, 30-day retention, a "Complete" section, and one-time cleanups of false positives

## cwoc_server-20261215_1853
Badges: finished badges of every kind (passed reservations, delivered packages, items with no email for 30 days) now move to the "Complete" section (renamed from "Recently Completed") instead of being hidden; previously hidden badges are restored there. Web, mobile and app.
## cwoc_server-20261215_1850
Badges: every badge is now kept until 30 days after the date of the thing (the check-out, flight, event or reservation date found in the email, the delivery date for packages, or the email date otherwise), and passed reservations move to Recently Completed. Empty categories are hidden on web, mobile and the app.
## cwoc_server-20261215_1843
Badges: credit card payment, statement and rewards-card emails no longer create hotel, flight, rental, event, restaurant or transit badges (server, web and app), and existing ones are removed on the next server start. The "Show Completed Badges From Last" dropdown now saves (it was sending a PUT the server rejects with 405).
## cwoc_server-20261215_1839
Badges: detectors for flights, hotels, rentals, events, restaurants, Lyft, Walmart, Target, FedEx, DHL, OnTrac and LaserShip now require a label like "Confirmation #", "Flight UA 123" or "Tracking number" before the code, which stops ads and rewards mailers from creating badges (server, web and app). Badge age now uses the email's sent date, any badge with no email for 30 days is archived, and a one-time cleanup removes existing false positives and fixes badge dates.
## cwoc_server-20261215_1642
Badges: undelivered packages now stay for 30 days without a new email before being archived; delivered packages are still archived after 14 days.
## cwoc_server-20261215_1641
Badges: packages with no new email for 14 days are archived as stale, old re-synced package emails no longer create badges, and the web Badges page now scrolls so the last row is visible.
## cwoc_server-20261215_1635
Badges: UniUni codes must now contain at least 6 digits, so letter-heavy ad and link tokens (e.g. UUJZ7NYVSRBXDW) no longer register as packages.
## cwoc_server-20261215_1633
Badges: on the next server start, a one-time cleanup re-checks every stored badge against its source email and deletes the ones the stricter detectors no longer match.
## cwoc_server-20261215_1631
Deleted Chits page: Restore and Delete buttons are now compact so both fit inside the Actions column with a margin.
## cwoc_server-20261215_1626
Badges: UniUni, USPS and USPS Intl detectors now require the carrier to be named in the email, which removes false positives. "Will be delivered" and "not delivered" no longer mark packages delivered, and delivered packages are archived after 14 days.
## cwoc_server-20261215_1625
Deleted Chits page: Restore and Delete buttons are now the same width.
## cwoc_server-20261215_1621
Sidebar Weather button: click now opens the quick weather modal, and Shift+click (long-press on mobile and in the app) opens the full Weather page. Help docs updated.
## cwoc_server-20261215_1619
Sidebar: People now has its own full-width row at the top, and Rules sits next to Badges, on web, mobile web and the Android app.
## cwoc_server-20261215_1618
Deleted Chits page: Status, Priority and Severity are now hidden at every width, and the table uses a fixed layout so it always fits its panel with wrapped text.
## cwoc_server-20261215_1617
Deleted Chits page loads much faster: `/api/trash` now returns only the columns the list shows (not email bodies or attachments) and a 500-character note preview. On narrow screens the table now fits the width, hiding Status, Priority and Severity (and Note and Tags on phones) and showing icon-only buttons.
## cwoc_server-20261215_1616
Sidebar buttons reordered on web, mobile web and the Android app (People & Badges, Maps & Weather, Calculator & Clock, Audit Log & Trash, then Rules). Custom Objects and Kiosk were removed from the sidebar and now live together in the Administration tab's Tools section; a new Audit Log sidebar button was added.
## cwoc_server-20261215_1602
Weather page: week separator lines now fade out when they scroll under the location column, only the default location shows weather on every day (other locations only on days with a chit there), and the 1-day weather lookup no longer overwrites the 16-day forecast cache (which left mobile web with one date column). The Android Weather screen was rebuilt to match: sticky date header, full-height week lines, colored temps, and chit-day-only blocks.
## cwoc_server-20261215_1539
Added the D hotkey on the web Calendar tab to jump to today in the current period, and listed D and the Left/Right arrow keys in the hotkey reference overlay.
## cwoc_server-20261215_1535
Fixed the calendar Left/Right arrow keys doing nothing on desktop, where the always-open sidebar was wrongly blocking them.
## cwoc_server-20261215_1530
Fixed chits staying visible in the web dashboard (including Calendar views) after right-click Delete until a refresh: the dashboard now skips chits flagged as deleted when it redraws.
## cwoc_server-20261215_1525
Fixed Audit Log "Revert to Before This Edit" failing with "[object Object]": the revert now converts tags to the format the backend accepts, and validation errors are shown as readable text.
## cwoc_server-20261215_1522
Fixed drag and drop in Calendar views (month, week/day timed, all-day) blanking the dragged chit: the drop sent only the dates to a PUT that replaces every field, wiping the title, tags and notes. It now sends the full chit, and point-in-time chits move correctly in month and all-day drags.
## cwoc_server-20261215_1519
In the web Calendar views, the Left and Right arrow keys now go to the previous and next day, week, month or year.
## cwoc_server-20261215_1517
Fixed the profile picture missing from the header avatar on all platforms: /api/auth/me and the switchable-users list now include profile_image_url (alias of image_url), which the web and Android clients read.

## cwoc_server-20261215_1439
Weather forecasts for the app now geocode saved locations with the same progressive fallback as the web (full address, no zip, city/state), so all saved locations appear instead of only the ones that geocoded on the first try.
## cwoc_app-20261215_1439
App weather button no longer fails with "unexpected URL scheme" (it read the server URL from the wrong prefs file), and the modal no longer sends the device token to Open-Meteo.
## cwoc_app-20261215_1435
Fixed an app build error in StandaloneAlertRepository (misplaced @Suppress annotation).

## cwoc_app-20261215_1425

Weather widget (and other configurable widgets) now redraw right after the config screen saves, instead of staying on "Weather unavailable".

## cwoc_app-20261215_1423
Fixed a crash when adding an independent alarm in the app: the create response carries no `data` map, so the new alarm was cached with `null` data; the app now caches the fields it sent, and the alarm card treats missing data as empty.
## cwoc_server-20261215_1415
With several tabs open, the tab you are using now rings alarms: focusing or showing a tab makes it the lead tab (Web Locks `steal`), and the previous one steps down.
## cwoc_server-20261215_1412
Every open tab now shows a due alarm itself (only one tab plays the sound), instead of relying on the sound-playing tab to pass it on; web tabs reload independent alarms when the server reports a change; and every web alarm step is logged to the client log (`web-alarms`) for diagnosis.
## cwoc_app-20261215_1404
New alarms in the app (independent board, Quick Alert, chit editor) start with no repeat days and Ephemeral on; picking a time no longer adds today, and Quick Alert has the 🗑 button.
## cwoc_server-20261215_1404
New alarms (chit editor, independent board, Quick Alert) now start with no repeat days, so they ring once, and with Ephemeral on. Picking a time no longer adds today's day. Adding a repeat day turns Ephemeral off; removing the last day leaves it off until you click 🗑, and the tooltip explains each state.
## cwoc_app-20261215_1358
The app no longer removes Ephemeral Alarms itself; the server does it when the Dismiss is reported. The 🗑 explanation no longer mentions snoozing.
## cwoc_server-20261215_1358
Fixed Ephemeral Alarms not being removed on dismiss: the server now removes the alarm (or deletes the independent alarm) when any device reports the dismiss, and logs each removal with `[Ephemeral]`. The 🗑 tooltip no longer mentions snoozing.
## cwoc_app-20261215_1343
Added the Ephemeral Alarm 🗑 button to the app (independent alarm cards and the chit editor's Alerts zone): dismissing an ephemeral alarm from its notification removes that alarm, or deletes the independent alarm.
## cwoc_server-20261215_1343
Added the Ephemeral Alarm: each alarm has a 🗑 button between its time and the ❌ delete button (off by default, red when on, locked off while repeat days are set). Dismissing it (not snoozing) removes just that alarm from its chit, or deletes the independent alarm.
## cwoc_server-20261215_1324
Fixed confirmation dialogs (merge tag, delete tag) appearing underneath the tag edit modal: the shared confirm/prompt/unsaved overlay now sits above regular modals.
## cwoc_app-20261215_1320
While an alarm is ringing, the app now checks the server once a second (`SoundPlaybackService.startAlertStatePoll`) so it stops quickly when dismissed or snoozed on another device.
## cwoc_server-20261215_1320
While an alarm modal is open on the web or mobile web, the page checks `/api/alert-state` once a second (`_cwocAlertPollTick`) and closes the alarm as soon as it was dismissed or snoozed elsewhere, even in a background tab or when the live connection dropped.
## cwoc_server-20261215_1320
Fixed the tag modal's merge dropdown showing no tags: the target list is now filled when an existing tag is opened.
## cwoc_server-20261215_1317
The tag modal's merge option is now a small Merge button next to Delete that expands the target picker only when pressed, and the modal is wider with background and font colors side by side so it no longer needs scrolling.
## cwoc_app-20261215_1317
Fixed the Weather widget setup saying "Location could not be found" for every saved location: it read the server URL and login token from the wrong preferences file, so it never contacted the server. It now uses the app's real login and the web's step-by-step address fallback (full address, then without zip, then city and state), and logs every lookup attempt to the client log. The help page (cwoc_server-20261215_1317) now covers this message.
## cwoc_server-20261215_1316
Deleting a custom color in Settings now shows a 5-second Undo countdown instead of a confirmation dialog; the color is saved as deleted when the countdown ends.
## cwoc_server-20261215_1313
Added **Merge Into Another Tag** to the tag modal: all chits (and sub-tags) of one tag move into another, and the original is removed (new `POST /api/tags/merge`). Fixed custom colors that could not be deleted in [Settings → Colors](/frontend/html/settings.html#general): older entries stored as plain hex strings never matched the delete filter, and the delete now saves only the color list.
## cwoc_server-20261215_1309
Fixed parent tags not opening the edit modal when clicked: the tag tree now fills in a parent's ID and color even when a child path is processed first.
## cwoc_server-20261215_1208
Parent tags such as `one` in `one/two` are now real tags: they can be edited, recolored, shared and deleted in the [Tag Editor](/frontend/html/settings.html#tags). The server registers missing parents on every tag save, and a one-time migration adds them for existing tags.
## cwoc_app-20261215_1158
Fixed the Android home screen widgets that showed blank or "Couldn't add widget": HST Time, Project Progress and Omni View used a plain View that widgets can't inflate; Today's Calendar and Upcoming Tasks added rows to a ListView, which Android rejects; and the data widgets now keep their background update alive with goAsync so a cold-started app isn't killed before drawing. Every widget now writes each step and any error to the client log (`[Widget:<name>]`), Omni View reloads its list after sync, and a new [Android Widgets](/frontend/html/help.html#android-widgets) help page (cwoc_server-20261215_1158) lists every widget and what it does.
## cwoc_app-20261215_1111
App: deleting an attachment in the chit editor now shows the 5-second Undo countdown like the web; the file is deleted on the server when it expires.
## cwoc_server-20261215_1052
Fixed attachments never showing in the app: the sync pull now sends the attachment list decoded (it was sent as raw text and double-encoded on the phone), and a one-time migration re-sends every chit with attachments. App (cwoc_app-20261215_1052) also stores already-encoded attachment text as-is.
## cwoc_server-20261215_1042
Added diagnostic logging for attachment saves (server) and for app pull-to-refresh, sync pull pages, and editor reload (cwoc_app-20261215_1042) to trace attachments not appearing in the app.
## cwoc_server-20261215_1024
Attachment uploads and deletes now bump the chit's sync version so the app pulls them; a one-time migration re-syncs existing chits with attachments. App (cwoc_app-20261215_1024): the pull-to-refresh indicator no longer shows when idle, and refreshing in the chit editor reloads the open chit.
## cwoc_app-20261215_1012
App Timeline: zoom buttons moved to the bottom-left so the New button no longer covers them, the timeline no longer sits under the top bar, and the computed layout is written to the client log for diagnosis.
## cwoc_app-20261215_1006
App: pull-to-refresh in every view, Badges, Weather, and the chit editor now runs the same full sync (push local edits, pull chits, contacts, settings, tag renames); Alerts, Badges and Weather also refresh their own data afterward.

## cwoc_server-20261215_1003
Mobile web and app: the editor Overview zone now shows a 📎 row with the chit's attachment count and filenames (app version cwoc_app-20261215_1003).

## cwoc_server-20261215_1001
Fixed editor attachment delete not persisting: deleting now shows the Undo countdown toast and removes the file on the server when the timer expires.

## cwoc_server-20261215_0952
Fixed recurring chits showing 7 hours late (and twice per day in month view): recurrence expansion now converts UTC-stored start/end times to the chit timezone instead of reading the UTC clock time as local.
## cwoc_app-20261215_0952
Fixed the same offset in the app calendar, chit cards (overdue, past, snooze): UTC-stored times are now converted to device local time instead of having the Z dropped.

## cwoc_app-20261215_0859
Rebuilt the app's Task Timeline to match the mobile web version: same lane and date-column layout, date markers, routed dependency lines, zoom-dependent node detail, critical path, and grey-out of completed tasks. Pinch-zoom and pan now work correctly.
## cwoc_server-20261215_0844
Ctrl/Cmd+click on a scroll arrow in Notes, Notebook, and Checklists cards jumps to the end of that note or list.

## cwoc_server-20261215_0840
The ▲/▼ scroll arrows on Notes, Notebook, and Checklists cards are now clickable: click to scroll a step, hold to keep scrolling.

## cwoc_server-20261215_0833
Notes, Notebook, and Checklists cards that scroll now fade out at the edge with hidden content and show a small ▲/▼ arrow.

## cwoc_server-20261215_0827
In Notes, Notebook, and Checklists views the mouse wheel now always scrolls the page and Shift+wheel scrolls inside the card under the mouse. Checklist cards now stop at viewport height and scroll inside, like notes.

## cwoc_server-20261215_0758
Mobile web Views panel buttons now size to fit the screen: as tall as 44px when there is room, shrinking evenly so every view fits without scrolling.

## cwoc_server-20261215_0757
Mobile web Views panel buttons are shorter so all views fit without scrolling.

## cwoc_app-20261215_0748
App Views panel top item is now split: Omni on the left, Search on the right.
## cwoc_server-20261215_0748
Mobile web Views panel top item is now split: Omni on the left, Search on the right.
## cwoc_server-20261215_0746
Fixed the mobile web Views panel showing no views.

## cwoc_server-20261215_0727
The Omni View email section now shows the newest unread inbox emails from every account, regardless of bundles (web, mobile web).
## cwoc_app-20261215_0727
App Omni View email section now shows only the newest unread inbox emails from every account, regardless of bundles.
## cwoc_app-20261215_0713
App view tabs and Views panel now take their order and visibility entirely from the view order setting (default matches Settings), with Omni always first.
## cwoc_server-20261215_0713
Mobile web Views panel now takes its order and visibility entirely from the view order setting, with Omni always first. Removed the extra default-order and Notes/Notebook rules.
## cwoc_app-20261215_0711
App Omni View email section now always shows the most recently received inbox emails (any read state, any bundle), newest first, paged by the Omni email count with Previous/Next buttons.
## cwoc_server-20261215_0710
Mobile web Views panel now matches the Android app, with Omni first.
