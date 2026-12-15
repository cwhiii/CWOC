"""Database helpers, shared state, and utility functions for the CWOC backend.

Defines DB_PATH, _update_lock, CONTACT_IMAGES_DIR constants and provides
init_db(), serialization helpers, display name computation, system tag
computation, instance ID management, export envelope building, and version
info helpers.
"""

import asyncio
import re
import sqlite3
import json
import logging
import os
import time
from datetime import datetime
from typing import Optional, List, Any, Dict
from uuid import uuid4


logger = logging.getLogger(__name__)

# Database path
DB_PATH = "/app/data/app.db"


# ═══════════════════════════════════════════════════════════════════════════════
# Chit Response Cache — pre-built per-user JSON responses served from memory
# ═══════════════════════════════════════════════════════════════════════════════

class _ChitCache:
    """In-memory cache for the /api/chits response per user.
    
    Stores the fully-serialized JSON bytes (ready to return as a raw Response).
    Invalidated whenever any chit is created, updated, or deleted.
    Rebuilds eagerly in a background thread on invalidation so the cache
    is always warm when the browser asks.
    """
    def __init__(self):
        self._json_bytes = {}  # user_id → bytes (pre-serialized JSON)
        self._valid = {}  # user_id → bool
        self._built_at = {}  # user_id → timestamp
        self._rebuild_lock = {}  # user_id → bool (prevents concurrent rebuilds)
    
    def invalidate(self, user_id: str = None):
        """Mark cache as stale and immediately rebuild in background."""
        import threading
        if user_id:
            self._valid[user_id] = False
            threading.Thread(target=self._rebuild, args=(user_id,), daemon=True).start()
        else:
            # Invalidate all — rebuild each known user
            known_users = list(self._json_bytes.keys())
            self._valid.clear()
            for uid in known_users:
                threading.Thread(target=self._rebuild, args=(uid,), daemon=True).start()
    
    def _rebuild(self, user_id: str):
        """Rebuild the cache for a user (runs in background thread)."""
        if self._rebuild_lock.get(user_id):
            return  # Already rebuilding
        self._rebuild_lock[user_id] = True
        try:
            import json as _json
            from src.backend.routes.chits import _build_chit_list_for_user
            chits = _build_chit_list_for_user(user_id)
            json_bytes = _json.dumps(chits, default=str).encode("utf-8")
            self._json_bytes[user_id] = json_bytes
            self._valid[user_id] = True
            self._built_at[user_id] = time.time()
        except Exception as e:
            logger.warning(f"[ChitCache] Background rebuild failed for {user_id}: {e}")
        finally:
            self._rebuild_lock[user_id] = False
    
    def get_json(self, user_id: str):
        """Return cached pre-serialized JSON bytes or None if cache is stale/missing."""
        if self._valid.get(user_id):
            return self._json_bytes.get(user_id)
        return None
    
    def set_json(self, user_id: str, json_bytes: bytes):
        """Store the pre-serialized JSON bytes in cache."""
        self._json_bytes[user_id] = json_bytes
        self._valid[user_id] = True
        self._built_at[user_id] = time.time()


# Global singleton
chit_cache = _ChitCache()


def get_db_connection(db_path=None):
    """Create a SQLite connection with WAL mode and busy timeout for concurrency."""
    conn = sqlite3.connect(db_path or DB_PATH)
    conn.execute("PRAGMA journal_mode=WAL")
    conn.execute("PRAGMA busy_timeout=5000")
    return conn


# Lock to prevent concurrent update runs
_update_lock = asyncio.Lock()

# Create directory for contact images
CONTACT_IMAGES_DIR = "/app/data/contacts/profile_pictures/"
os.makedirs(CONTACT_IMAGES_DIR, exist_ok=True)

# Create directory for user profile images
USER_IMAGES_DIR = "/app/data/users/profile_pictures/"
os.makedirs(USER_IMAGES_DIR, exist_ok=True)


