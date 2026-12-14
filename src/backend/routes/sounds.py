"""Sound library routes for CWOC.

One library of sounds per user, usable anywhere CWOC plays a sound: alarms,
timers, reminders/notifications, and new email (one sound per inbox).

Sound ids:
  - "builtin:alarm", "builtin:timer", "builtin:notification" — shipped files in
    /static/sounds/, always present, can't be renamed or deleted
  - "{uuid}" with kind "upload"   — a file uploaded by the user, stored at
    /app/data/sounds/{owner_id}/{uuid}.{ext}
  - "{uuid}" with kind "ringtone" — a phone ringtone picked in the Android app
    (content:// uri). Only the app can play it; web falls back to the default.

Where sounds are chosen (all optional; empty/missing = use the category default):
  - chit alerts (alarm / timer / notification entries in chit.alerts): "sound"
  - independent alerts (alarm / timer data): "sound"
  - email accounts (entries in settings.email_accounts): "sound"

Category defaults, volume, and ramp-up live in settings.sound_settings (JSON):
  {"alarm":        {"sound": "builtin:alarm",        "volume": 100, "ramp_seconds": 0},
   "timer":        {"sound": "builtin:timer",        "volume": 100, "ramp_seconds": 0},
   "notification": {"sound": "builtin:notification", "volume": 100},
   "email":        {"sound": "builtin:notification", "volume": 100}}

Every change broadcasts {"type": "sounds_changed"} so web tabs and the app
refresh the library (the app downloads new files for offline ringing).
"""

import logging
import mimetypes
import os
import sqlite3
from datetime import datetime, timezone
from uuid import uuid4

from fastapi import APIRouter, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse

from src.backend.db import DB_PATH, deserialize_json_field, serialize_json_field

logger = logging.getLogger(__name__)

router = APIRouter()

# ═══════════════════════════════════════════════════════════════════════════
# Constants
# ═══════════════════════════════════════════════════════════════════════════

SOUND_CATEGORIES = ("alarm", "timer", "notification", "email")
# Categories whose sound loops until dismissed — only these have ramp-up
LOOPING_CATEGORIES = ("alarm", "timer")

BUILTIN_SOUNDS = [
    {"id": "builtin:alarm", "name": "Classic Alarm", "kind": "builtin",
     "mime": "audio/mpeg", "url": "/static/sounds/alarm.mp3"},
    {"id": "builtin:timer", "name": "Classic Timer", "kind": "builtin",
     "mime": "audio/mpeg", "url": "/static/sounds/timer.mp3"},
    {"id": "builtin:notification", "name": "Chime", "kind": "builtin",
     "mime": "audio/wav", "url": "/static/sounds/notification.wav"},
]
BUILTIN_IDS = {s["id"] for s in BUILTIN_SOUNDS}

DEFAULT_SOUND_SETTINGS = {
    "alarm": {"sound": "builtin:alarm", "volume": 100, "ramp_seconds": 0},
    "timer": {"sound": "builtin:timer", "volume": 100, "ramp_seconds": 0},
    "notification": {"sound": "builtin:notification", "volume": 100},
    "email": {"sound": "builtin:notification", "volume": 100},
}

ALLOWED_EXTENSIONS = {".mp3", ".ogg", ".oga", ".wav", ".m4a", ".aac", ".opus", ".flac"}
MAX_SOUND_BYTES = 3 * 1024 * 1024  # 3 MB per sound — the server box has 1 GB RAM
MAX_RAMP_SECONDS = 300

_SOUNDS_DIR_PRODUCTION = "/app/data/sounds"
_SOUNDS_DIR_DEV = os.path.join("data", "sounds")


# ═══════════════════════════════════════════════════════════════════════════
# Helpers
# ═══════════════════════════════════════════════════════════════════════════

def _get_sounds_dir() -> str:
    """Production path when /app/data exists, else the dev data folder."""
    if os.path.isdir(os.path.dirname(_SOUNDS_DIR_PRODUCTION)):
        return _SOUNDS_DIR_PRODUCTION
    return _SOUNDS_DIR_DEV


