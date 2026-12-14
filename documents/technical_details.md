# CWOC — Technical Details

Deep technical reference for C.W.'s Omni Chits. For an overview of what CWOC is, its features, and how to set it up, see [README.md](README.md).

---

## Architecture

```
┌─────────────────────────────────────────────────────┐
│  Browser (Vanilla JS / HTML / CSS)                  │
│  index.html  ← main dashboard (C CAPTN E tabs)     │
│  editor.html ← chit editor (collapsible zones)     │
│  settings.html ← settings panel (5 tabs)           │
│  + 22 more pages (maps, badges, rules, kiosk...)   │
└────────────────────┬────────────────────────────────┘
                     │ REST API (JSON) + WebSocket
┌────────────────────▼────────────────────────────────┐
│  FastAPI (Python 3) — src/backend/main.py           │
│  Uvicorn on port 3333                               │
│  33 route modules under src/backend/routes/         │
│  SQLite3 — data/app.db                              │
└────────────────────┬────────────────────────────────┘
                     │ Bidirectional Sync (delta + full)
┌────────────────────▼────────────────────────────────┐
│  Android App (Kotlin / Jetpack Compose)             │
│  32 screens — full offline support via Room         │
│  Push notifications via Ntfy                        │
│  Tailscale network fallback                         │
└─────────────────────────────────────────────────────┘
```

- **Backend:** FastAPI + Uvicorn (Python 3), modular under `src/backend/` — main.py (entry point), routes/ (33 route modules), models.py, db.py, migrations.py, weather.py, serializers.py
- **Database:** SQLite3 via Python stdlib — single file, no ORM, FTS5 full-text search
- **Frontend:** Pure vanilla JS, HTML5, CSS3 — no framework, no build step. All JS loaded via `<script>` tags in HTML (load order matters). 25 HTML pages.
- **Android:** Kotlin + Jetpack Compose, Room for offline caching, Hilt DI, OkHttp + Retrofit, 32 screens
- **External CDN libs:** Flatpickr (date picker), Font Awesome 6 (icons), marked.js (markdown), qrcode-generator, DOMPurify 3.0.6 (HTML email sanitization), Leaflet (maps)
- **External APIs:** OpenStreetMap Nominatim (geocoding), Open-Meteo (weather)
- **Deployment:** Proxmox LXC container with systemd + nginx HTTPS reverse proxy

### Code Flow

The FastAPI backend serves frontend files and exposes a REST API under `/api/`. The main dashboard (`index.html` + `main.js`) fetches all chits and renders them in the active tab view. Double-clicking a chit opens the editor (`editor.html` + `editor.js`), which has collapsible zones for each chit property. Saving a chit POSTs or PUTs to the API, which auto-generates system tags (e.g., "Calendar" if it has dates, "Tasks" if it has a status) and stores everything in SQLite.

Real-time sync between browser tabs uses WebSocket (`/ws/sync`) with a polling fallback (`/api/sync/poll`).

---

## Tech Stack

| Layer | Technology |
|---|---|
| Backend | FastAPI + Uvicorn (Python 3) |
| Database | SQLite3 (Python stdlib) |
| Full-Text Search | SQLite FTS5 (virtual table with sync triggers) |
| Validation | Pydantic v1 |
| Email | Python stdlib (`imaplib`, `smtplib`, `email`) |
| Encryption | cryptography.fernet.Fernet (server-only; base64 fallback on dev) |
| Backup | Restic (encrypted, deduplicated — local/SFTP/S3/B2/Azure/GCS/REST/rclone) |
| Frontend | Vanilla JS, HTML5, CSS3 |
| Maps | Leaflet + OpenStreetMap tiles |
| Date Picker | Flatpickr (vendored) |
| Icons | Font Awesome 6 (vendored) |
| Markdown | marked.js (vendored) |
| HTML Sanitization | DOMPurify 3.0.6 (vendored) |
| QR Codes | qrcode-generator (vendored) |
| Geocoding | OpenStreetMap Nominatim |
| Weather | Open-Meteo API |
| Reverse Proxy | nginx with self-signed SSL |
| Process Manager | systemd |
| Android | Kotlin + Jetpack Compose |
| Android DB | Room (SQLite abstraction with offline caching) |
| Android DI | Hilt (Dagger) |
| Android Network | OkHttp + Retrofit |
| Android Push | Ntfy (Firebase-free) |
| VPN / Remote Access | Tailscale (optional) |

---

## Dependencies

### Required