def compute_display_name(contact) -> str:
    """Concatenate prefix + given_name + middle_names + surname + suffix into a display name."""
    parts = []
    # Support both dict and Pydantic model access
    if isinstance(contact, dict):
        for field in ["prefix", "given_name", "middle_names", "surname", "suffix"]:
            val = contact.get(field)
            if val and val.strip():
                parts.append(val.strip())
    else:
        for field in ["prefix", "given_name", "middle_names", "surname", "suffix"]:
            val = getattr(contact, field, None)
            if val and val.strip():
                parts.append(val.strip())
    return " ".join(parts)


# JSON serialization/deserialization helpers
def serialize_json_field(data: Any) -> Optional[str]:
    if data is None:
        return None
    # If data is already a JSON string (e.g. from a round-trip through the API),
    # return it as-is to avoid double-encoding.
    if isinstance(data, str):
        stripped = data.strip()
        if stripped and stripped[0] in ('[', '{', '"'):
            try:
                json.loads(stripped)  # validate it's valid JSON
                return data
            except (json.JSONDecodeError, ValueError):
                pass
    try:
        return json.dumps(data)
    except TypeError as e:
        logger.error(f"Serialization error: {str(e)}")
        return None

def deserialize_json_field(data: Optional[str]) -> Any:
    if data is None:
        return None
    try:
        return json.loads(data)
    except json.JSONDecodeError as e:
        logger.error(f"Deserialization error: {str(e)}")
        return None


# ═══════════════════════════════════════════════════════════════════════════════
# Tag ID Helpers — UUID discrimination, system tag detection, resolution
# ═══════════════════════════════════════════════════════════════════════════════

_TAG_ID_PATTERN = re.compile(
    r'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$',
    re.IGNORECASE
)


def is_tag_id(value: str) -> bool:
    """Return True if value matches UUID v4 format (case-insensitive)."""
    if not isinstance(value, str):
        return False
    return bool(_TAG_ID_PATTERN.match(value))


def is_system_tag(value: str) -> bool:
    """Return True if value starts with 'CWOC_System/' or 'Habits/' (case-insensitive)."""
    if not isinstance(value, str):
        return False
    lower = value.lower()
    return lower.startswith("cwoc_system/") or lower.startswith("habits/")


def ensure_parent_tags(tags: list) -> int:
    """Add a real tag entry (with a UUID) for every missing ancestor path.
    A tag saved as "one/two" used to leave "one" as a display-only node that
    could not be edited or deleted. Each ancestor is now registered as an
    ordinary tag. Mutates `tags` in place and returns the number added.
    """
    from uuid import uuid4
    existing = {(t.get("name") or "").lower() for t in tags if isinstance(t, dict)}
    added = 0
    for tag in list(tags):
        if not isinstance(tag, dict):
            continue
        parts = (tag.get("name") or "").split("/")
        for depth in range(1, len(parts)):
            parent = "/".join(parts[:depth])
            if not parent or parent.lower() in existing:
                continue
            tags.append({"id": str(uuid4()), "name": parent,
                         "color": "#d4c4b0", "fontColor": "#5c3317", "favorite": False})
            existing.add(parent.lower())
            added += 1
    return added
def resolve_tag_ids(tag_ids: list, tag_registry: list) -> list:
    """Resolve a list of tag values (UUIDs and system tag strings) to [{id, name}] objects.

    For UUIDs: looks up the name from the registry. Orphaned UUIDs (not found) are
    logged as warnings and omitted from the result.
    For system tags: returns {"id": None, "name": the_system_tag_string}.
    """
    if not tag_ids:
        return []

    # Build a lookup from registry: id → tag object
    registry_by_id = {}
    for tag in (tag_registry or []):
        if isinstance(tag, dict) and tag.get("id"):
            registry_by_id[tag["id"]] = tag

    result = []
    for value in tag_ids:
        if not isinstance(value, str) or not value:
            continue
        if is_system_tag(value):
            result.append({"id": None, "name": value})
        elif is_tag_id(value):
            tag_obj = registry_by_id.get(value)
            if tag_obj:
                result.append({"id": value, "name": tag_obj.get("name", "")})
            else:
                logger.warning(f"Orphaned tag ID '{value}' — not found in tag registry, omitting")
        else:
            # Not a UUID and not a system tag — treat as legacy name string (shouldn't happen post-migration)
            logger.warning(f"Unexpected non-UUID, non-system tag value: '{value}'")
    return result


