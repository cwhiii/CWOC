# Release Notes — 2026-12-04

- Fixed the Android launch crash (out of memory) by no longer loading full email bodies into list views
- Fixed web chit saving after the multiple-locations change

## cwoc_app-20261204_1726
Fixed the launch OOM crash (256MB Java heap exhausted). The always-on list flows (email inbox, Omni View, search, unread badge, calendar day-range, notes, trash, and all four widget data providers) were each materializing the entire chits table with full email HTML/text bodies via `SELECT *`; with a 1000+ email corpus that is hundreds of MB held in multiple copies, which the QueuedWork prefs-flush thread surfaced as `OutOfMemoryError`. All list queries now use a light column set that truncates `note` to 2000 and email bodies to 4000/2000 chars in SQL (full bodies still load by ID when a chit is opened, replied to, or forwarded), and pickers/autocomplete use a new id+title projection. This also fixes the month-long "loadEvents took 32 minutes" pathology from the same cause.

## cwoc_server-20261204_1726
Added the missing `modified_datetime` column to the `settings` table (migration). The mobile settings push path reads and writes this column for last-writer-wins resolution, so every settings push from the app errored with "no such column: modified_datetime" and the app re-pushed endlessly.

## cwoc_server-20261204_1645
Fixed chit save failures ("69 values for 70 columns") after the multiple-locations feature: the POST /api/chits create INSERT was missing a placeholder for the new `locations` column, the PUT upsert's create branch was missing the column entirely, and the mobile sync push path (insert, update, and field-merge definitions) didn't handle `locations` at all. Also added `locations` population to the ICS/Keep/Tasks import INSERTs and deserialization of `locations` in the GET /api/chit/{id} response so the editor loads the locations array correctly.
