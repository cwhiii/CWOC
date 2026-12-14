# Release Notes — 2026-12-13
- Added a sound library usable everywhere sounds play (custom uploads, phone ringtones, per-alert and per-inbox sounds, volume and ramp-up) on web and the Android app
- The Android app now rings independent alarms, and alarm dismiss/snooze is kept in step across every tab and device
- Removed the duplicated web alarm systems — one shared alarm system on every page
- Server startup migrations now run once (migration ledger), and sync pulls are paged to stop the server running out of memory
## cwoc_server-20261213_2252
Added a sound library usable anywhere CWOC plays a sound. Upload your own sounds in Settings → Sounds or from any sound picker, set default sounds, volume, and alarm/timer ramp-up for alarms, timers, reminders, and email, and choose a sound for each alarm, timer, notification, and inbox. Web reminders now chime, new mail plays each inbox's sound, and a built-in "Chime" sound was added.
## cwoc_app-20261213_2252
The app now uses the sound library. It plays your chosen sound for alarms, timers, reminders, and new mail, with volume and ramp-up, from sounds downloaded to the phone so alarms ring offline. Looping sounds stop on dismiss, snooze, swipe, tap, or a dismissal elsewhere. You can add phone ringtones to the library and pick sounds in Settings, the editor, the alarm and timer cards, quick alerts, and each email account. It also fixes alerts created in the app's editor, which were saved in a format the scheduler and web couldn't read.
## cwoc_app-20261213_2149
Added `[ROTATE]` diagnostics to the client log (activity recreation, saved-state size, active NavHost, route changes, landing-view and navigate_to decisions) to trace why rotating still returns to the default view.
## cwoc_server-20261213_2137
Removed the duplicated web alarm code: `shared-alarms.js` is now the only alarm system (the copy in `shared.js` and the unused one in `main-alerts.js` are gone). The "delete chit after dismissal" alarm option and the "delete past alarm chits" chit option, which only existed in the unused copy, now work. Creating, editing, or deleting an independent alert now broadcasts `standalone_alerts_changed` so the Android app picks it up right away.
## cwoc_app-20261213_2137
The app now rings independent alarms. They are scheduled from the local independent alerts list and rescheduled whenever it changes, after each ring, and after a reboot; changes made on web arrive over the live connection. Dismiss and snooze stay in step with web, a snooze survives list refreshes, and tapping the notification opens the Alarms tab. Chit and independent alarms share one next-ring calculation.

## cwoc_server-20261213_2119
Dismissing or snoozing an alarm now stops it in every tab and on every device. The server broadcasts each saved dismiss/snooze to all connected devices (before, only the dismissing tab's own connection told others, so a dismissal made while it was reconnecting reached nobody). On web, remote dismissals now stop both alarm players (the dashboard's player was never stopped, so dashboard alarms kept ringing), the dashboard's alarm popup can now be found and closed by other tabs, and the 30-second refresh closes any alarm that was dismissed elsewhere after it appeared, so missed messages catch up.

## cwoc_app-20261213_2119
The app now takes part in alarm dismiss/snooze sync. Dismissing or snoozing an alarm notification on the phone tells the server, which stops it on web; dismissals and snoozes from web stop the phone's alarm notification and sound; and after reconnecting the app clears any alarm notification that was dismissed elsewhere while it was offline.

## cwoc_app-20261213_2109
Fixed the app switching views when the phone is rotated. Rotation rebuilds the screen, and the "already opened the landing view" flag and the selected tab were kept with a plain `remember`, so they reset and the app jumped back to the landing view each time. Both now survive rotation (`rememberSaveable`). A widget or notification "open this screen" request is also only acted on at a fresh launch, so rotating afterwards no longer re-opens that screen.

## cwoc_server-20261213_2055
Independent alerts can be ordered by Manual or Time from the sidebar Order dropdown (the only two options in that view). Time puts alarms in order from earliest to latest in the day, ignoring repeat days, and timers from shortest to longest; stopwatches keep their manual order. Manual drag orders are now saved to your account instead of per browser (the old browser order is copied up once), so they match on desktop, mobile, and the app.

## cwoc_app-20261213_2055
App sorting now works the way it does on web: the sidebar has the Order dropdown (same options as web), each view loads and saves its own sort, and choices sync with the server. Previously the dropdown was never shown and the app never told the sort system which view was open, so sorts and drag orders were not saved. The independent alerts board gets the Manual / Time dropdown, long-press drag-to-reorder for each column in Manual mode, and the same Time ordering as web.