def get_tag_registry(conn, user_id: str) -> list:
    """Load the user's tag registry from settings. Returns list of tag objects, or [] if none."""
    try:
        cursor = conn.cursor()
        cursor.execute("SELECT tags FROM settings WHERE user_id = ?", (user_id,))
        row = cursor.fetchone()
        if not row or not row[0]:
            return []
        tags = deserialize_json_field(row[0])
        if isinstance(tags, list):
            return tags
        return []
    except Exception as e:
        logger.error(f"Error loading tag registry for user '{user_id}': {e}")
        return []


def compute_system_tags(chit, tag_registry: list = None) -> List[str]:
    """Compute system tags based on chit properties. Returns merged list of user tag IDs + system tag name strings.

    Args:
        chit: The chit object with properties to evaluate.
        tag_registry: Optional list of tag registry objects [{id, name, ...}].
            When provided, user tag UUIDs are resolved to names for the "Project" check.
            When None, falls back to old behavior (treats tag values as names).
    """
    system_tags = []
    if chit.due_datetime or chit.start_datetime or getattr(chit, 'point_in_time', None):
        system_tags.append("CWOC_System/Calendar")
    if chit.checklist:
        system_tags.append("CWOC_System/Checklists")
    if chit.alarm:
        system_tags.append("CWOC_System/Alarms")
    if chit.notification and getattr(chit, 'point_in_time', None):
        system_tags.append("CWOC_System/Reminders")

    # "Project" detection: check child_chits OR if any user tag name contains "Project"
    has_project_tag = False
    chit_tags = chit.tags or []
    if getattr(chit, 'child_chits', None):
        has_project_tag = True
    elif tag_registry is not None:
        # Build ID→name lookup from registry for resolving UUIDs
        id_to_name = {entry.get("id"): entry.get("name", "") for entry in tag_registry if entry.get("id")}
        for tag_val in chit_tags:
            if is_tag_id(tag_val):
                resolved_name = id_to_name.get(tag_val, "")
                if "project" in resolved_name.lower():
                    has_project_tag = True
                    break
            elif not is_system_tag(tag_val):
                # Legacy name string — check directly
                if "project" in tag_val.lower():
                    has_project_tag = True
                    break
    else:
        # No registry provided — fall back to old behavior (treat values as names)
        for tag_val in chit_tags:
            if not is_system_tag(tag_val) and "project" in tag_val.lower():
                has_project_tag = True
                break
    if has_project_tag:
        system_tags.append("CWOC_System/Projects")

    if chit.status in ["ToDo", "In Progress", "Blocked", "Complete", "Rejected"]:
        system_tags.append("CWOC_System/Tasks")
    if not (chit.due_datetime or chit.start_datetime or chit.end_datetime or getattr(chit, 'point_in_time', None)):
        system_tags.append("CWOC_System/Notes")
    if getattr(chit, 'email_message_id', None) or getattr(chit, 'email_status', None):
        system_tags.append("CWOC_System/Email")
        # Add email folder sub-tag
        email_folder = getattr(chit, 'email_folder', None)
        if email_folder == 'inbox':
            system_tags.append("CWOC_System/Email/Inbox")
        elif email_folder == 'sent':
            system_tags.append("CWOC_System/Email/Sent")
        elif email_folder == 'drafts':
            system_tags.append("CWOC_System/Email/Drafts")
        elif email_folder == 'trash':
            system_tags.append("CWOC_System/Email/Trash")
        # Add email status sub-tag for drafts without a folder yet
        email_status = getattr(chit, 'email_status', None)
        if email_status == 'draft' and email_folder != 'drafts':
            system_tags.append("CWOC_System/Email/Drafts")
    # Habit auto-tags
    if getattr(chit, 'habit', False):
        system_tags.append("Habits")
        title = getattr(chit, 'title', None)
        if title:
            system_tags.append(f"Habits/{title}")
    # Strip old flat system tags from user tags before merging
    old_system = {"Calendar", "Checklists", "Alarms", "Projects", "Tasks", "Notes"}
    user_tags = [t for t in chit_tags if t not in old_system and not is_system_tag(t)]
    return list(set(user_tags + system_tags))


