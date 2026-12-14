# Sound Library — Contract (all platforms)

Platforms: **desktop web + mobile web + Android app** (all three).

Custom sounds ("ringtones") usable **anywhere CWOC plays a sound**: alarms, timers,
reminders/notifications, and new email (one sound per inbox). Users upload sounds
into one library (in Settings, or via "Upload new…" in any sound picker); the
Android app can also add phone ringtones to the library.

## Server (DONE — `src/backend/routes/sounds.py`)

### Sound ids
| id | kind | plays on | file |
|---|---|---|---|
| `builtin:alarm` | builtin | all | `/static/sounds/alarm.mp3` |
| `builtin:timer` | builtin | all | `/static/sounds/timer.mp3` |
| `builtin:notification` | builtin | all | `/static/sounds/notification.wav` (short chime) |
| `{uuid}` | upload | all | `GET /api/sounds/{id}/file` (auth: web session cookie / app device token) |
| `{uuid}` | ringtone | **app only** (content:// `uri`) | none — web plays the category default instead |

### Endpoints
- `GET /api/sounds` →
  ```json
  {"sounds": [{"id","name","kind","mime","size_bytes","uri","url","created_datetime","modified_datetime"}],
   "settings": { ...normalized sound_settings, see below... },
   "max_bytes": 3145728,
   "allowed_extensions": [".aac",".flac",".m4a",".mp3",".oga",".ogg",".opus",".wav"]}
  ```
  Built-ins are always first. `url` is present for builtin and upload kinds.
- `POST /api/sounds` — multipart: `file` (required), `name` (optional form field; defaults to the file name without extension). → the new sound object. Errors: 400 bad type/empty, 413 too large (>3 MB).
- `POST /api/sounds/ringtone` — JSON `{"name": "...", "uri": "content://..."}` → the sound object (same uri again returns the existing entry).
- `PUT /api/sounds/{id}` — JSON `{"name": "..."}` → rename (400 for built-ins).
- `DELETE /api/sounds/{id}` → delete (400 for built-ins). Any category default using it is reset to the built-in default on the server.
- Every change (upload/ringtone/rename/delete, and any settings save that includes `sound_settings` or `email_accounts`) broadcasts WebSocket/sync message `{"type": "sounds_changed", "action": "...", "id": "..."}`.

### Settings column `sound_settings` (JSON; part of GET/POST `/api/settings`)
Always returned normalized (server fills defaults, clamps values):
```json
{"alarm":        {"sound": "builtin:alarm",        "volume": 100, "ramp_seconds": 0},
 "timer":        {"sound": "builtin:timer",        "volume": 100, "ramp_seconds": 0},
 "notification": {"sound": "builtin:notification", "volume": 100},
 "email":        {"sound": "builtin:notification", "volume": 100}}
```
- `volume`: 0–100 (percent of the device/browser volume).
- `ramp_seconds`: 0–300, alarm and timer only (looping sounds). 0 = start at full volume; otherwise rise linearly from silent to `volume` over that many seconds.
- Save with a partial `POST /api/settings` body `{"sound_settings": {...full object...}}`.

### Per-item choice — field name `sound` (string sound id; missing/empty/`"default"` = use category default)
- **Chit alerts** (entries of `chit.alerts`): entries with `_type` `"alarm"`, `"timer"`, `"notification"` → `"sound"` (category = alarm / timer / notification).
- **Independent alerts** (`/api/standalone-alerts` data, `_type` alarm / timer) → `"sound"`.
- **Email accounts** (objects in `settings.email_accounts`) → `"sound"` (the inbox's new-mail sound).
Stopwatches have no sound.

### Resolution (identical on every platform)
1. Item `sound` if set and it exists in the library (and, on web, isn't a ringtone).
2. Else the category default `sound_settings[category].sound` (same checks).
3. Else the category built-in: alarm→`builtin:alarm`, timer→`builtin:timer`, notification/email→`builtin:notification`.
Volume and ramp always come from the category (`alarm`, `timer`, `notification`, `email`).
Alarm and timer sounds loop until dismissed/snoozed/stopped; notification and email play once.

### New email
The server's email-sync broadcast is now
`{"type": "chits_changed", "entity": "chit", "source": "email_sync", "new_count": N, "new_by_account": {"<account id>": n, ...}}`.
For each account with new mail, play that account's sound (category `email`) **once per sync** (not once per message). Web: leader tab only.

### Built-in defaults note
Before this feature the Android app played the phone's default alarm/notification tones; web played the CWOC files. With the library, `builtin:*` means the CWOC files on every platform. On the app the user can pick a phone ringtone (including the phone's default) as any default or per-item sound.

## UI (every platform)

### Settings → Sounds (new section, hash `#sounds`)
- Library list: name, kind badge (Built-in / Uploaded / Phone ringtone), size, ▶ preview / ■ stop, Rename, Delete (not for built-ins; delete uses confirm).
- "Upload sound" (file picker, accept audio; then name prompt). App also: "Add phone ringtone" (system ringtone picker).
- Defaults for **Alarms**, **Timers**, **Reminders & notifications**, **Email**: sound dropdown (+ ▶ preview), volume slider 0–100 %, and for Alarms/Timers a ramp-up choice (Off, 5 s, 10 s, 30 s, 1 min, 2 min, 5 min).
- Preview plays with the chosen volume (and ramp for alarm/timer).

### Settings → Email (each inbox)
- "New mail sound" dropdown — "Default (<email default name>)" + library.

### Sound picker (one shared component per platform)
Used on: chit editor alarm, timer, and notification alerts; independent alarm and timer cards; email account editor.
- Options: `Default (<resolved default name>)`, every library sound (ringtones marked 📱; on web labelled "plays on phone"), `Upload new…`.
- ▶ preview next to it.
- "Upload new…" uploads into the library and selects the new sound.