def _file_path(owner_id: str, stored_name: str) -> str:
    return os.path.join(_get_sounds_dir(), owner_id, stored_name)


def _row_to_sound(row: dict) -> dict:
    """API shape for a library row."""
    sound = {
        "id": row["id"],
        "name": row["name"],
        "kind": row["kind"],
        "mime": row.get("mime"),
        "size_bytes": row.get("size_bytes"),
        "uri": row.get("uri"),
        "created_datetime": row.get("created_datetime"),
        "modified_datetime": row.get("modified_datetime"),
    }
    if row["kind"] == "upload":
        sound["url"] = f"/api/sounds/{row['id']}/file"
    return sound


def _clamp_int(value, low: int, high: int, fallback: int) -> int:
    try:
        return max(low, min(high, int(value)))
    except (TypeError, ValueError):
        return fallback


def normalize_sound_settings(raw) -> dict:
    """Merge stored sound settings over the defaults and clamp values.
    Accepts a dict, a JSON string, or None."""
    stored = deserialize_json_field(raw) if isinstance(raw, str) else raw
    if not isinstance(stored, dict):
        stored = {}
    result = {}
    for category in SOUND_CATEGORIES:
        defaults = DEFAULT_SOUND_SETTINGS[category]
        entry = stored.get(category) if isinstance(stored.get(category), dict) else {}
        merged = {
            "sound": entry.get("sound") or defaults["sound"],
            "volume": _clamp_int(entry.get("volume", defaults["volume"]), 0, 100, defaults["volume"]),
        }
        if category in LOOPING_CATEGORIES:
            merged["ramp_seconds"] = _clamp_int(entry.get("ramp_seconds", 0), 0, MAX_RAMP_SECONDS, 0)
        result[category] = merged
    return result


def load_sound_settings(cursor, user_id: str) -> dict:
    try:
        cursor.execute("SELECT sound_settings FROM settings WHERE user_id = ?", (user_id,))
        row = cursor.fetchone()
        return normalize_sound_settings(row[0] if row else None)
    except Exception as e:
        logger.error(f"[Sounds] Failed to load sound_settings for {user_id}: {e}")
        return normalize_sound_settings(None)


def broadcast_sounds_changed(action: str, sound_id: str = None) -> None:
    """Tell every web tab and device to refresh the sound library. Best-effort."""
    try:
        from src.backend.routes.health import broadcast_sync_from_thread
        broadcast_sync_from_thread({"type": "sounds_changed", "action": action, "id": sound_id})
        logger.info(f"[Sounds] Broadcast sounds_changed: {action} id={sound_id}")
    except Exception as e:
        logger.warning(f"[Sounds] sounds_changed broadcast failed (best-effort): {action} id={sound_id}: {e}")


def _get_owned_row(cursor, sound_id: str, user_id: str) -> dict:
    cursor.execute("SELECT * FROM sounds WHERE id = ? AND owner_id = ?", (sound_id, user_id))
    row = cursor.fetchone()
    if not row:
        raise HTTPException(status_code=404, detail="Sound not found")
    return dict(zip([c[0] for c in cursor.description], row))


def _clean_name(name, fallback: str) -> str:
    cleaned = (name or "").strip()[:100]
    return cleaned or fallback


def _reset_defaults_using(cursor, user_id: str, sound_id: str) -> bool:
    """A deleted sound that was a category default falls back to the built-in."""
    current = load_sound_settings(cursor, user_id)
    changed = False
    for category, entry in current.items():
        if entry.get("sound") == sound_id:
            entry["sound"] = DEFAULT_SOUND_SETTINGS[category]["sound"]
            changed = True
    if changed:
        from src.backend.db import get_next_sync_version
        cursor.execute(
            "UPDATE settings SET sound_settings = ?, sync_version = ? WHERE user_id = ?",
            (serialize_json_field(current), get_next_sync_version(cursor), user_id),
        )
    return changed


