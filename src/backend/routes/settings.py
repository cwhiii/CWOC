"""Settings API routes for the CWOC backend.

Provides endpoints for getting/saving user settings, standalone alert CRUD,
and alert state management (dismiss/snooze persistence).
"""

import logging
import sqlite3
from datetime import datetime, timedelta
from uuid import uuid4
from zoneinfo import available_timezones

from fastapi import APIRouter, BackgroundTasks, HTTPException, Request

from src.backend.db import (
    DB_PATH, serialize_json_field, deserialize_json_field,
    get_next_sync_version, is_system_tag, chit_cache, ensure_parent_tags,
)
from src.backend.routes.audit import (
    insert_audit_entry, compute_audit_diff, get_actor_from_request, _run_auto_prune,
)
from src.backend.routes.email import _encrypt_password


logger = logging.getLogger(__name__)
router = APIRouter()


# ═══════════════════════════════════════════════════════════════════════════
# Settings CRUD
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/settings/{user_id}")
def get_settings(user_id: str, request: Request):
    # Validate that the requested user_id matches the authenticated user
    authenticated_user_id = request.state.user_id
    if user_id != authenticated_user_id:
        raise HTTPException(status_code=403, detail="Cannot access another user's settings")
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        conn.execute("PRAGMA busy_timeout=5000")
        cursor = conn.cursor()
        cursor.execute("SELECT * FROM settings WHERE user_id = ?", (authenticated_user_id,))
        row = cursor.fetchone()
        if not row:
            return {"user_id": authenticated_user_id}  # Return empty settings
        settings = dict(zip([col[0] for col in cursor.description], row))
        settings["tags"] = deserialize_json_field(settings["tags"])
        settings["default_filters"] = deserialize_json_field(settings["default_filters"])
        settings["custom_colors"] = deserialize_json_field(settings["custom_colors"])
        settings["visual_indicators"] = deserialize_json_field(settings["visual_indicators"])
        settings["chit_options"] = deserialize_json_field(settings["chit_options"])
        settings["active_clocks"] = deserialize_json_field(settings.get("active_clocks"))
        settings["saved_locations"] = deserialize_json_field(settings.get("saved_locations"))
        settings["default_notifications"] = deserialize_json_field(settings.get("default_notifications"))
        settings["shared_tags"] = deserialize_json_field(settings.get("shared_tags"))
        settings["kiosk_users"] = deserialize_json_field(settings.get("kiosk_users"))
        settings["email_account"] = deserialize_json_field(settings.get("email_account"))
        # Multi-account email: deserialize and decrypt passwords
        settings["email_accounts"] = deserialize_json_field(settings.get("email_accounts"))
        if isinstance(settings.get("email_accounts"), list):
            for acct in settings["email_accounts"]:
                if isinstance(acct, dict) and acct.get("password_encrypted"):
                    try:
                        from src.backend.routes.email import _decrypt_password
                        acct["password"] = _decrypt_password(acct["password_encrypted"])
                    except Exception as e:
                        logger.error(f"Failed to decrypt email password for account {acct.get('email', '?')}: {e}")
                        acct["password"] = ""
        # Decrypt the email password so the frontend can populate the field (legacy single account)
        if isinstance(settings.get("email_account"), dict) and settings["email_account"].get("password_encrypted"):
            try:
                from src.backend.routes.email import _decrypt_password  # lazy import to avoid circular deps
                settings["email_account"]["password"] = _decrypt_password(settings["email_account"]["password_encrypted"])
            except Exception as e:
                logger.error(f"Failed to decrypt email password: {e}")
                settings["email_account"]["password"] = ""
        settings["default_show_habits_on_calendar"] = settings.get("default_show_habits_on_calendar", "1")
        settings["map_default_lat"] = settings.get("map_default_lat")
        settings["map_default_lon"] = settings.get("map_default_lon")
        settings["map_default_zoom"] = settings.get("map_default_zoom")
        settings["map_auto_zoom"] = settings.get("map_auto_zoom", "1")
        settings["default_share_contacts"] = settings.get("default_share_contacts", "1")
        settings["checklist_autosave"] = settings.get("checklist_autosave", "1")
        settings["view_order"] = deserialize_json_field(settings.get("view_order"))
        settings["recent_tags"] = deserialize_json_field(settings.get("recent_tags"))
        settings["session_lifetime"] = settings.get("session_lifetime", "24")
        settings["autosave_desktop"] = settings.get("autosave_desktop", "0")
        settings["autosave_mobile"] = settings.get("autosave_mobile", "0")
        settings["custom_view_filters"] = deserialize_json_field(settings.get("custom_view_filters"))
        settings["hidden_views"] = deserialize_json_field(settings.get("hidden_views"))
        # Sound library defaults/volume/ramp, merged over the built-in defaults
        from src.backend.routes.sounds import normalize_sound_settings
        settings["sound_settings"] = normalize_sound_settings(settings.get("sound_settings"))
        settings["kiosk_selected_tags"] = deserialize_json_field(settings.get("kiosk_selected_tags"))
        settings["omni_layout"] = deserialize_json_field(settings.get("omni_layout"))
        settings["omni_locked_filters"] = deserialize_json_field(settings.get("omni_locked_filters"))

        # ── Include bundles data (piggyback on settings to avoid separate API call) ──
        try:
            # Ensure auto-bundles exist (Newsletters, Receipts, Calendar Invites)
            from src.backend.routes.bundles import _initialize_default_bundles, ensure_auto_bundles_exist
            try:
                ensure_auto_bundles_exist(authenticated_user_id)
            except Exception as auto_err:
                logger.warning(f"Failed to ensure auto-bundles in settings: {auto_err}")

            cursor.execute(
                "SELECT * FROM bundles WHERE owner_id = ? ORDER BY display_order ASC",
                (authenticated_user_id,),
            )
            bundle_rows = cursor.fetchall()
            if not bundle_rows:
                # Auto-initialize default bundles
                conn.close()
                conn = None
                try:
                    _initialize_default_bundles(authenticated_user_id)
                except Exception as init_err:
                    logger.error(f"Failed to init default bundles: {init_err}")
                conn = sqlite3.connect(DB_PATH)
                cursor = conn.cursor()
                cursor.execute(
                    "SELECT * FROM bundles WHERE owner_id = ? ORDER BY display_order ASC",
                    (authenticated_user_id,),
                )
                bundle_rows = cursor.fetchall()

            bundles = []
            if bundle_rows:
                bundle_cols = [col[0] for col in cursor.description]
                for brow in bundle_rows:
                    b = dict(zip(bundle_cols, brow))
                    cursor.execute(
                        "SELECT rule_id FROM bundle_rules WHERE bundle_id = ? AND owner_id = ?",
                        (b["id"], authenticated_user_id),
                    )
                    b["rule_ids"] = [r[0] for r in cursor.fetchall()]
                    bundles.append(b)
            settings["bundles"] = bundles
        except Exception as bundle_err:
            logger.error(f"Error loading bundles in settings: {bundle_err}")
            settings["bundles"] = []

        return settings
    except Exception as e:
        logger.error(f"Error fetching settings: {str(e)}")
        raise HTTPException(status_code=500, detail=f"Failed to fetch settings: {str(e)}")
    finally:
        if conn:
            conn.close()