- **Python 3.8+** — runtime for the FastAPI backend
- **SQLite3** — included in Python stdlib; single-file database at `/app/data/app.db`
- **FastAPI + Uvicorn** — web framework and ASGI server (`pip install fastapi uvicorn`)
- **Pydantic v1** — request validation (`pip install pydantic`)
- **cryptography** — Fernet symmetric encryption for email password storage (server-only install via `configurinator.sh` / `cwoc-push.sh`; base64 fallback on dev machines without it)

No npm, no Node.js, no build step. The frontend is vanilla JS served as static files.

### Optional Services

These are external services that CWOC integrates with. Both are optional — CWOC is fully functional without them. The `install/configurinator.sh` script installs and configures both automatically during provisioning.

#### Tailscale (Remote Access)

[Tailscale](https://tailscale.com/) is a free mesh VPN that lets you securely access your CWOC instance from anywhere — your phone, laptop, or another network — without port forwarding or exposing your server to the internet. Once connected, you reach CWOC via a Tailscale IP address that works the same whether you're at home or away.

- **Configured in:** Settings → Dependent Apps → Tailscale
- **What it does:** Connects your CWOC server to your Tailscale network. Provides a stable IP and hostname accessible from any device on your tailnet.
- **Setup:** Generate an auth key from the [Tailscale admin console](https://login.tailscale.com/admin/settings/keys), paste it into Settings, and click Connect. Install the Tailscale app on your phone/laptop and sign in with the same account.
- **Subnet routing:** The configurator advertises your local subnet so that other local services (like Ntfy) are also reachable through the Tailscale tunnel.

#### Ntfy (Push Notifications)

[Ntfy](https://ntfy.sh/) is a self-hosted push notification server that sends alarm, timer, and reminder notifications directly to your phone — even when the browser is closed. CWOC runs its own ntfy instance on the server (port 2586) so notifications stay on your local network.

- **Configured in:** Settings → Dependent Apps → Ntfy
- **What it does:** Sends push notifications for chit alarms, timers, reminders, start/due times, and independent alerts. Each notification includes three action buttons:
  - **Open** — opens the chit editor or independent alerts board
  - **Snooze** — snoozes based on your configured snooze duration
  - **Dismiss** — clears the notification
- **Setup:** The ntfy service auto-enables when detected. Install the [Ntfy app](https://ntfy.sh/) on your phone, subscribe to the topic and server URL shown in Settings, and enable Instant Delivery.
- **Remote access:** With Tailscale subnet routing, the same ntfy subscription works both at home (WiFi) and remotely (Tailscale tunnel). Only one subscription needed. If you don't use Tailscale, any VPN or tunnel that routes traffic back to your server will work — ntfy just needs a path to the server's local IP.
- **Disable/Enable:** An admin can disable ntfy notifications from Settings without losing the configuration. Re-enabling is one click.

---

## Setup & Running

### Local Development

```bash
# Create and activate a virtual environment
python3 -m venv venv
source venv/bin/activate

# Install dependencies
pip install -r requirements.txt

# Run the server
uvicorn src.backend.main:app --host 0.0.0.0 --port 3333 --reload --log-level debug
```

Open `http://localhost:3333` in your browser.

### Production Deployment

The `install/configurinator.sh` script provisions a bare Debian/Ubuntu or Fedora/RHEL machine into a running CWOC server:

```bash
sudo bash install/configurinator.sh
```

This script:
1. Installs system packages (Python 3, SQLite, nginx, OpenSSL)
2. Downloads and extracts the latest CWOC release
3. Creates a Python virtual environment and installs dependencies
4. Configures a systemd service (`cwoc.service`) for auto-start
5. Sets up an nginx HTTPS reverse proxy with a self-signed certificate
6. Preserves the existing database across upgrades

### Service Management

```bash
systemctl restart cwoc       # Restart the app
systemctl status cwoc        # Check status
journalctl -u cwoc -f        # Follow logs
```

### Upgrading

Click **Upgrade Omni Chits** in Settings → Version & Updates. The upgrade streams real-time output in a terminal-style modal. Alternatively, re-run `configurinator.sh` on the server.

---

## Project Structure

```
src/
  INDEX.md                 # Complete code index — every function, class, route, CSS section

  backend/
    __init__.py            # Package marker
    main.py                # FastAPI app — startup, middleware, route registration
    db.py                  # Database helpers, shared state, JSON serialization
    models.py              # Pydantic models (Chit, Settings, Contact, etc.)
    migrations.py          # Inline DB migrations (ALTER TABLE with existence checks)
    weather.py             # Weather API integration & background schedulers
    serializers.py         # vCard & CSV import/export
    test_audit.py          # Audit diff property tests
    test_vcard.py          # vCard unit tests
    routes/
      __init__.py          # Package marker
      chits.py             # Chit CRUD, import/export
      trash.py             # Trash (soft-delete restore/purge)
      settings.py          # Settings & standalone alerts
      contacts.py          # Contact CRUD, image upload, vCard/CSV
      audit.py             # Audit log queries, export, pruning
      health.py            # Health check, version, sync, geocode, pages
      email.py             # Email sync (IMAP), send (SMTP), threading, read toggle
      attachments.py       # File upload, download, delete for chit attachments

  frontend/
    html/
      index.html           # Main dashboard (C CAPTN tab views)
      editor.html          # Chit editor page
      settings.html        # Settings page
      people.html          # People / contacts list page
      contact-editor.html  # Contact editor page
      weather.html         # Weather forecast page
      trash.html           # Trash view (soft-deleted chits)
      audit-log.html       # Audit log page
      help.html            # Help / documentation page
      _template.html       # HTML template for new pages

    js/
      shared/              # Shared utilities (loaded by all pages)
        shared-utils.js    # Core utilities (settings cache, confirm, date formatting)
        shared-touch.js    # Touch event adapter for drag interactions
        shared-checklist.js # Inline checklist toggle, move, drag-and-drop
        shared-sort.js     # Manual sort order persistence and drag-to-reorder
        shared-indicators.js # Visual indicator helpers for chit cards
        shared-calendar.js # Calendar display, drag, multi-day, pinch zoom
        shared-tags.js     # Tag tree, filtering, inline creation
        shared-recurrence.js # Recurrence expansion and formatting
        shared-geocoding.js # Geocoding with progressive fallback
        shared-qr.js       # QR code display modal
        shared.js          # Coordinator — quick-edit, notes layout, mobile, weather, alarms, sync

      dashboard/           # Dashboard-specific scripts
        main-sidebar.js    # Sidebar controls, filters, sort
        main-hotkeys.js    # Keyboard shortcuts and hotkey panels
        main-calendar.js   # Calendar view rendering
        main-views.js      # Tab view rendering (tasks, notes, checklists, projects)
        main-alerts.js     # Alerts tab and independent alerts board
        main-search.js     # Global search
        main-email.js      # Email tab (inbox list, folder sidebar, bulk actions, auto-check)
        main-modals.js     # Dashboard modals (delete, clock, weather, quick-edit)
        main-init.js       # Dashboard initialization
        main.js            # Dashboard entry point

      editor/              # Chit editor scripts
        editor.js          # Core editor globals and helpers
        editor-dates.js    # Dates & Times zone
        editor-tags.js     # Tags zone
        editor-people.js   # People zone
        editor-location.js # Location zone
        editor-notes.js    # Notes zone
        editor-alerts.js   # Alerts zone
        editor-color.js    # Color zone
        editor-health.js   # Health indicators zone
        editor-save.js     # Save/exit logic
        editor-init.js     # Editor initialization
        editor_checklists.js # Checklist class (nested items, drag-drop, undo)
        editor_projects.js # Projects zone (Kanban board)
        editor-email.js    # Email zone (compose, reply, forward, threading, HTML render)
        editor-attachments.js # Attachments zone (upload, download, delete)

      pages/               # Secondary page scripts
        shared-page.js     # Shared page components (save system, header/footer injection)
        shared-editor.js   # Shared editor utilities (zone toggle, dirty tracking)
        settings.js        # Settings page logic
        people.js          # People list logic
        contact-editor.js  # Contact editor logic
        contact-qr.js      # Contact QR code / vCard sharing
        weather.js         # Weather page logic

    css/
      shared/
        shared-page.css    # Shared styles for secondary pages (parchment theme, variables)
        shared-editor.css  # Shared editor styles (zones, fields, buttons)
      dashboard/
        styles-variables.css  # Dashboard CSS custom properties
        styles-layout.css     # Body, header, top bar, forms
        styles-sidebar.css    # Sidebar, filters, multi-select
        styles-tabs.css       # Tab bar, active/hover states
        styles-calendar.css   # Calendar views, events, drag handles
        styles-cards.css      # Chit cards, notes masonry, markdown
        styles-hotkeys.css    # Hotkey overlay, reference overlay
        styles-modals.css     # Delete/clock/weather/quick-edit modals
        styles-responsive.css # All @media breakpoint rules
        styles.css            # Coordinator (loads last, overrides)
      editor/
        editor.css         # Chit-specific editor styles
        editor-email.css   # Email zone styles (compose, thread view, HTML render)
        editor-attachments.css # Attachments zone styles (file list, upload)

  static/                  # Images and assets (logos, icons, parchment background, audio)

data/                      # SQLite database files (app.db), email encryption key (email.key), attachments/

install/
  configurinator.sh        # Server provisioning script (full install or upgrade)
  cwoc_android_app.apk     # Native Android app (sideload to phone)

documentation/
  overview.md              # Project overview and architecture documentation

Tasks/                     # Task tracking (ToDo.md, done.md, parking_lot.md)
Notes/                     # Project notes and context
Prototypes/                # Historical prototypes and experiments (not production)
```

### Key Conventions

- Frontend pages that aren't the main dashboard use `shared-page.css` and `shared-page.js` for consistent styling and header/footer injection (triggered by `data-page-title` on `<body>`)
- `shared.js` is loaded before both `main.js` and `editor.js` — put reusable logic there
- `shared-utils.js` must load first among all shared sub-scripts
- The dashboard (`index.html` + `main.js` + dashboard CSS) has its own independent styling
- All JS is vanilla — no modules, no imports, just `<script>` tags in HTML load order
- Backend is modular: `main.py` (entry point) + `routes/` (33 route modules) + `db.py` + `models.py` + `migrations.py` + `weather.py` + `serializers.py`
- See `src/INDEX.md` for the complete code index with every function, class, and route

---

## Database

### `chits` table

Single table storing all chit data. JSON-serialized fields (`tags`, `checklist`, `alerts`, `recurrence_rule`, `recurrence_exceptions`, `people`, `child_chits`) are stored as TEXT and serialized/deserialized via `serialize_json_field` / `deserialize_json_field` helpers in `db.py`.

Key columns: `id` (UUID), `title`, `note` (markdown), `tags` (JSON array), `start_datetime`, `end_datetime`, `due_datetime`, `completed_datetime`, `status`, `priority`, `severity`, `checklist` (JSON), `location`, `color`, `people` (JSON), `pinned`, `archived`, `deleted` (soft delete), `is_project_master`, `child_chits` (JSON), `recurrence_rule` (JSON), `recurrence_exceptions` (JSON), `alerts` (JSON), `weather_data` (JSON), `attachments` (JSON array of `{id, filename, size, mime_type, uploaded_at}`), timestamps.

Email columns (all nullable — non-email chits leave these as NULL): `email_message_id` (RFC 2822 Message-ID), `email_from`, `email_to` (JSON array), `email_cc` (JSON array), `email_bcc` (JSON array), `email_subject`, `email_body_text`, `email_body_html`, `email_date` (ISO 8601), `email_folder` (inbox/sent/drafts), `email_status` (draft/sent/received), `email_read` (boolean), `email_in_reply_to` (Message-ID), `email_references` (space-separated Message-IDs).

### `settings` table

Per-user settings (currently single user: `default_user`). Stores time format, tags, custom colors, visual indicators, chit options, saved locations, clock preferences, calendar configuration, audit log limits, email account configuration (`email_account` — JSON with IMAP/SMTP host, port, username, encrypted password), attachment max file size (`attachment_max_size_mb`), and more.

### `contacts` table

Contact records with structured name fields, multi-value phone/email/address/social entries (JSON), security fields, notes, tags, color, and profile image path.

### `standalone_alerts` table

Independent alarms, timers, and stopwatches not tied to any chit.

### `alert_states` table

Dismiss and snooze state tracking for alerts.

### `audit_log` table

Change history for all entities with actor, action, timestamp, entity reference, and field-level diffs.

### `chits_fts` virtual table (FTS5)

SQLite FTS5 full-text search index over `title`, `note`, `email_body_text`, and `email_subject`. Kept in sync automatically via INSERT/UPDATE/DELETE triggers on the `chits` table. Search results are ranked by relevance. Falls back to LIKE queries if FTS5 is unavailable at runtime.

### Migrations

Migrations run inline at startup in `backend/main.py` (calling functions from `backend/migrations.py`) using `ALTER TABLE` statements. No migration framework — just sequential function calls at module load time. One-off migrations are wrapped in `run_once(...)`: the `schema_migrations` table records each completed migration by name, so it runs once and is skipped on every later boot (a fresh install still runs them all, in order). New migrations should be added as `run_once(migrate_xxx)`. Only a few calls intentionally run every boot: `init_db()` / `init_contacts_table()` (base tables), `migrate_tags_to_id_system()` (importers still write tag names), and the sync guards `migrate_add_sync_version_triggers()` / `migrate_repair_sync_state()`. Per-user conversions use a per-user ledger name, e.g. `migrate_health_data_to_uuids:{user_id}`. Email-related migrations include `migrate_add_email_fields` (14 email columns), `migrate_add_attachments`, `migrate_add_email_body_html`, and `migrate_add_fts5` (FTS5 virtual table with sync triggers).

### Auto-Generated System Tags

The backend auto-assigns system tags on create/update:
- `"Calendar"` — if the chit has `due_datetime` or `start_datetime`
- `"Checklists"` — if the chit has checklist items
- `"Alarms"` — if the chit has any alerts
- `"Projects"` — if `is_project_master` is true
- `"Tasks"` — if status is a valid status value
- `"Notes"` — if the chit has no dates
- `"CWOC_System/Email"` — if the chit has `email_message_id` (plus folder sub-tags: `CWOC_System/Email/Inbox`, `/Sent`, `/Drafts`)

The `CWOC_System/` tag prefix is reserved — users cannot create tags with this prefix.

---

## API Reference

All endpoints are under `/api/` and follow REST conventions — JSON in, JSON out.

### Chits

| Method | Path | Description |
|---|---|---|
| GET | `/api/chits` | All non-deleted chits |
| GET | `/api/chit/{id}` | Single chit by ID |
| POST | `/api/chits` | Create new chit |
| PUT | `/api/chits/{id}` | Update chit (upserts if not found) |
| DELETE | `/api/chits/{id}` | Soft delete |
| PATCH | `/api/chits/{id}/recurrence-exceptions` | Add/update recurrence exception |
| GET | `/api/chits/search?q=` | Global search across all fields |

### Trash

| Method | Path | Description |
|---|---|---|
| GET | `/api/trash` | All soft-deleted chits |
| POST | `/api/trash/{id}/restore` | Restore a deleted chit |
| DELETE | `/api/trash/{id}/purge` | Permanently delete |

### Settings

| Method | Path | Description |
|---|---|---|
| GET | `/api/settings/{user_id}` | Get settings |
| POST | `/api/settings` | Save settings |

### Contacts

| Method | Path | Description |
|---|---|---|
| GET | `/api/contacts` | List contacts (optional `?q=` search) |
| GET | `/api/contacts/{id}` | Single contact |
| POST | `/api/contacts` | Create contact |
| PUT | `/api/contacts/{id}` | Update contact |
| DELETE | `/api/contacts/{id}` | Delete contact |
| POST | `/api/contacts/{id}/image` | Upload profile image |
| DELETE | `/api/contacts/{id}/image` | Remove profile image |
| PATCH | `/api/contacts/{id}/favorite` | Toggle favorite |
| POST | `/api/contacts/import` | Import .vcf or .csv |
| GET | `/api/contacts/export?format=` | Export all as .vcf or .csv |
| GET | `/api/contacts/{id}/export?format=` | Export single contact |

### Standalone Alerts

| Method | Path | Description |
|---|---|---|
| GET | `/api/standalone-alerts` | List independent alerts |
| POST | `/api/standalone-alerts` | Create alert |
| PUT | `/api/standalone-alerts/{id}` | Update alert |
| DELETE | `/api/standalone-alerts/{id}` | Delete alert |

### Alert State

| Method | Path | Description |
|---|---|---|
| GET | `/api/alert-state` | Get dismiss/snooze states |
| POST | `/api/alert-state` | Set dismiss/snooze state |
| DELETE | `/api/alert-state/cleanup` | Remove expired states |

### Audit Log

| Method | Path | Description |
|---|---|---|
| GET | `/api/audit-log` | Query audit entries (filterable, sortable, paginated) |
| GET | `/api/audit-log/export` | Export as CSV |
| DELETE | `/api/audit-log/trim` | Prune entries older than a timeframe |
| DELETE | `/api/audit-log` | Clear all entries |
| POST | `/api/audit-log/auto-prune` | Run auto-prune based on settings |

### Data Import/Export

| Method | Path | Description |
|---|---|---|
| GET | `/api/export/chits` | Export all chits as JSON |
| GET | `/api/export/userdata` | Export settings + contacts as JSON |
| POST | `/api/import/chits` | Import chits from JSON |
| POST | `/api/import/userdata` | Import user data from JSON |

### Email

| Method | Path | Description |
|---|---|---|
| POST | `/api/email/sync` | Manual IMAP sync — fetches new emails as chits |
| POST | `/api/email/send/{chit_id}` | Send a draft email chit via SMTP |
| PATCH | `/api/email/{chit_id}/read` | Toggle read/unread status |
| POST | `/api/email/test-connection` | Test IMAP + SMTP connectivity |
| POST | `/api/email/backfill-estimate` | Estimate mailbox size before initial sync |
| GET | `/api/email/thread/{chit_id}` | Get conversation thread (related emails by headers and subject) |

### Attachments

| Method | Path | Description |
|---|---|---|
| POST | `/api/chits/{chit_id}/attachments` | Upload a file attachment |
| GET | `/api/chits/{chit_id}/attachments/{id}` | Download an attachment |
| DELETE | `/api/chits/{chit_id}/attachments/{id}` | Delete an attachment |

### Other

| Method | Path | Description |
|---|---|---|
| GET | `/api/version` | Current version info |
| GET | `/api/instance-id` | Instance identifier |
| GET | `/api/geocode?q=` | Geocoding proxy (OpenStreetMap) |
| POST | `/api/weather/update` | Trigger weather refresh |
| GET | `/api/update/run` | Run upgrade (SSE stream) |
| GET | `/api/update/log` | Get last update log |
| POST | `/api/sync/send` | Post a sync message |
| GET | `/api/sync/poll?after=` | Poll for sync messages |
| WS | `/ws/sync` | WebSocket for real-time sync |
| GET | `/health` | Health check |

### Authentication & Users

| Method | Path | Description |
|---|---|---|
| POST | `/api/auth/login` | Login with username/password |
| POST | `/api/auth/logout` | Logout current session |
| POST | `/api/auth/switch` | Switch to another user (password required) |
| GET | `/api/auth/switchable-users` | List users available for switching |
| GET | `/api/auth/me` | Get current authenticated user |
| GET | `/api/users` | List all users (admin only) |
| POST | `/api/users` | Create a new user (admin only) |
| PUT | `/api/users/{id}` | Update user (admin only) |
| DELETE | `/api/users/{id}` | Delete user (admin only) |

### Sharing

| Method | Path | Description |
|---|---|---|
| POST | `/api/sharing/chit` | Share a chit with another user |
| DELETE | `/api/sharing/chit/{share_id}` | Revoke chit share |
| POST | `/api/sharing/tag` | Share a tag with another user |
| DELETE | `/api/sharing/tag/{share_id}` | Revoke tag share |
| PATCH | `/api/sharing/{share_id}/rsvp` | Accept/decline a shared chit |

### Notifications

| Method | Path | Description |
|---|---|---|
| GET | `/api/notifications` | List notifications (filterable by device) |
| PATCH | `/api/notifications/{id}` | Update notification status (dismiss, accept, etc.) |
| POST | `/api/notifications/{id}/snooze` | Snooze a notification |

### Rules

| Method | Path | Description |
|---|---|---|
| GET | `/api/rules` | List all rules |
| GET | `/api/rules/{id}` | Get single rule |
| POST | `/api/rules` | Create a rule |
| PUT | `/api/rules/{id}` | Update a rule |
| DELETE | `/api/rules/{id}` | Delete a rule |
| POST | `/api/rules/{id}/toggle` | Enable/disable a rule |

### Badges

| Method | Path | Description |
|---|---|---|
| GET | `/api/badges` | List all active badges |
| POST | `/api/badges/refresh` | Re-scan emails for badge detection |
| DELETE | `/api/badges/{id}` | Dismiss a badge |

### Custom Objects

| Method | Path | Description |
|---|---|---|
| GET | `/api/custom-objects` | List custom object schemas |
| POST | `/api/custom-objects` | Create a custom object schema |
| PUT | `/api/custom-objects/{id}` | Update a custom object schema |
| DELETE | `/api/custom-objects/{id}` | Delete a custom object schema |

### Backup (Restic)

| Method | Path | Description |
|---|---|---|
| GET | `/api/backup/targets` | List backup targets |
| POST | `/api/backup/targets` | Create a backup target |
| PUT | `/api/backup/targets/{id}` | Update a backup target |
| DELETE | `/api/backup/targets/{id}` | Delete a backup target |
| POST | `/api/backup/targets/{id}/backup` | Run backup now |
| POST | `/api/backup/targets/{id}/restore` | Restore from snapshot |
| GET | `/api/backup/targets/{id}/snapshots` | List snapshots |
| POST | `/api/backup/targets/{id}/prune` | Prune old snapshots |
| GET | `/api/backup/targets/{id}/status` | Get backup status |

### Bundles (Email)

| Method | Path | Description |
|---|---|---|
| GET | `/api/bundles` | List email bundle configurations |
| POST | `/api/bundles` | Create a bundle |
| PUT | `/api/bundles/{id}` | Update a bundle |
| DELETE | `/api/bundles/{id}` | Delete a bundle |

### Help / Documentation

| Method | Path | Description |
|---|---|---|
| GET | `/api/docs` | List all help topics |
| GET | `/api/docs/{slug}` | Get a single help document |
| GET | `/api/docs-search?q=` | Search across all help files |

### Release Notes

| Method | Path | Description |
|---|---|---|
| GET | `/api/release-notes` | List daily release note files |

### Client/Server Logs

| Method | Path | Description |
|---|---|---|
| GET | `/api/client-log` | Get client-side logs |
| POST | `/api/client-log` | Submit a client log entry |
| GET | `/api/server-log` | Get server-side logs |

---

## Frontend Components

### Main Dashboard (`index.html` + `main.js` + dashboard CSS)

Tab-based view system with Calendar, Checklists, Alerts, Projects, Tasks, Notes, Email, and Global Search. Sidebar with date navigation, search, status/priority/tag/people filters, sort controls, and pinned/archived toggles. Calendar views use pixel-per-minute layout for timed events with overlap detection.

The Email tab provides an inbox-style list view sorted by date descending, with a folder sidebar (Inbox, Sent, Drafts), a Check Mail button for manual IMAP sync, auto-check on a configurable interval, unread count badge, multi-select with bulk archive, bulk tag, and bulk read/unread toggle, and shift+click on email cards to toggle read/unread status.

The dashboard has its own independent CSS stack (`styles-variables.css` → `styles-layout.css` → ... → `styles.css`), separate from the shared page styles used by all other pages.

### Chit Editor (`editor.html` + `editor.js` + editor sub-scripts)

Collapsible zones:
1. **Title** — text input + pinned/archived toggle buttons
2. **Email** — compose/reply/forward with To/CC/BCC fields (contact autocomplete), email body textarea, HTML render in sandboxed iframe with DOMPurify, thread view; moves to top-left for email chits
3. **Attachments** — file upload (drag-drop or picker), file list with download/delete, stored at `/app/data/attachments/{chit_id}/`
4. **Dates & Times** — start, end, due dates with Flatpickr; all-day toggle
5. **Task** — priority, severity, status dropdowns
6. **Location** — address input, map (OpenStreetMap iframe), directions, weather strip
7. **Tags** — checkbox list loaded from settings; user-defined tags with colors
8. **People** — contact picker
9. **Notes** — textarea with markdown render toggle; expandable modal
10. **Checklist** — full Checklist class with drag-drop, nesting, undo
11. **Alerts** — alarm, notification, timer, stopwatch configuration
12. **Health Indicators** — health tracking fields
13. **Color** — swatch picker (default + custom colors from settings)
14. **Projects** — shown only for project master chits; Kanban board of child chits

### Checklist System (`editor_checklists.js`)

Full `Checklist` class with nested items (up to 4 levels), drag-drop reordering, undo delete, checkbox toggling. Items stored as JSON array with `{id, text, level, checked, parent}` structure.

### Projects Zone (`editor_projects.js`)

Kanban-style board for project master chits. Shows child chits in 4 status columns (ToDo, In Progress, Blocked, Complete) with drag-drop between columns. Can move chits between projects.

### Shared Page System (`shared-page.js` + `shared-page.css`)

All secondary pages (settings, people, contacts, weather, trash, audit log, help) use the shared page system. `shared-page.js` injects a consistent header and footer when the `<body>` has a `data-page-title` attribute. `CwocSaveSystem` provides the standard save/cancel button pattern for pages with editable state.

### Settings (`settings.html` + `settings.js`)

Time format, tag management with color picker and tree view, custom colors, visual indicators, chit options, saved locations, clock preferences, calendar configuration, default filters, audit log limits, data import/export, and version/upgrade controls.

---

## Home Assistant Integration (HACS Distribution)

CWOC includes a custom Home Assistant integration that exposes chit data as sensors and provides services for creating/updating chits from HA automations. The integration source lives in the private repo at `ha_integration/custom_components/cwoc/` and is distributed via a separate **public** GitHub repository (`cwoc-ha-integration`) so users can install it through HACS without exposing the CWOC backend source.

### Architecture

```
Private Repo (this repo)              Public Repo (cwoc-ha-integration)
─────────────────────────             ─────────────────────────────────
ha_integration/                       custom_components/cwoc/  ← copied from private
  custom_components/cwoc/               manifest.json (semver version)
    __init__.py                       hacs.json
    manifest.json                     info.md
    config_flow.py                    README.md
    coordinator.py
    sensor.py
    services.py
    ...
  hacs.json
  info.md
  README.md
  cwoc-release.sh  ← syncs to public repo
```

### Release Script (`ha_integration/cwoc-release.sh`)

A single bash script handles both server deployment and HA integration publishing:

```bash
# Default: build CWOC.zip and upload to FTP (server release only)
./ha_integration/cwoc-release.sh

# Also sync HA integration to public repo (prints manual git instructions)
./ha_integration/cwoc-release.sh --ha

# Full auto: sync + commit + tag + push to GitHub
./ha_integration/cwoc-release.sh --ha --push
```

**Phases:**
1. **Validation** — checks `src/VERSION`, `~/.cwoc-release.conf` (FTP creds), required directories
2. **Build zip** — creates `CWOC.zip` with `src/`, `install/`, `documents/`, `ha_integration/`
3. **FTP upload** — uploads zip to web server via curl
4. **HA sync** (if `--ha`) — copies integration files + metadata to public repo, stamps `manifest.json` with the version from `src/VERSION`
5. **Git** (if `--ha --push`) — commits, tags with the version, pushes; otherwise prints manual commands

**Config file** (`~/.cwoc-release.conf`):
```bash
FTP_HOST="ftp.cwholemaniii.com"
FTP_USER="<username>"
FTP_PASS="<password>"
FTP_PATH="/code/cwoc/releases/"
PUBLIC_REPO_PATH="../cwoc-ha-integration"   # optional, defaults to this
```

### Versioning

Both CWOC and the HA integration use the same `YYYYMMDD.HHMM` CalVer format (e.g., `20260514.0633`). The version is read from `src/VERSION` and stamped into the public repo's `manifest.json` automatically by the release script. No separate version management needed — Home Assistant's AwesomeVersion library supports CalVer natively.

### First-Time Setup (Manual Steps)

These are one-time steps to get the HACS distribution pipeline working:

1. **Create the public repo** — Create `cwoc-ha-integration` on GitHub (public, empty — no README/license/gitignore). Clone it as a sibling directory:
   ```bash
   cd /path/to/parent-of-CWOC
   git clone git@github.com:cwhiii/cwoc-ha-integration.git
   ```

2. **Create the FTP config** — The release script reads credentials from `~/.cwoc-release.conf`:
   ```bash
   cat > ~/.cwoc-release.conf << 'EOF'
   FTP_HOST="ftp.cwholemaniii.com"
   FTP_USER="your-ftp-username"
   FTP_PASS="your-ftp-password"
   FTP_PATH="/code/cwoc/releases/"
   EOF
   chmod 600 ~/.cwoc-release.conf
   ```

3. **Run the first release** — From the CWOC repo root:
   ```bash
   ./ha_integration/cwoc-release.sh --ha --push
   ```

4. **Create a GitHub Release** — Go to `https://github.com/cwhiii/cwoc-ha-integration/releases`, create a release from the tag that was just pushed (it'll match `src/VERSION`, e.g. `20260514.0633`) with brief notes. HACS uses GitHub releases for version detection and update notifications.

5. **Verify in HACS** — In Home Assistant: HACS → ⋮ → Custom repositories → add `https://github.com/cwhiii/cwoc-ha-integration` (type: Integration) → search "CWOC" → Install → Restart HA.

After this initial setup, future releases only require running `./ha_integration/cwoc-release.sh --ha --push` and creating a GitHub release for the new tag.

### HACS Installation Flow (End User)

1. Open HACS in Home Assistant
2. Add `https://github.com/cwhiii/cwoc-ha-integration` as a custom repository (type: Integration)
3. Search "CWOC" → Install → Restart HA
4. Settings → Integrations → Add → search "CWOC" → enter server URL + credentials

No SSH, no file copying required.

---

## Visual Theme

1940s parchment/magic aesthetic with brown tones, Lora serif font (self-hosted variable font in `static/fonts/lora/`), and parchment background textures. CSS variables are defined in:
- `frontend/css/shared/shared-page.css` — for secondary pages
- `frontend/css/dashboard/styles-variables.css` — for the dashboard