## cwoc_app-20261213_2042
Independent alarm cards are much more compact: time, name, On/Off and delete now sit on one row, the days are a single row of small tappable letter buttons (replacing a label plus checkbox per day), card padding is tighter, and the gap between cards on the independent alerts board dropped from 16dp to 6dp.

## cwoc_server-20261213_1408
Startup migrations now run once instead of on every boot. A new `schema_migrations` table records each completed migration, and 98 one-off migrations (plus the sent-email Drafts tag cleanup and the per-user health-data conversion) are skipped once done. This stops several that were redoing real work on every restart: re-creating and dropping the old users table (and its default admin row), re-seeding extended colors you had deleted, resetting auto-bundles, and rescanning every chit's health data. Only base-table creation, the tag name→ID conversion (importers still write names), and the sync counter guards still run each boot.

## cwoc_server-20261213_1402
Rows created without a sync version (ICS, Keep, Google Tasks and JSON imports, vCard/CSV contact import, Home Assistant, the rules engine, and new settings rows — about 19 insert paths) now get one immediately via a database trigger on chits, contacts and settings, so they reach the phone on the next sync instead of after the next server restart. Also stopped the chits table being rebuilt on every startup: one migration added the unused `hide_when_instance_done` column and a later one removed it again by copying the whole table.

## cwoc_server-20261213_1150
Fixed the sync version counter being reset on restart. The startup backfill numbered any unversioned rows from 1 and set the global counter just past them (it was found at 11 while chits reached 5878), so every device sync became a full pull of the whole database, which ran the 1 GB server out of memory and put it in a restart loop. The backfill now numbers after the highest version in use, and a new startup check (`migrate_repair_sync_state`, run last) raises the counter if it is ever behind the data. The sync pull now pages: chits come oldest-change-first in pages capped by count and by ~4 MB of body text, built from a metadata-only pass, so a full pull no longer loads every chit body into memory.

## cwoc_app-20261213_1150
Syncs now page through the server's results (50 chits per page for email, 500 otherwise) and store each page before requesting the next, so neither the phone nor the server holds the whole database at once. The last-synced marker advances after each page, so an interrupted sync resumes where it stopped.

## cwoc_app-20261213_1100
Fixed the app getting stuck in "Connected via Tailscale" mode while on LAN. The live-update connection's Tailscale retry was being silently rewritten to the LAN address, so it succeeded and flipped the whole app into Tailscale mode; once there, failed requests were retried on Tailscale again and LAN was never tried. WebSocket requests are no longer rewritten, and in Tailscale mode failures now retry on LAN and switch back immediately if it answers. Network fallback now only happens when the server can't be reached (refused, unknown host, connect timeout), not when it's slow. When both networks fail, the error shows both reasons. Full syncs no longer have a read timeout, so they keep waiting while the server works. The Full Resync button is replaced by "Full Sync (no email)" and "Full Email Sync", and each sync option now has an explanation under it.

## cwoc_server-20261213_1100
`GET /api/sync/changes` accepts an `email` filter (`all`, `exclude`, `only`) so the app can split a full sync into a non-email pull and an email pull.

## cwoc_app-20261213_1047
Fixed Logout and Switch User doing nothing from the profile avatar on secondary screens (e.g. Settings). The avatar menu relaunched the app with only `FLAG_ACTIVITY_CLEAR_TOP`; because MainActivity is `singleTop` and already open, Android just delivered `onNewIntent()` and the screen never changed. Both actions now share one helper that clears credentials with `commit()` and relaunches with `FLAG_ACTIVITY_CLEAR_TASK`, so the app restarts on the login screen.

## cwoc_app-20261213_1031
Fixed a crash when opening an email in the chit editor ("Vertically scrollable component was measured with an infinity maximum height"). The Email zone was drawn inside the editor's scrolling column, but it has its own scrolling address header and body plus a keyboard-pinned toolbar, which need a bounded height. It now renders directly in the editor Box like the Notes zone, and `EmailComposeZone` applies the modifier it is given. The "Sync aborted" log line now states whether `server_url` or `device_token` is the missing value, to diagnose the repeated "Error: 0 Not authenticated" sync failures.