@router.post("/api/settings")
async def save_settings(request: Request, background_tasks: BackgroundTasks):
    """Partial-update settings save. Only fields present in the request body are
    updated — omitted fields are left untouched in the database. This prevents
    partial saves from wiping unrelated settings."""
    import json as _json

    authenticated_user_id = request.state.user_id

    # Parse raw JSON body so we know exactly which keys were sent
    body = await request.json()

    # Validate user_id if provided
    sent_user_id = body.get("user_id", authenticated_user_id)
    if sent_user_id != authenticated_user_id:
        raise HTTPException(status_code=403, detail="Cannot modify another user's settings")

    # Validate reserved tag namespace
    if "tags" in body and body["tags"]:
        for tag in body["tags"]:
            if isinstance(tag, dict) and is_system_tag(tag.get("name", "")):
                from fastapi.responses import JSONResponse
                return JSONResponse(
                    status_code=400,
                    content={"error": "Tags starting with 'CWOC_System/' or 'Habits/' are reserved for system use and cannot be registered."}
                )

    # ── Tag processing: ID assignment, validation, cascade rename ──
    _tags_renamed = False
    if "tags" in body and isinstance(body["tags"], list):
        incoming_tags = body["tags"]

        # A. ID Assignment — assign UUID v4 to any tag missing an id
        for tag in incoming_tags:
            if isinstance(tag, dict) and (not tag.get("id")):
                tag["id"] = str(uuid4())

        # C. Validation — Name Length (1-200 chars after trim)
        for tag in incoming_tags:
            if isinstance(tag, dict):
                name = (tag.get("name") or "").strip()
                tag["name"] = name  # normalize trimmed name back
                if len(name) < 1 or len(name) > 200:
                    from fastapi.responses import JSONResponse
                    return JSONResponse(
                        status_code=400,
                        content={"error": f"Tag name must be 1-200 characters. Invalid: '{tag.get('name', '')}'"}
                    )

        # D. Validation — System Tag Prefix (already checked above, but re-check after trim)
        for tag in incoming_tags:
            if isinstance(tag, dict) and is_system_tag(tag.get("name", "")):
                from fastapi.responses import JSONResponse
                return JSONResponse(
                    status_code=400,
                    content={"error": "Tags starting with 'CWOC_System/' or 'Habits/' are reserved for system use and cannot be registered."}
                )

        # B. Validation — Duplicate Names (case-insensitive)
        seen_names = {}
        duplicates = []
        for tag in incoming_tags:
            if isinstance(tag, dict):
                lower_name = tag.get("name", "").lower()
                if lower_name in seen_names:
                    if lower_name not in [d.lower() for d in duplicates]:
                        duplicates.append(tag.get("name", ""))
                else:
                    seen_names[lower_name] = True
        if duplicates:
            from fastapi.responses import JSONResponse
            return JSONResponse(
                status_code=400,
                content={"error": f"Duplicate tag name(s): {', '.join(duplicates)}"}
            )

        # E. Cascade Parent Rename — compare incoming vs old tags by ID
        # Load old tags from DB to detect renames
        old_tags = []
        try:
            conn_tmp = sqlite3.connect(DB_PATH)
            cur_tmp = conn_tmp.cursor()
            cur_tmp.execute("SELECT tags FROM settings WHERE user_id = ?", (authenticated_user_id,))
            row_tmp = cur_tmp.fetchone()
            if row_tmp and row_tmp[0]:
                old_tags = deserialize_json_field(row_tmp[0]) or []
            conn_tmp.close()
        except Exception:
            pass

        # Build old ID→name map
        old_id_to_name = {}
        for tag in old_tags:
            if isinstance(tag, dict) and tag.get("id"):
                old_id_to_name[tag["id"]] = tag.get("name", "")

        # Detect renames and apply cascade
        renames = {}  # old_name → new_name
        for tag in incoming_tags:
            if isinstance(tag, dict) and tag.get("id"):
                tag_id = tag["id"]
                new_name = tag.get("name", "")
                old_name = old_id_to_name.get(tag_id)
                if old_name is not None and old_name != new_name:
                    renames[old_name] = new_name

        # Apply cascade: update child tag names for each rename
        if renames:
            _tags_renamed = True
            for old_prefix, new_prefix in renames.items():
                child_prefix = old_prefix + "/"
                for tag in incoming_tags:
                    if isinstance(tag, dict):
                        tag_name = tag.get("name", "")
                        if tag_name.startswith(child_prefix):
                            tag["name"] = new_prefix + "/" + tag_name[len(child_prefix):]

        # F. Reject Rename on Path Collision — check for collisions after cascade
        if renames:
            post_rename_names = {}
            collisions = []
            for tag in incoming_tags:
                if isinstance(tag, dict):
                    lower_name = tag.get("name", "").lower()
                    if lower_name in post_rename_names:
                        if lower_name not in [c.lower() for c in collisions]:
                            collisions.append(tag.get("name", ""))
                    else:
                        post_rename_names[lower_name] = True
            if collisions:
                from fastapi.responses import JSONResponse
                return JSONResponse(
                    status_code=400,
                    content={"error": f"Rename would cause path collision(s): {', '.join(collisions)}"}
                )

        # G. Register ancestor paths ("one" for "one/two") as real, editable tags
        ensure_parent_tags(incoming_tags)
        # Update body with processed tags
        body["tags"] = incoming_tags

    # Validate timezone fields against IANA timezone database
    _valid_timezones = available_timezones()
    if "default_timezone" in body:
        tz_val = body["default_timezone"]
        if tz_val is not None and tz_val != "" and tz_val not in _valid_timezones:
            raise HTTPException(
                status_code=400,
                detail=f"Invalid timezone: '{tz_val}' is not a recognized IANA timezone"
            )
    if "timezone_override" in body:
        tz_val = body["timezone_override"]
        if tz_val is not None and tz_val != "" and tz_val not in _valid_timezones:
            raise HTTPException(
                status_code=400,
                detail=f"Invalid timezone: '{tz_val}' is not a recognized IANA timezone"
            )

    # Fields that need JSON serialization before storage
    JSON_FIELDS = {
        "tags", "default_filters", "custom_colors", "visual_indicators",
        "chit_options", "default_notifications", "kiosk_users", "shared_tags",
        "recent_tags", "custom_view_filters", "hidden_views", "kiosk_selected_tags",
        "omni_layout", "omni_locked_filters", "sound_settings",
    }

    # All valid settings columns (excluding user_id which is the key)
    VALID_COLUMNS = {
        "time_format", "sex", "snooze_length", "default_filters",
        "alarm_orientation", "active_clocks", "saved_locations", "tags",
        "custom_colors", "visual_indicators", "chit_options", "calendar_snap",
        "week_start_day", "work_start_hour", "work_end_hour", "work_days",
        "enabled_periods", "custom_days_count", "all_view_start_hour",
        "all_view_end_hour", "day_scroll_to_hour", "username",
        "audit_log_max_days", "audit_log_max_mb", "log_max_days", "log_max_mb",
        "default_notifications",
        "unit_system", "habits_success_window", "overdue_border_color",
        "blocked_border_color", "shared_tags", "kiosk_users", "hide_declined",
        "default_show_habits_on_calendar", "map_default_lat", "map_default_lon",
        "map_default_zoom", "map_auto_zoom", "email_account", "email_accounts",
        "attachment_max_size_mb", "attachment_max_storage_mb",
        "default_share_contacts", "checklist_autosave", "autosave_desktop",
        "autosave_mobile", "view_order", "recent_tags", "paginate_email",
        "bundles_multi_placement", "bundles_enabled", "bundles_show_count",
        "show_map_thumbnails", "session_lifetime", "omni_layout",
        "omni_locked_filters", "omni_hst_clock_mode", "omni_email_count",
        "omni_normalize_colors", "custom_view_filters",
        "default_timezone", "timezone_override",
        "default_view", "badges_completed_window",
        # Migration 7→8 fields (Android parity)
        "clock_orientation", "hidden_views", "combine_alerts",
        "projects_show_child_count", "projects_show_checklist_count",
        "email_check_interval", "email_max_pull", "email_signature",
        "email_bundles_count_display",
        "instance_name", "welcome_message", "audit_log_pruning_enabled",
        "tailscale_enabled", "tailscale_auth_key",
        "ntfy_enabled", "ha_enabled", "ha_poll_interval",
        "kiosk_selected_tags",
        # Email privacy (already in DB from earlier migration)
        "email_block_tracking_pixels", "email_external_content",
        "email_read_receipts", "email_undo_send_delay", "email_group_by",
        "email_esc_quick_exit",
        "sound_settings",
    }

    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()

        # --- Audit: fetch old settings before update ---
        old_settings_dict = None
        try:
            cursor.execute("SELECT * FROM settings WHERE user_id = ?", (authenticated_user_id,))
            old_row = cursor.fetchone()
            if old_row:
                old_settings_dict = dict(zip([col[0] for col in cursor.description], old_row))
        except Exception as e:
            logger.error(f"Audit: failed to fetch old settings: {str(e)}")

        # Build the update dict from only the keys that were actually sent
        update_dict = {}
        for key, value in body.items():
            if key == "user_id":
                continue  # Not a settable column
            if key not in VALID_COLUMNS:
                continue  # Ignore unknown fields

            # Serialize JSON fields
            if key == "tags" and value is not None:
                # Tags come as list of dicts from frontend
                if isinstance(value, list):
                    update_dict[key] = serialize_json_field(value)
                else:
                    update_dict[key] = value
            elif key == "sound_settings" and value is not None:
                from src.backend.routes.sounds import normalize_sound_settings
                update_dict[key] = serialize_json_field(normalize_sound_settings(value))
            elif key in JSON_FIELDS and value is not None:
                update_dict[key] = serialize_json_field(value)
            elif key == "email_account" and value is not None:
                # Encrypt email password before storing
                try:
                    acct = _json.loads(value) if isinstance(value, str) else value
                    if isinstance(acct, dict) and acct.get("password"):
                        acct["password_encrypted"] = _encrypt_password(acct["password"])
                        del acct["password"]
                    elif isinstance(acct, dict) and not acct.get("password") and not acct.get("password_encrypted"):
                        # No new password — preserve old encrypted password
                        if old_settings_dict and old_settings_dict.get("email_account"):
                            old_acct = deserialize_json_field(old_settings_dict["email_account"])
                            if isinstance(old_acct, dict) and old_acct.get("password_encrypted"):
                                acct["password_encrypted"] = old_acct["password_encrypted"]
                    update_dict[key] = serialize_json_field(acct) if isinstance(acct, dict) else value
                except Exception as e:
                    logger.error(f"Error processing email_account password: {str(e)}")
                    update_dict[key] = value
            elif key == "email_accounts" and value is not None:
                # Encrypt email passwords for multi-account
                try:
                    accounts = _json.loads(value) if isinstance(value, str) else value
                    if isinstance(accounts, list):
                        old_accounts_by_id = {}
                        if old_settings_dict and old_settings_dict.get("email_accounts"):
                            old_list = deserialize_json_field(old_settings_dict["email_accounts"])
                            if isinstance(old_list, list):
                                for oa in old_list:
                                    if isinstance(oa, dict) and oa.get("id"):
                                        old_accounts_by_id[oa["id"]] = oa
                        for acct in accounts:
                            if not isinstance(acct, dict):
                                continue
                            if acct.get("password"):
                                acct["password_encrypted"] = _encrypt_password(acct["password"])
                                del acct["password"]
                            elif not acct.get("password_encrypted"):
                                old_acct = old_accounts_by_id.get(acct.get("id"))
                                if old_acct and old_acct.get("password_encrypted"):
                                    acct["password_encrypted"] = old_acct["password_encrypted"]
                        update_dict[key] = serialize_json_field(accounts)
                    else:
                        update_dict[key] = value
                except Exception as e:
                    logger.error(f"Error processing email_accounts passwords: {str(e)}")
                    update_dict[key] = value
            else:
                update_dict[key] = value

        if not update_dict:
            return {"user_id": authenticated_user_id, "status": "no changes"}

        # Ensure the row exists (INSERT if brand new user)
        if not old_settings_dict:
            cursor.execute("INSERT OR IGNORE INTO settings (user_id) VALUES (?)", (authenticated_user_id,))

        # Assign sync_version for mobile sync tracking
        sync_version = get_next_sync_version(cursor)
        update_dict["sync_version"] = sync_version

        # Build dynamic UPDATE statement with only the provided fields
        set_clauses = [f"{col} = ?" for col in update_dict.keys()]
        values = list(update_dict.values()) + [authenticated_user_id]
        cursor.execute(
            f"UPDATE settings SET {', '.join(set_clauses)} WHERE user_id = ?",
            values
        )

        # --- Audit: compute diff and insert entry if anything changed ---
        try:
            if old_settings_dict:
                audit_exclude = {"modified_datetime", "created_datetime", "user_id"}
                changes = compute_audit_diff(old_settings_dict, update_dict, exclude_fields=audit_exclude)
                if changes:
                    actor = get_actor_from_request(request)
                    insert_audit_entry(conn, "settings", authenticated_user_id, "updated", actor, changes=changes)
        except Exception as e:
            logger.error(f"Audit: failed to log settings change: {str(e)}")

        conn.commit()

        # G. Invalidate chit cache on tag rename — cached responses contain resolved names
        if _tags_renamed:
            try:
                chit_cache.invalidate(authenticated_user_id)
                logger.info(f"Chit cache invalidated for user '{authenticated_user_id}' due to tag rename")
            except Exception as e:
                logger.error(f"Failed to invalidate chit cache on tag rename: {str(e)}")

        # Sound defaults/volume/ramp or an inbox's sound changed — tell every tab/device
        if "sound_settings" in update_dict or "email_accounts" in update_dict:
            from src.backend.routes.sounds import broadcast_sounds_changed
            broadcast_sounds_changed("settings")

        # Auto-prune audit log if limits changed
        try:
            if "audit_log_max_days" in update_dict or "audit_log_max_mb" in update_dict:
                _run_auto_prune()
        except Exception as e:
            logger.error(f"Auto-prune after settings save failed: {str(e)}")

        # Auto-prune client/update logs if limits changed
        try:
            if "log_max_days" in update_dict or "log_max_mb" in update_dict:
                from src.backend.routes.client_log import _maybe_rotate
                _maybe_rotate()
        except Exception as e:
            logger.error(f"Log prune after settings save failed: {str(e)}")

        # ── Timezone change detection: recalculate floating alerts ──
        # If timezone_override or default_timezone changed, trigger recalculation
        # of all pending floating chit alerts in a background task (within 60s).
        try:
            _tz_changed = False
            if old_settings_dict:
                old_override = (old_settings_dict.get("timezone_override") or "").strip()
                old_default = (old_settings_dict.get("default_timezone") or "").strip()
                new_override = (update_dict.get("timezone_override", old_override) or "").strip() if "timezone_override" in update_dict else old_override
                new_default = (update_dict.get("default_timezone", old_default) or "").strip() if "default_timezone" in update_dict else old_default
                # Determine effective timezone before and after
                old_effective = old_override if old_override else (old_default if old_default else "UTC")
                new_effective = new_override if new_override else (new_default if new_default else "UTC")
                if old_effective != new_effective:
                    _tz_changed = True
            elif "timezone_override" in update_dict or "default_timezone" in update_dict:
                # New user row — any timezone setting is a "change" from default UTC
                _tz_changed = True

            if _tz_changed:
                from src.backend.schedulers import recalculate_floating_alerts
                background_tasks.add_task(recalculate_floating_alerts, authenticated_user_id)
                logger.info(f"Timezone change detected for user '{authenticated_user_id}' — scheduled floating alert recalculation")
        except Exception as e:
            logger.error(f"Timezone change detection failed: {str(e)}")

        return {"user_id": authenticated_user_id, "status": "ok"}
    except Exception as e:
        logger.error(f"Error saving settings: {str(e)}")
        raise HTTPException(status_code=500, detail=f"Failed to save settings: {str(e)}")
    finally:
        if conn:
            conn.close()