def ensure_tags_in_settings(conn, user_id: str, tag_values: List[str]) -> Dict[str, str]:
    """Register tags in the user's settings if they aren't already there.

    Accepts a list of tag values that can be:
      - Tag_IDs (UUIDs) — validated against the registry, kept as-is
      - System tags (CWOC_System/, Habits/) — skipped entirely
      - Name strings — matched case-insensitively against existing registry entries;
        if found, uses existing ID; if not, generates a new UUID v4 and creates entry

    Returns a dict mapping name strings to their Tag_IDs (only for name inputs that
    were resolved or newly created). UUID inputs are not included in the mapping.
    """
    if not tag_values:
        return {}

    # Load existing registry
    cursor = conn.cursor()
    cursor.execute("SELECT tags FROM settings WHERE user_id = ?", (user_id,))
    row = cursor.fetchone()

    existing_tags = []
    if row and row[0]:
        existing_tags = deserialize_json_field(row[0]) or []

    # Build lookup maps from existing registry
    # id_set: set of known tag IDs for validation
    # name_to_entry: lowercase name → existing tag entry (for case-insensitive match)
    id_set = set()
    name_to_entry = {}
    for t in existing_tags:
        if isinstance(t, dict):
            tag_id = t.get("id")
            tag_name = t.get("name", "")
            if tag_id:
                id_set.add(tag_id)
            if tag_name:
                name_to_entry[tag_name.lower()] = t
        elif isinstance(t, str):
            # Legacy string-only entries (pre-migration)
            name_to_entry[t.lower()] = {"name": t}

    name_to_id_mapping = {}
    modified = False

    for value in tag_values:
        if not value or not isinstance(value, str):
            continue

        # Skip system tags — they don't go in the registry
        if is_system_tag(value):
            continue

        # If it's already a UUID, just validate it exists
        if is_tag_id(value):
            # UUID input — no mapping needed, just validate existence
            continue

        # It's a name string — check if it already exists (case-insensitive)
        lower_name = value.lower()
        if lower_name in name_to_entry:
            entry = name_to_entry[lower_name]
            existing_id = entry.get("id") if isinstance(entry, dict) else None
            if existing_id:
                name_to_id_mapping[value] = existing_id
            # If entry exists but has no ID yet (legacy), generate one
            elif isinstance(entry, dict):
                new_id = str(uuid4())
                entry["id"] = new_id
                id_set.add(new_id)
                name_to_id_mapping[value] = new_id
                modified = True
        else:
            # New tag — generate UUID and create registry entry
            new_id = str(uuid4())
            new_entry = {
                "id": new_id,
                "name": value,
                "color": None,
                "fontColor": None,
                "favorite": False
            }
            existing_tags.append(new_entry)
            id_set.add(new_id)
            name_to_entry[lower_name] = new_entry
            name_to_id_mapping[value] = new_id
            modified = True

    # Persist if we added or modified entries
    if modified:
        serialized = serialize_json_field(existing_tags)
        if row:
            cursor.execute("UPDATE settings SET tags = ? WHERE user_id = ?", (serialized, user_id))
        else:
            cursor.execute("INSERT INTO settings (user_id, tags) VALUES (?, ?)", (user_id, serialized))
        conn.commit()

    return name_to_id_mapping


