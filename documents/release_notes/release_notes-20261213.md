# Release Notes — 2026-12-13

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