# ═══════════════════════════════════════════════════════════════════════════
# Standalone (Independent) Alerts
# ═══════════════════════════════════════════════════════════════════════════

def _broadcast_standalone_alerts_changed(action: str, alert_id: str) -> None:
    """Tell connected devices the independent alerts changed.
    Independent alerts aren't part of the chit sync, so without this the Android
    app wouldn't learn about alarms created/edited/deleted on web until the
    Alerts screen was opened — and so couldn't ring them. Best-effort."""
    try:
        from src.backend.routes.health import broadcast_sync_from_thread
        broadcast_sync_from_thread({"type": "standalone_alerts_changed", "action": action, "id": alert_id})
        logger.info(f"Standalone alerts broadcast: {action} id={alert_id}")
    except Exception as e:
        logger.warning(f"Standalone alerts broadcast failed (best-effort): {action} id={alert_id}: {e}")


@router.get("/api/standalone-alerts")
def get_standalone_alerts(request: Request):
    conn = None
    try:
        user_id = request.state.user_id
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        cursor = conn.cursor()
        cursor.execute("SELECT * FROM standalone_alerts WHERE owner_id = ? ORDER BY created_datetime DESC", (user_id,))
        rows = cursor.fetchall()
        results = []
        for row in rows:
            item = dict(row)
            item["data"] = deserialize_json_field(item.get("data"))
            results.append(item)
        return results
    except Exception as e:
        logger.error(f"Error fetching standalone alerts: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


@router.post("/api/standalone-alerts")
def create_standalone_alert(body: dict, request: Request):
    conn = None
    try:
        user_id = request.state.user_id
        alert_id = str(uuid4())
        now = datetime.utcnow().isoformat()
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        _type = body.get("_type", "alarm")
        name = body.get("name", "")
        data = {k: v for k, v in body.items() if k not in ("id", "created_datetime", "modified_datetime")}
        cursor.execute(
            "INSERT INTO standalone_alerts (id, _type, name, data, created_datetime, modified_datetime, owner_id) VALUES (?,?,?,?,?,?,?)",
            (alert_id, _type, name, serialize_json_field(data), now, now, user_id)
        )
        # Audit logging
        try:
            actor = get_actor_from_request(request)
            insert_audit_entry(conn, "independent_alert", alert_id, "created", actor, entity_summary=f"{_type}: {name}" if name else _type)
        except Exception as e:
            logger.error(f"Audit logging failed for independent alert creation: {str(e)}")
        conn.commit()
        _broadcast_standalone_alerts_changed("created", alert_id)
        data["id"] = alert_id
        data["created_datetime"] = now
        data["modified_datetime"] = now
        return data
    except Exception as e:
        logger.error(f"Error creating standalone alert: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


@router.put("/api/standalone-alerts/{alert_id}")
def update_standalone_alert(alert_id: str, body: dict, request: Request):
    conn = None
    try:
        user_id = request.state.user_id
        now = datetime.utcnow().isoformat()
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        # Capture old state for audit diff — verify ownership
        cursor.execute("SELECT * FROM standalone_alerts WHERE id=? AND owner_id=?", (alert_id, user_id))
        old_row = cursor.fetchone()
        old_data_str = None
        if old_row:
            old_cols = [col[0] for col in cursor.description]
            old_dict = dict(zip(old_cols, old_row))
            old_data_str = old_dict.get("data")

        _type = body.get("_type", "alarm")
        name = body.get("name", "")
        data = {k: v for k, v in body.items() if k not in ("id", "created_datetime", "modified_datetime")}
        new_data_str = serialize_json_field(data)
        cursor.execute(
            "UPDATE standalone_alerts SET _type=?, name=?, data=?, modified_datetime=? WHERE id=? AND owner_id=?",
            (_type, name, new_data_str, now, alert_id, user_id)
        )
        if cursor.rowcount == 0:
            raise HTTPException(status_code=404, detail="Standalone alert not found")
        # Audit logging
        try:
            if old_data_str != new_data_str:
                changes = [{"field": "data", "old": old_data_str, "new": new_data_str}]
                actor = get_actor_from_request(request)
                insert_audit_entry(conn, "independent_alert", alert_id, "updated", actor, changes=changes, entity_summary=f"{_type}: {name}" if name else _type)
        except Exception as e:
            logger.error(f"Audit logging failed for independent alert update: {str(e)}")
        conn.commit()
        _broadcast_standalone_alerts_changed("updated", alert_id)
        data["id"] = alert_id
        data["modified_datetime"] = now
        return data
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"Error updating standalone alert: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


@router.delete("/api/standalone-alerts/{alert_id}")
def delete_standalone_alert(alert_id: str, request: Request):
    conn = None
    try:
        user_id = request.state.user_id
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        # Get name for audit summary before deleting — verify ownership
        cursor.execute("SELECT _type, name FROM standalone_alerts WHERE id=? AND owner_id=?", (alert_id, user_id))
        row = cursor.fetchone()
        summary = None
        if row:
            summary = f"{row[0]}: {row[1]}" if row[1] else row[0]
        cursor.execute("DELETE FROM standalone_alerts WHERE id=? AND owner_id=?", (alert_id, user_id))
        if cursor.rowcount == 0:
            raise HTTPException(status_code=404, detail="Standalone alert not found")
        # Audit logging
        try:
            actor = get_actor_from_request(request)
            insert_audit_entry(conn, "independent_alert", alert_id, "deleted", actor, entity_summary=summary)
        except Exception as e:
            logger.error(f"Audit logging failed for independent alert deletion: {str(e)}")
        conn.commit()
        _broadcast_standalone_alerts_changed("deleted", alert_id)
        return {"message": "Standalone alert deleted"}
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"Error deleting standalone alert: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


# ═══════════════════════════════════════════════════════════════════════════
# Alert State (dismiss/snooze persistence)
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/alert-state")
def get_alert_states(request: Request):
    """Get all non-expired alert states (dismissed/snoozed) for the authenticated user."""
    conn = None
    try:
        user_id = request.state.user_id
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        cursor = conn.cursor()
        now = datetime.utcnow().isoformat()
        # Return dismissed (no expiry) and snoozed (not yet expired) for this user
        cursor.execute(
            "SELECT * FROM alert_state WHERE owner_id = ? AND (state = 'dismissed' OR (state = 'snoozed' AND until_ts > ?))",
            (user_id, now)
        )
        return [dict(row) for row in cursor.fetchall()]
    except Exception as e:
        logger.error(f"Error fetching alert states: {str(e)}")
        return []
    finally:
        if conn:
            conn.close()


def _broadcast_alert_state(alert_key: str, state: str, until_ts) -> None:
    """Tell every connected device that an alert was dismissed or snoozed.

    Previously only the dismissing tab's own WebSocket message told others, so
    a tab/device that dismissed while reconnecting left the alarm ringing
    everywhere else. The key is sent as both snoozeKey and triggerKey because
    receivers match an open alert by either.
    """
    from src.backend.routes.health import broadcast_sync_from_thread
    if state == "snoozed":
        until_ms = None
        try:
            if until_ts:
                until_ms = int(datetime.fromisoformat(str(until_ts).replace("Z", "+00:00")).timestamp() * 1000)
        except Exception as e:
            logger.warning(f"Alert snooze broadcast: bad until_ts {until_ts!r}: {e}")
        payload = {"type": "alert_snoozed", "snoozeKey": alert_key, "triggerKey": alert_key, "snoozeUntil": until_ms}
    else:
        payload = {"type": "alert_dismissed", "snoozeKey": alert_key, "triggerKey": alert_key}
    logger.info(f"Alert state broadcast: {payload['type']} key={alert_key}")
    broadcast_sync_from_thread(payload)


@router.post("/api/alert-state")
def set_alert_state(body: dict, request: Request):
    """Set dismiss/snooze state for an alert key, scoped to the authenticated user."""
    conn = None
    try:
        user_id = request.state.user_id
        alert_key = body.get("alert_key")
        state = body.get("state", "dismissed")  # 'dismissed' or 'snoozed'
        until_ts = body.get("until_ts")
        if not alert_key:
            raise HTTPException(status_code=400, detail="alert_key required")
        now = datetime.utcnow().isoformat()
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        # Delete any existing state for this key+user, then insert
        cursor.execute("DELETE FROM alert_state WHERE alert_key = ? AND owner_id = ?", (alert_key, user_id))
        cursor.execute(
            "INSERT INTO alert_state (alert_key, state, until_ts, updated_at, owner_id) VALUES (?,?,?,?,?)",
            (alert_key, state, until_ts, now, user_id)
        )
        conn.commit()
        _broadcast_alert_state(alert_key, state, until_ts)
        # Ephemeral Alarm: a real dismiss removes the alarm itself. Done here so every
        # platform (web, mobile web, app) gets the same result from its dismiss report.
        # keep_alarm: the dismiss only cancels a snooze because the alarm was switched off.
        removed = None
        if state == "dismissed" and not body.get("keep_alarm"):
            try:
                removed = _remove_ephemeral_alarm(conn, alert_key, user_id, request)
            except Exception as e:
                logger.error(f"[Ephemeral] Removing ephemeral alarm for key {alert_key} failed: {str(e)}", exc_info=True)
        return {"alert_key": alert_key, "state": state, "until_ts": until_ts, "ephemeral_removed": removed}
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"Error setting alert state: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


# ── Ephemeral alarms ─────────────────────────────────────────────────────────
# An alarm with "ephemeral": true and no repeat days removes itself once it is
# dismissed. Only the alarm goes: a chit alarm is taken out of the chit's alerts
# (the chit stays), an independent alarm is deleted. Dismiss keys:
#   "ia-{id}"            independent alarm
#   "{chit_id}-{index}"  chit alarm (index into the chit's alerts list)
# Other keys (trigger keys with a date, snooze-refire keys) are ignored.

# Keys handled in the last few minutes. A dismiss is often reported more than once
# (several tabs, web + phone); after a chit alarm is removed the next alarm moves
# into its index, and a repeat report must not remove that one too.
_ephemeral_recent = {}
_EPHEMERAL_REPEAT_WINDOW_S = 600


def _is_ephemeral_alarm(alarm) -> bool:
    if not isinstance(alarm, dict) or not alarm.get("ephemeral"):
        return False
    return not alarm.get("days")


def _ephemeral_seen_recently(key: str) -> bool:
    now = datetime.utcnow().timestamp()
    for k in [k for k, ts in _ephemeral_recent.items() if now - ts > _EPHEMERAL_REPEAT_WINDOW_S]:
        del _ephemeral_recent[k]
    if key in _ephemeral_recent:
        return True
    _ephemeral_recent[key] = now
    return False


def _remove_ephemeral_alarm(conn, alert_key: str, user_id: str, request: Request):
    """Remove the ephemeral alarm behind a dismiss key. Returns a short description, or None."""
    # Trigger keys ("…-14:07-Tue Dec 15 2026") and snooze-refire keys aren't alarm ids
    if " " in alert_key or ":" in alert_key or alert_key.startswith("snooze-refire-"):
        return None
    if alert_key.startswith("ia-"):
        return _remove_ephemeral_independent(conn, alert_key[3:], user_id, request)
    chit_id, sep, idx_str = alert_key.rpartition("-")
    if not sep or not chit_id or not idx_str.isdigit():
        return None
    return _remove_ephemeral_chit_alarm(conn, chit_id, int(idx_str), user_id, request)


def _remove_ephemeral_independent(conn, alert_id: str, user_id: str, request: Request):
    cursor = conn.cursor()
    cursor.execute("SELECT _type, name, data FROM standalone_alerts WHERE id=? AND owner_id=?", (alert_id, user_id))
    row = cursor.fetchone()
    if not row:
        logger.info(f"[Ephemeral] Dismissed independent alert {alert_id}: not found (already removed?)")
        return None
    _type, name, data_str = row
    data = deserialize_json_field(data_str) or {}
    if isinstance(data.get("data"), dict) and "time" not in data:
        data = data["data"]  # legacy nested shape
    if _type != "alarm" or not _is_ephemeral_alarm(data):
        return None
    if _ephemeral_seen_recently("ia-" + alert_id):
        return None
    cursor.execute("DELETE FROM standalone_alerts WHERE id=? AND owner_id=?", (alert_id, user_id))
    try:
        actor = get_actor_from_request(request)
        insert_audit_entry(conn, "independent_alert", alert_id, "deleted", actor,
                           entity_summary=f"Ephemeral alarm removed after dismiss: {name or 'alarm'}")
    except Exception as e:
        logger.error(f"[Ephemeral] Audit logging failed for independent alarm {alert_id}: {str(e)}")
    conn.commit()
    logger.info(f"[Ephemeral] Deleted ephemeral independent alarm {alert_id} ({name or 'no name'}) after dismiss")
    _broadcast_standalone_alerts_changed("deleted", alert_id)
    _broadcast_ephemeral_change({"type": "alerts_changed"})
    return f"independent alarm {alert_id}"


def _remove_ephemeral_chit_alarm(conn, chit_id: str, idx: int, user_id: str, request: Request):
    cursor = conn.cursor()
    cursor.execute(
        "SELECT title, alerts, tags FROM chits WHERE id=? AND owner_id=? AND (deleted = 0 OR deleted IS NULL)",
        (chit_id, user_id))
    row = cursor.fetchone()
    if not row:
        return None
    title, alerts_str, tags_str = row
    alerts = deserialize_json_field(alerts_str) or []
    if not isinstance(alerts, list) or idx >= len(alerts):
        logger.info(f"[Ephemeral] Dismissed {chit_id}-{idx}: no alert at that index ({len(alerts) if isinstance(alerts, list) else 0} alerts)")
        return None
    alarm = alerts[idx]
    if not isinstance(alarm, dict) or alarm.get("_type") != "alarm" or not _is_ephemeral_alarm(alarm):
        return None
    if _ephemeral_seen_recently(f"{chit_id}-{idx}"):
        logger.info(f"[Ephemeral] Dismissed {chit_id}-{idx}: already handled a moment ago, skipping")
        return None
    remaining = alerts[:idx] + alerts[idx + 1:]
    has_alarm = any(isinstance(a, dict) and a.get("_type") == "alarm" for a in remaining)
    tags = deserialize_json_field(tags_str) or []
    if not has_alarm and isinstance(tags, list):
        tags = [t for t in tags if t != "CWOC_System/Alarms"]
    sync_version = get_next_sync_version(cursor)
    cursor.execute(
        "UPDATE chits SET alerts=?, alarm=?, tags=?, sync_version=?, modified_datetime=? WHERE id=?",
        (serialize_json_field(remaining) if remaining else None, 1 if has_alarm else 0,
         serialize_json_field(tags), sync_version, datetime.utcnow().isoformat(), chit_id))
    try:
        actor = get_actor_from_request(request)
        insert_audit_entry(conn, "chit", chit_id, "updated", actor,
                           changes=[{"field": "alerts", "old": alerts_str, "new": serialize_json_field(remaining)}],
                           entity_summary=f"Ephemeral alarm removed after dismiss: {title or 'chit'}")
    except Exception as e:
        logger.error(f"[Ephemeral] Audit logging failed for chit {chit_id}: {str(e)}")
    conn.commit()
    chit_cache.invalidate(user_id)
    logger.info(f"[Ephemeral] Removed ephemeral alarm {idx} ({alarm.get('time')}) from chit {chit_id} \"{title}\" after dismiss; {len(remaining)} alert(s) left")
    _broadcast_ephemeral_change({"type": "chit_updated", "chit_id": chit_id})
    _broadcast_ephemeral_change({"type": "chits_changed", "entity": "chit", "chit_id": chit_id})
    return f"alarm {idx} of chit {chit_id}"


def _broadcast_ephemeral_change(payload: dict) -> None:
    try:
        from src.backend.routes.health import broadcast_sync_from_thread
        broadcast_sync_from_thread(payload)
    except Exception as e:
        logger.error(f"[Ephemeral] Broadcast {payload.get('type')} failed: {str(e)}")


@router.delete("/api/alert-state/cleanup")
def cleanup_alert_states():
    """Remove expired snooze states and old dismissed states (>24h)."""
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        now = datetime.utcnow().isoformat()
        yesterday = (datetime.utcnow() - timedelta(days=1)).isoformat()
        cursor.execute("DELETE FROM alert_state WHERE (state = 'snoozed' AND until_ts < ?) OR (state = 'dismissed' AND updated_at < ?)", (now, yesterday))
        conn.commit()
        return {"cleaned": cursor.rowcount}
    except Exception as e:
        logger.error(f"Error cleaning alert states: {str(e)}")
        return {"cleaned": 0}
    finally:
        if conn:
            conn.close()


# ═══════════════════════════════════════════════════════════════════════════
# Running Timer State (for server-side Ntfy notifications)
# ═══════════════════════════════════════════════════════════════════════════

# In-memory map of active timer tasks: key -> asyncio.Task
# Key format: "chit:<source_id>:<alert_index>" or "independent:<source_id>"
_timer_tasks = {}


def _timer_key(source_type, source_id, alert_index=None):
    """Build a unique key for a timer task."""
    if alert_index is not None:
        return f"{source_type}:{source_id}:{alert_index}"
    return f"{source_type}:{source_id}"


async def _timer_fire_task(key, delay_seconds, user_id, name, source_type, source_id):
    """Async task that waits for the timer to expire, then sends Ntfy notification."""
    import asyncio
    try:
        await asyncio.sleep(delay_seconds)
    except asyncio.CancelledError:
        logger.debug(f"Timer task cancelled: {key}")
        return

    # Timer expired — send notification
    logger.info(f"Timer expired: {key} — sending Ntfy to user {user_id}")
    try:
        from src.backend.routes.ntfy import send_ntfy_notification, build_ntfy_actions, get_user_snooze_minutes
        from src.backend.schedulers import _get_server_base_url
        base = _get_server_base_url()
        if source_type == "chit" and source_id:
            click_url = f"{base}/frontend/html/editor.html?id={source_id}"
        else:
            # Independent alerts — link to the Alarms tab in independent mode
            click_url = f"{base}/?tab=Alarms&view=independent"
        icon_url = f"{base}/static/cwoc-icon-192.png"

        # Build action buttons (Open, Snooze, Dismiss)
        snooze_minutes = get_user_snooze_minutes(user_id)
        actions = build_ntfy_actions(base, chit_id=source_id if source_type == "chit" else None,
                                     source_type=source_type, snooze_minutes=snooze_minutes)

        send_ntfy_notification(
            user_id=user_id,
            title=f"{name or 'Timer'} — Time's up!",
            body="Your timer has finished.",
            click_url=click_url,
            tags="timer_clock",
            priority=5,
            icon_url=icon_url,
            actions=actions,
        )
    except Exception as e:
        logger.warning(f"Ntfy failed for timer {key}: {e}")

    # Also try Web Push
    try:
        from src.backend.schedulers import _send_chit_push
        _send_chit_push(user_id, source_id or "", name or "Timer", "⏱️ Timer done:", "Time's up!")
    except Exception as e:
        logger.debug(f"Web Push failed for timer {key}: {e}")

    # Clean up
    _timer_tasks.pop(key, None)


@router.post("/api/timer-state")
async def register_running_timer(request: Request):
    """Register a running timer — schedules a delayed Ntfy notification.

    When the timer expires, the server sends a push notification immediately
    (no polling delay). If the timer is paused or reset before expiry,
    the scheduled task is cancelled via DELETE /api/timer-state.

    Expects JSON body:
    {
        "source_type": "chit" or "independent",
        "source_id": "<chit_id or alert_id>",
        "alert_index": 0,  (for chit timers — index in the alerts array)
        "end_ts": "2026-05-02T15:30:00Z",  (ISO datetime when timer expires)
        "name": "My Timer"  (optional display name)
    }
    """
    import asyncio

    user_id = request.state.user_id
    try:
        body = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="Invalid JSON body")

    source_type = body.get("source_type")
    source_id = body.get("source_id")
    end_ts = body.get("end_ts")

    if not source_type or not source_id or not end_ts:
        raise HTTPException(status_code=400, detail="Missing required fields: source_type, source_id, end_ts")

    # Parse end_ts and compute delay
    try:
        end_dt = datetime.fromisoformat(end_ts.replace("Z", "+00:00")).replace(tzinfo=None)
    except (ValueError, TypeError):
        raise HTTPException(status_code=400, detail="Invalid end_ts format")

    delay = (end_dt - datetime.utcnow()).total_seconds()
    if delay < 0:
        delay = 0  # Already expired — fire immediately

    key = _timer_key(source_type, source_id, body.get("alert_index"))

    # Cancel any existing task for this timer
    old_task = _timer_tasks.pop(key, None)
    if old_task and not old_task.done():
        old_task.cancel()

    # Schedule the new task
    task = asyncio.create_task(
        _timer_fire_task(key, delay, user_id, body.get("name"), source_type, source_id)
    )
    _timer_tasks[key] = task

    logger.info(f"Timer scheduled: {key} fires in {delay:.1f}s")
    return {"status": "scheduled", "key": key, "delay_seconds": round(delay, 1)}


@router.delete("/api/timer-state")
async def cancel_running_timer(request: Request):
    """Cancel a running timer (paused or reset by the user).

    Cancels the scheduled asyncio task so no notification is sent.

    Expects JSON body:
    {
        "source_type": "chit" or "independent",
        "source_id": "<chit_id or alert_id>",
        "alert_index": 0  (optional, for chit timers)
    }
    """
    user_id = request.state.user_id
    try:
        body = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="Invalid JSON body")

    source_type = body.get("source_type")
    source_id = body.get("source_id")

    if not source_type or not source_id:
        raise HTTPException(status_code=400, detail="Missing required fields: source_type, source_id")

    key = _timer_key(source_type, source_id, body.get("alert_index"))
    task = _timer_tasks.pop(key, None)
    if task and not task.done():
        task.cancel()
        logger.info(f"Timer cancelled: {key}")
        return {"status": "cancelled"}
    return {"status": "not_found"}