# Database initialization
def init_db():
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        # Enable WAL mode for better concurrency (allows reads during writes)
        cursor.execute("PRAGMA journal_mode=WAL")
        # Set busy timeout to 5 seconds (wait instead of failing immediately)
        cursor.execute("PRAGMA busy_timeout=5000")
        cursor.execute("""
        CREATE TABLE IF NOT EXISTS chits (
            id TEXT PRIMARY KEY,
            title TEXT,
            note TEXT,
            tags TEXT,
            start_datetime TEXT,
            end_datetime TEXT,
            due_datetime TEXT,
            completed_datetime TEXT,
            status TEXT,
            priority TEXT,
            severity TEXT,
            checklist TEXT,
            alarm BOOLEAN,
            notification BOOLEAN,
            recurrence TEXT,
            recurrence_id TEXT,
            location TEXT,
            color TEXT,
            people TEXT,
            pinned BOOLEAN,
            archived BOOLEAN,
            deleted BOOLEAN,
            created_datetime TEXT,
            modified_datetime TEXT,
            is_project_master BOOLEAN DEFAULT 0,
            child_chits TEXT,
            all_day BOOLEAN DEFAULT 0,
            alerts TEXT,
            recurrence_rule TEXT,
            recurrence_exceptions TEXT
        )
        """)
        cursor.execute("""
        CREATE TABLE IF NOT EXISTS settings (
            user_id TEXT PRIMARY KEY,
            time_format TEXT,
            sex TEXT,
            snooze_length TEXT,
            default_filters TEXT,
            alarm_orientation TEXT,
            active_clocks TEXT,
            tags TEXT,
            custom_colors TEXT,
            visual_indicators TEXT,
            chit_options TEXT,
            calendar_snap TEXT DEFAULT '15'
        )
        """)
        conn.commit()
    except Exception as e:
        logger.error(f"Error initializing database: {str(e)}")
        raise
    finally:
        if conn:
            conn.close()


# Instance ID: generate a unique ID for this installation
def get_or_create_instance_id():
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        cursor.execute("CREATE TABLE IF NOT EXISTS instance_meta (key TEXT PRIMARY KEY, value TEXT)")
        cursor.execute("SELECT value FROM instance_meta WHERE key = 'instance_id'")
        row = cursor.fetchone()
        if row:
            return row[0]
        iid = str(uuid4())
        cursor.execute("INSERT INTO instance_meta (key, value) VALUES ('instance_id', ?)", (iid,))
        conn.commit()
        return iid
    except Exception as e:
        logger.error(f"Error getting instance ID: {str(e)}")
        return "unknown"
    finally:
        if conn:
            conn.close()


# Export envelope builder
def _build_export_envelope(data_type, data):
    """Build a self-contained export envelope with metadata and payload.
    Reads VERSION from /app/src/VERSION (production) or project-root VERSION (dev).
    """
    version = "unknown"
    for path in ["/app/src/VERSION", os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "VERSION")]:
        try:
            with open(path, "r") as f:
                first_line = f.readline().strip()
                if first_line:
                    version = first_line
                    break
        except (FileNotFoundError, IOError):
            continue
    return {
        "type": data_type,
        "version": version,
        "exported_at": datetime.utcnow().isoformat() + "Z",
        "instance_id": get_or_create_instance_id(),
        "data": data,
    }


# Version info helpers
def get_version_info():
    """Read version + installed_datetime from instance_meta.
    Returns {"version": str, "installed_datetime": str|None}."""
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        cursor.execute("SELECT key, value FROM instance_meta WHERE key IN ('version', 'installed_datetime')")
        rows = {row[0]: row[1] for row in cursor.fetchall()}
        return {
            "version": rows.get("version", "unknown"),
            "installed_datetime": rows.get("installed_datetime", None)
        }
    except Exception as e:
        logger.error(f"Error getting version info: {str(e)}")
        return {"version": "unknown", "installed_datetime": None}
    finally:
        if conn:
            conn.close()