# ═══════════════════════════════════════════════════════════════════════════
# Routes
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/sounds")
def list_sounds(request: Request):
    """The whole library (built-ins first) plus the resolved sound settings."""
    user_id = request.state.user_id
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        cursor.execute(
            "SELECT * FROM sounds WHERE owner_id = ? ORDER BY name COLLATE NOCASE",
            (user_id,),
        )
        cols = [c[0] for c in cursor.description]
        user_sounds = [_row_to_sound(dict(zip(cols, r))) for r in cursor.fetchall()]
        return {
            "sounds": BUILTIN_SOUNDS + user_sounds,
            "settings": load_sound_settings(cursor, user_id),
            "max_bytes": MAX_SOUND_BYTES,
            "allowed_extensions": sorted(ALLOWED_EXTENSIONS),
        }
    except Exception as e:
        logger.error(f"[Sounds] list failed for {user_id}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Failed to list sounds: {e}")
    finally:
        if conn:
            conn.close()


@router.post("/api/sounds")
async def upload_sound(request: Request, file: UploadFile = File(...), name: str = Form(None)):
    """Upload a sound file to the library."""
    user_id = request.state.user_id
    original = os.path.basename(file.filename or "sound")
    ext = os.path.splitext(original)[1].lower()
    if ext not in ALLOWED_EXTENSIONS:
        raise HTTPException(
            status_code=400,
            detail=f"Unsupported sound type '{ext or '?'}'. Allowed: {', '.join(sorted(ALLOWED_EXTENSIONS))}",
        )
    content = await file.read()
    if not content:
        raise HTTPException(status_code=400, detail="The file is empty.")
    if len(content) > MAX_SOUND_BYTES:
        raise HTTPException(
            status_code=413,
            detail=f"Sound too large ({round(len(content) / 1048576, 1)} MB). Maximum is {MAX_SOUND_BYTES // 1048576} MB.",
        )
    sound_id = str(uuid4())
    stored_name = f"{sound_id}{ext}"
    mime = file.content_type if (file.content_type or "").startswith("audio/") else (
        mimetypes.guess_type(original)[0] or "audio/mpeg")
    display_name = _clean_name(name, os.path.splitext(original)[0])
    now = datetime.now(timezone.utc).isoformat()
    path = _file_path(user_id, stored_name)
    conn = None
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(content)
        conn = sqlite3.connect(DB_PATH)
        conn.execute(
            "INSERT INTO sounds (id, owner_id, name, kind, stored_name, mime, size_bytes, uri, created_datetime, modified_datetime) "
            "VALUES (?, ?, ?, 'upload', ?, ?, ?, NULL, ?, ?)",
            (sound_id, user_id, display_name, stored_name, mime, len(content), now, now),
        )
        conn.commit()
        logger.info(f"[Sounds] Uploaded {sound_id} '{display_name}' ({len(content)} bytes, {mime}) for {user_id}")
    except Exception as e:
        logger.error(f"[Sounds] upload failed for {user_id} ({original}): {e}", exc_info=True)
        try:
            if os.path.exists(path):
                os.remove(path)
        except Exception as cleanup_err:
            logger.error(f"[Sounds] cleanup of {path} failed: {cleanup_err}")
        raise HTTPException(status_code=500, detail=f"Upload failed: {e}")
    finally:
        if conn:
            conn.close()
    broadcast_sounds_changed("uploaded", sound_id)
    return {"id": sound_id, "name": display_name, "kind": "upload", "mime": mime,
            "size_bytes": len(content), "url": f"/api/sounds/{sound_id}/file",
            "created_datetime": now, "modified_datetime": now}