@router.post("/api/timer-state-cancel")
async def cancel_running_timer_beacon(request: Request):
    """Cancel a running timer via POST (for sendBeacon on page unload).

    Same as DELETE /api/timer-state but accepts POST since sendBeacon
    can only send POST requests.
    """
    user_id = request.state.user_id
    try:
        body = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="Invalid JSON body")

    source_type = body.get("source_type")
    source_id = body.get("source_id")

    if not source_type or not source_id:
        return {"status": "missing_fields"}

    key = _timer_key(source_type, source_id, body.get("alert_index"))
    task = _timer_tasks.pop(key, None)
    if task and not task.done():
        task.cancel()
        logger.info(f"Timer cancelled (beacon): {key}")
        return {"status": "cancelled"}
    return {"status": "not_found"}


# ═══════════════════════════════════════════════════════════════════════════
# Sort Orders (per-view manual chit ordering, persisted across devices)
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/sort-orders")
def get_sort_orders(request: Request):
    """Get all manual sort orders for the authenticated user."""
    conn = None
    try:
        user_id = request.state.user_id
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        cursor = conn.cursor()
        cursor.execute(
            "SELECT view_tab, order_data, modified_datetime FROM sort_orders WHERE owner_id = ?",
            (user_id,)
        )
        rows = cursor.fetchall()
        result = {}
        for row in rows:
            result[row["view_tab"]] = deserialize_json_field(row["order_data"])
        return result
    except Exception as e:
        logger.error(f"Error fetching sort orders: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


@router.put("/api/sort-orders/{view_tab}")
def save_sort_order(view_tab: str, body: dict, request: Request):
    """Save the manual sort order for a specific view tab."""
    conn = None
    try:
        user_id = request.state.user_id
        ids = body.get("ids", [])
        now = datetime.utcnow().isoformat() + "Z"
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        cursor.execute(
            """INSERT INTO sort_orders (owner_id, view_tab, order_data, modified_datetime)
               VALUES (?, ?, ?, ?)
               ON CONFLICT(owner_id, view_tab) DO UPDATE SET
                 order_data = excluded.order_data,
                 modified_datetime = excluded.modified_datetime""",
            (user_id, view_tab, serialize_json_field(ids), now)
        )
        conn.commit()
        return {"status": "ok", "view_tab": view_tab, "count": len(ids)}
    except Exception as e:
        logger.error(f"Error saving sort order: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


@router.delete("/api/sort-orders")
def delete_all_sort_orders(request: Request):
    """Delete all manual sort orders and sort preferences for the authenticated user."""
    conn = None
    try:
        user_id = request.state.user_id
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        cursor.execute("DELETE FROM sort_orders WHERE owner_id = ?", (user_id,))
        cursor.execute("DELETE FROM sort_preferences WHERE owner_id = ?", (user_id,))
        conn.commit()
        return {"status": "ok", "message": "All sort orders and preferences reset"}
    except Exception as e:
        logger.error(f"Error deleting sort orders: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


# ═══════════════════════════════════════════════════════════════════════════
# Sort Preferences (per-view sort field + direction, persisted across devices)
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/sort-preferences")
def get_sort_preferences(request: Request):
    """Get all sort preferences (field + direction) for the authenticated user."""
    conn = None
    try:
        user_id = request.state.user_id
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        cursor = conn.cursor()
        cursor.execute(
            "SELECT view_tab, sort_field, sort_dir FROM sort_preferences WHERE owner_id = ?",
            (user_id,)
        )
        rows = cursor.fetchall()
        result = {}
        for row in rows:
            result[row["view_tab"]] = {"field": row["sort_field"], "dir": row["sort_dir"]}
        return result
    except Exception as e:
        logger.error(f"Error fetching sort preferences: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()


@router.put("/api/sort-preferences/{view_tab}")
def save_sort_preference(view_tab: str, body: dict, request: Request):
    """Save the sort preference (field + direction) for a specific view tab."""
    conn = None
    try:
        user_id = request.state.user_id
        sort_field = body.get("field", "")
        sort_dir = body.get("dir", "asc")
        now = datetime.utcnow().isoformat() + "Z"
        conn = sqlite3.connect(DB_PATH)
        cursor = conn.cursor()
        if not sort_field:
            # Empty field means "no sort" — delete the preference
            cursor.execute(
                "DELETE FROM sort_preferences WHERE owner_id = ? AND view_tab = ?",
                (user_id, view_tab)
            )
        else:
            cursor.execute(
                """INSERT INTO sort_preferences (owner_id, view_tab, sort_field, sort_dir, modified_datetime)
                   VALUES (?, ?, ?, ?, ?)
                   ON CONFLICT(owner_id, view_tab) DO UPDATE SET
                     sort_field = excluded.sort_field,
                     sort_dir = excluded.sort_dir,
                     modified_datetime = excluded.modified_datetime""",
                (user_id, view_tab, sort_field, sort_dir, now)
            )
        conn.commit()
        return {"status": "ok", "view_tab": view_tab, "field": sort_field, "dir": sort_dir}
    except Exception as e:
        logger.error(f"Error saving sort preference: {str(e)}")
        raise HTTPException(status_code=500, detail=str(e))
    finally:
        if conn:
            conn.close()