def update_version_info(version, installed_datetime):
    """Upsert version and installed_datetime into instance_meta."""
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        cursor.execute(
            "INSERT INTO instance_meta (key, value) VALUES ('version', ?) "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            (version,)
        )
        cursor.execute(
            "INSERT INTO instance_meta (key, value) VALUES ('installed_datetime', ?) "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            (installed_datetime,)
        )
        conn.commit()
    except Exception as e:
        logger.error(f"Error updating version info: {str(e)}")
    finally:
        if conn:
            conn.close()

def utcnow_iso() -> str:
    """Return current UTC time as ISO 8601 string with Z suffix."""
    return datetime.utcnow().isoformat() + "Z"


def row_to_dict(cursor, row) -> dict:
    """Convert a sqlite3 row tuple to a dict using cursor.description."""
    columns = [col[0] for col in cursor.description]
    return dict(zip(columns, row))


def get_next_sync_version(cursor) -> int:
    """Atomically get and increment the global sync version counter.

    Must be called within the same transaction as the record write.
    Returns the version number assigned to the current write.
    """
    cursor.execute("UPDATE sync_state SET next_version = next_version + 1 WHERE id = 1")
    cursor.execute("SELECT next_version - 1 FROM sync_state WHERE id = 1")
    return cursor.fetchone()[0]


def require_admin(request) -> str:
    """Check that the requesting user is an admin. Return user_id if so, raise 403 otherwise."""
    from fastapi import HTTPException
    user_id = getattr(request.state, "user_id", None)
    if not user_id:
        raise HTTPException(status_code=401, detail="Not authenticated")
    conn = sqlite3.connect(DB_PATH)
    try:
        cursor = conn.cursor()
        cursor.execute("SELECT is_admin FROM contacts WHERE id = ? AND username IS NOT NULL", (user_id,))
        row = cursor.fetchone()
        if not row or not row[0]:
            raise HTTPException(status_code=403, detail="Admin access required")
    finally:
        conn.close()
    return user_id


def seed_version_info():
    """At startup, always sync version from /app/src/VERSION into the database."""
    # Import here to avoid circular imports — audit helpers live in routes.audit
    from src.backend.routes.audit import get_current_actor, insert_audit_entry

    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()

        # Read the currently stored version before upserting
        old_version = None
        try:
            cursor.execute("SELECT value FROM instance_meta WHERE key = 'version'")
            row = cursor.fetchone()
            if row:
                old_version = row[0]
        except Exception:
            pass

        # Read version from /app/src/VERSION
        version = "unknown"
        try:
            with open("/app/src/VERSION", "r") as f:
                first_line = f.readline().strip()
                if first_line:
                    version = first_line
        except (FileNotFoundError, IOError):
            pass
        installed_datetime = datetime.utcnow().isoformat() + "Z"
        # Upsert version
        cursor.execute(
            "INSERT INTO instance_meta (key, value) VALUES ('version', ?) "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            (version,)
        )
        # Only set installed_datetime if it doesn't exist yet
        cursor.execute(
            "INSERT OR IGNORE INTO instance_meta (key, value) VALUES ('installed_datetime', ?)",
            (installed_datetime,)
        )
        # Update installed_datetime when version changes
        if old_version is not None and old_version != version:
            cursor.execute(
                "INSERT INTO instance_meta (key, value) VALUES ('installed_datetime', ?) "
                "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                (installed_datetime,)
            )
        conn.commit()

        # Audit: log version change if version actually changed
        if old_version is not None and old_version != version:
            try:
                audit_conn = sqlite3.connect(DB_PATH)
                actor = get_current_actor()
                changes = [{"field": "version", "old": old_version, "new": version}]
                insert_audit_entry(audit_conn, "system", "version", "updated", actor, changes=changes)
                audit_conn.commit()
                audit_conn.close()
            except Exception as e:
                logger.error(f"Audit: failed to log version change in seed_version_info: {str(e)}")

    except Exception as e:
        logger.error(f"Error seeding version info: {str(e)}")
    finally:
        if conn:
            conn.close()