@router.post("/api/sounds/ringtone")
def add_ringtone(body: dict, request: Request):
    """Register a phone ringtone (picked in the Android app) as a library sound."""
    user_id = request.state.user_id
    uri = (body.get("uri") or "").strip()
    if not uri:
        raise HTTPException(status_code=400, detail="Ringtone uri is required")
    display_name = _clean_name(body.get("name"), "Phone ringtone")
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        # Picking the same ringtone twice returns the existing entry
        cursor.execute(
            "SELECT * FROM sounds WHERE owner_id = ? AND kind = 'ringtone' AND uri = ?",
            (user_id, uri),
        )
        existing = cursor.fetchone()
        if existing:
            return _row_to_sound(dict(zip([c[0] for c in cursor.description], existing)))
        sound_id = str(uuid4())
        now = datetime.now(timezone.utc).isoformat()
        cursor.execute(
            "INSERT INTO sounds (id, owner_id, name, kind, stored_name, mime, size_bytes, uri, created_datetime, modified_datetime) "
            "VALUES (?, ?, ?, 'ringtone', NULL, NULL, NULL, ?, ?, ?)",
            (sound_id, user_id, display_name, uri, now, now),
        )
        conn.commit()
        logger.info(f"[Sounds] Registered ringtone {sound_id} '{display_name}' uri={uri} for {user_id}")
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"[Sounds] ringtone register failed for {user_id} uri={uri}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Failed to add ringtone: {e}")
    finally:
        if conn:
            conn.close()
    broadcast_sounds_changed("ringtone_added", sound_id)
    return {"id": sound_id, "name": display_name, "kind": "ringtone", "uri": uri,
            "created_datetime": now, "modified_datetime": now}


@router.put("/api/sounds/{sound_id}")
def rename_sound(sound_id: str, body: dict, request: Request):
    """Rename a library sound. Built-ins can't be renamed."""
    user_id = request.state.user_id
    if sound_id in BUILTIN_IDS:
        raise HTTPException(status_code=400, detail="Built-in sounds can't be renamed")
    new_name = _clean_name(body.get("name"), "")
    if not new_name:
        raise HTTPException(status_code=400, detail="Name is required")
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        _get_owned_row(cursor, sound_id, user_id)
        cursor.execute(
            "UPDATE sounds SET name = ?, modified_datetime = ? WHERE id = ? AND owner_id = ?",
            (new_name, datetime.now(timezone.utc).isoformat(), sound_id, user_id),
        )
        conn.commit()
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"[Sounds] rename {sound_id} failed for {user_id}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Rename failed: {e}")
    finally:
        if conn:
            conn.close()
    broadcast_sounds_changed("renamed", sound_id)
    return {"id": sound_id, "name": new_name}


@router.delete("/api/sounds/{sound_id}")
def delete_sound(sound_id: str, request: Request):
    """Delete a library sound. Anything still using it plays its category default."""
    user_id = request.state.user_id
    if sound_id in BUILTIN_IDS:
        raise HTTPException(status_code=400, detail="Built-in sounds can't be deleted")
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        row = _get_owned_row(cursor, sound_id, user_id)
        cursor.execute("DELETE FROM sounds WHERE id = ? AND owner_id = ?", (sound_id, user_id))
        defaults_reset = _reset_defaults_using(cursor, user_id, sound_id)
        conn.commit()
        if row.get("stored_name"):
            path = _file_path(user_id, row["stored_name"])
            try:
                if os.path.exists(path):
                    os.remove(path)
            except Exception as e:
                logger.error(f"[Sounds] Deleted row {sound_id} but couldn't remove file {path}: {e}")
        logger.info(f"[Sounds] Deleted {sound_id} '{row.get('name')}' for {user_id} (defaults reset: {defaults_reset})")
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"[Sounds] delete {sound_id} failed for {user_id}: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Delete failed: {e}")
    finally:
        if conn:
            conn.close()
    broadcast_sounds_changed("deleted", sound_id)
    return {"message": "Sound deleted", "defaults_reset": defaults_reset}


@router.get("/api/sounds/{sound_id}/file")
def get_sound_file(sound_id: str, request: Request):
    """Serve an uploaded sound file (auth required, owner only)."""
    user_id = request.state.user_id
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        row = _get_owned_row(cursor, sound_id, user_id)
    finally:
        if conn:
            conn.close()
    if row["kind"] != "upload" or not row.get("stored_name"):
        raise HTTPException(status_code=404, detail="This sound has no file (phone ringtone)")
    path = _file_path(user_id, row["stored_name"])
    if not os.path.exists(path):
        logger.error(f"[Sounds] File missing on disk for {sound_id}: {path}")
        raise HTTPException(status_code=404, detail="Sound file missing on server")
    return FileResponse(path, media_type=row.get("mime") or "audio/mpeg",
                        headers={"Cache-Control": "private, max-age=86400"})
