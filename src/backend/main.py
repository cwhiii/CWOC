# ═══════════════════════════════════════════════════════════════════════════
# CWOC Backend — Entry Point
#
# This is the FastAPI application entry point. All route handlers, models,
# database helpers, and migrations have been extracted into focused modules:
#
#   src/backend/models.py       — Pydantic models
#   src/backend/db.py           — DB path, helpers, shared state
#   src/backend/migrations.py   — All migrate_* functions
#   src/backend/serializers.py  — vCard & CSV serializers
#   src/backend/weather.py      — Weather update service
#   src/backend/routes/chits.py — Chit CRUD + export/import
#   src/backend/routes/trash.py — Trash list, restore, purge
#   src/backend/routes/settings.py — Settings, standalone alerts, alert state
#   src/backend/routes/contacts.py — Contact CRUD, image, import/export
#   src/backend/routes/audit.py — Audit log + shared helpers
#   src/backend/routes/health.py — Health, version, sync, geocode, pages
#   src/backend/routes/auth.py  — Authentication, sessions, profile
#   src/backend/routes/users.py — Admin-only user management
#   src/backend/routes/network_access.py — Network access provider config
#   src/backend/routes/push.py — Web Push notification endpoints
#   src/backend/routes/ntfy.py — Ntfy push notification sender & endpoints
#   src/backend/routes/bundles.py — Email bundle CRUD & rule associations
#   src/backend/routes/custom_objects.py — Custom Objects registry CRUD & zone assignments
#   src/backend/routes/custom_zones.py — Custom Zones CRUD (user-defined zone collections)
#   src/backend/routes/devices.py — Device token auth & management
#   src/backend/routes/backup.py — Restic backup configuration, scheduling & operations
#   src/backend/middleware.py   — Auth middleware (session validation)
#
# PWA files served directly from src/pwa/:
#   GET /sw.js          — Service worker (Content-Type: application/javascript)
#   GET /manifest.json  — Web app manifest (Content-Type: application/json)
#   /pwa/*              — Static mount for pwa-register.js, offline.html, etc.
#   /static/cwoc-icon-* — PWA icons served from src/pwa/ via explicit routes
#   src/backend/middleware.py   — Auth middleware (session validation)
# ═══════════════════════════════════════════════════════════════════════════

import asyncio
import logging
import os

from fastapi import FastAPI
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.requests import Request as StarletteRequest

# ── Setup logging ─────────────────────────────────────────────────────────
logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

# ── FastAPI app ───────────────────────────────────────────────────────────
app = FastAPI()


# ── No-cache middleware for frontend/static/data files ────────────────────
class NoCacheStaticMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: StarletteRequest, call_next):
        response = await call_next(request)
        path = request.url.path
        if path.startswith("/frontend/") or path.startswith("/static/") or path.startswith("/data/"):
            response.headers["Cache-Control"] = "no-cache, no-store, must-revalidate"
            response.headers["Pragma"] = "no-cache"
            response.headers["Expires"] = "0"
        return response

app.add_middleware(NoCacheStaticMiddleware)

# ── Strip WWW-Authenticate header from ALL responses ──────────────────────
# Starlette/FastAPI can inject WWW-Authenticate: Bearer on 401 responses,
# which triggers the browser's built-in username/password popup. This
# middleware runs outermost and strips that header from every response as a
# safety net (the exception handler below also tries, but BaseHTTPMiddleware
# can bypass exception handlers in some code paths).
class StripWWWAuthenticateMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: StarletteRequest, call_next):
        response = await call_next(request)
        if response.status_code == 401:
            # MutableHeaders supports del; use try/except for safety
            try:
                del response.headers["www-authenticate"]
            except KeyError:
                pass
        return response

app.add_middleware(StripWWWAuthenticateMiddleware)

# ── Auth middleware — validates session cookie, injects user identity ─────
from src.backend.middleware import AuthMiddleware
app.add_middleware(AuthMiddleware)


# ── Custom HTTPException handler to suppress WWW-Authenticate header ──────
# FastAPI/Starlette automatically adds WWW-Authenticate: Bearer to 401 responses,
# which triggers the browser's built-in authentication popup. This handler removes
# that header to prevent the popup while still returning 401 for API clients.

from fastapi import HTTPException
from fastapi.responses import JSONResponse
from fastapi.encoders import jsonable_encoder

@app.exception_handler(HTTPException)
async def http_exception_handler(request: StarletteRequest, exc: HTTPException):
    """Handle HTTPException and suppress WWW-Authenticate header for 401 responses."""
    response = JSONResponse(
        status_code=exc.status_code,
        content={"detail": exc.detail},
    )
    # Remove WWW-Authenticate header if present (prevents browser auth popup)
    if "www-authenticate" in response.headers:
        del response.headers["www-authenticate"]
    return response



from fastapi.exceptions import RequestValidationError
@app.exception_handler(RequestValidationError)
async def validation_exception_handler(request: StarletteRequest, exc: RequestValidationError):
    """Log which field failed validation (422) so the server log shows the cause."""
    errors = exc.errors()
    logger.error(
        f"[422] {request.method} {request.url.path} validation failed: "
        + "; ".join(f"{'.'.join(str(x) for x in e.get('loc', []))}: {e.get('msg')} (input={str(e.get('input', ''))[:80]!r})" for e in errors)
    )
    return JSONResponse(status_code=422, content={"detail": jsonable_encoder(errors)})
# ═══════════════════════════════════════════════════════════════════════════
# Database Initialization & Migrations
# (executed at import time, same order as the original monolith)
# ═══════════════════════════════════════════════════════════════════════════

from src.backend.db import init_db, seed_version_info, DB_PATH, get_db_connection
from src.backend.migrations import (
    migrate_labels_to_tags,
    migrate_add_all_day,
    migrate_add_alerts,
    migrate_add_calendar_snap,
    migrate_add_recurrence_fields,
    migrate_add_work_hours,
    migrate_add_saved_locations,
    init_contacts_table,
    migrate_contacts_add_new_fields,
    migrate_add_progress_and_estimate,
    migrate_add_username,
    migrate_add_weather_data,
    migrate_add_audit_log,
    migrate_add_audit_settings,
    migrate_add_log_limits,
    migrate_add_default_notifications,
    migrate_add_standalone_alerts,
    migrate_add_alert_state,
    migrate_contact_images_to_data,
    migrate_add_habits_fields,
    migrate_add_border_color_settings,
    migrate_add_multi_user,
    migrate_add_user_profile_image,
    migrate_add_alerts_owner_id,
    migrate_add_login_message,
    migrate_add_instance_name,
    migrate_add_sharing,
    migrate_add_kiosk_users,
    migrate_add_hide_declined,
    migrate_add_network_access,
    migrate_add_notifications,
    migrate_add_user_profile_fields,
    migrate_habits_overhaul,
    migrate_habits_phase2,
    migrate_add_push_subscriptions,
    migrate_add_vapid_keys,
    migrate_add_running_timers,
    migrate_add_map_settings,
    migrate_add_contact_dates,
    migrate_add_email_fields,
    migrate_add_attachments,
    migrate_add_email_body_html,
    migrate_add_fts5,
    migrate_add_contact_vault,
    migrate_add_contact_soft_delete,
    migrate_create_rules_tables,
    migrate_add_email_accounts,
    migrate_add_availability,
    migrate_create_ha_config,
    migrate_add_checklist_autosave,
    migrate_add_view_order,
    migrate_add_recent_tags,
    migrate_add_paginate_email,
    migrate_fix_double_encoded_attachments,
    migrate_create_bundles_tables,
    migrate_add_nest_thread_id,
    migrate_cleanup_audit_junk_fields,
    migrate_add_show_map_thumbnails,
    migrate_add_snoozed_until,
    migrate_add_session_lifetime,
    migrate_add_notification_delivery_target,
    migrate_add_notification_snoozed_until,
    migrate_add_point_in_time,
    migrate_email_start_to_point_in_time,
    migrate_add_prerequisites,
    migrate_add_autosave_settings,
    migrate_add_auto_complete_checklist,
    migrate_create_custom_objects_tables,
    migrate_custom_objects_remove_category,
    seed_custom_objects,
    migrate_indicators_zone_init,
    migrate_health_data_to_uuids,
    migrate_create_sort_orders_table,
    migrate_create_sort_preferences_table,
    migrate_add_private_pgp_key,
    migrate_create_custom_zones_table,
    migrate_bundles_omni_view,
    migrate_omni_view_settings,
    migrate_omni_email_count,
    migrate_omni_normalize_colors,
    migrate_add_smart_actions_config,
    migrate_auto_complete_default_on,
    migrate_add_habit_mode_to_rules,
    migrate_add_custom_view_filters,
    migrate_add_email_privacy_and_send_later,
    migrate_add_habit_trigger_config,
    migrate_add_timezone_column,
    migrate_add_default_view,
    migrate_add_android_settings_parity,
    migrate_add_sync_version,
    migrate_fix_everything_else_typo,
    migrate_dedup_auto_bundles,
    migrate_unify_users_contacts,
    migrate_add_email_thread_id,
    migrate_add_email_esc_quick_exit,
    migrate_cleanup_email_notifications,
    migrate_backup_config,
    migrate_tags_to_id_system,
    migrate_seed_extended_colors,
    migrate_add_badges_table,
    migrate_purge_false_positive_badges,
    migrate_add_badge_event_date,
    migrate_unarchive_badges,
    migrate_add_location_vault_toggle,
    migrate_reset_omni_layout_new_default,
    migrate_add_multiple_locations,
    migrate_add_settings_modified_datetime,
    migrate_add_sync_version_triggers,
    migrate_repair_sync_state,
    migrate_fix_sent_email_draft_tags,
    migrate_add_sound_library,
    migrate_standardize_quick_reminder_alerts,
    migrate_resync_chits_with_attachments,
    migrate_resync_chits_with_attachments_v2,
    migrate_materialize_parent_tags,
    run_once,
)

# Initialize database and run all migrations (same order as before)
# Startup migrations. One-off migrations are wrapped in run_once(): the
# schema_migrations table records each completion so it never runs again
# (a fresh install still runs them all, in this order). Bare calls run on
# every boot on purpose:
#   init_db / init_contacts_table — base tables (CREATE IF NOT EXISTS)
#   migrate_tags_to_id_system     — importers still write tag names; this converts them
#   migrate_add_sync_version_triggers, migrate_repair_sync_state — sync counter guards
init_db()
run_once(migrate_labels_to_tags)
run_once(migrate_add_all_day)
run_once(migrate_add_alerts)
run_once(migrate_add_calendar_snap)
run_once(migrate_add_recurrence_fields)
run_once(migrate_add_work_hours)
run_once(migrate_add_saved_locations)
init_contacts_table()
run_once(migrate_contacts_add_new_fields)
run_once(migrate_add_progress_and_estimate)
run_once(migrate_add_username)
run_once(migrate_add_weather_data)
run_once(migrate_add_audit_log)
run_once(migrate_add_audit_settings)
run_once(migrate_add_log_limits)
run_once(migrate_add_default_notifications)
run_once(migrate_add_standalone_alerts)
run_once(migrate_add_alert_state)
run_once(migrate_contact_images_to_data)
run_once(migrate_add_habits_fields)
run_once(migrate_add_border_color_settings)
run_once(migrate_add_multi_user)
run_once(migrate_add_user_profile_image)
run_once(migrate_add_alerts_owner_id)
run_once(migrate_add_login_message)
run_once(migrate_add_instance_name)
run_once(migrate_add_sharing)
run_once(migrate_add_kiosk_users)
run_once(migrate_add_hide_declined)
run_once(migrate_add_network_access)
run_once(migrate_add_notifications)
run_once(migrate_add_user_profile_fields)
run_once(migrate_habits_overhaul)
run_once(migrate_habits_phase2)
run_once(migrate_add_push_subscriptions)
run_once(migrate_add_vapid_keys)
run_once(migrate_add_running_timers)
run_once(migrate_add_map_settings)
run_once(migrate_add_contact_dates)
run_once(migrate_add_email_fields)
run_once(migrate_add_attachments)
run_once(migrate_add_email_body_html)
run_once(migrate_add_fts5)
run_once(migrate_add_contact_vault)
run_once(migrate_add_contact_soft_delete)
run_once(migrate_create_rules_tables)
run_once(migrate_add_email_accounts)
run_once(migrate_add_availability)
run_once(migrate_create_ha_config)
run_once(migrate_add_checklist_autosave)
run_once(migrate_add_view_order)
run_once(migrate_add_recent_tags)
run_once(migrate_add_paginate_email)
run_once(migrate_fix_double_encoded_attachments)
run_once(migrate_create_bundles_tables)
run_once(migrate_add_nest_thread_id)
run_once(migrate_cleanup_audit_junk_fields)
run_once(migrate_add_show_map_thumbnails)
run_once(migrate_add_snoozed_until)
run_once(migrate_add_session_lifetime)
run_once(migrate_add_notification_delivery_target)
run_once(migrate_add_notification_snoozed_until)
run_once(migrate_add_point_in_time)
run_once(migrate_email_start_to_point_in_time)
run_once(migrate_add_prerequisites)
run_once(migrate_add_autosave_settings)
run_once(migrate_add_auto_complete_checklist)
run_once(migrate_create_custom_objects_tables)
run_once(migrate_custom_objects_remove_category)
run_once(migrate_create_sort_orders_table)
run_once(migrate_create_sort_preferences_table)
run_once(migrate_add_private_pgp_key)
run_once(migrate_create_custom_zones_table)
run_once(migrate_bundles_omni_view)
run_once(migrate_omni_view_settings)
run_once(migrate_omni_email_count)
run_once(migrate_omni_normalize_colors)
run_once(migrate_add_smart_actions_config)
run_once(migrate_auto_complete_default_on)
run_once(migrate_add_habit_mode_to_rules)
run_once(migrate_add_custom_view_filters)
run_once(migrate_add_email_privacy_and_send_later)
run_once(migrate_add_habit_trigger_config)
run_once(migrate_add_timezone_column)
run_once(migrate_add_default_view)
run_once(migrate_add_android_settings_parity)
run_once(migrate_add_sync_version)
run_once(migrate_fix_everything_else_typo)
run_once(migrate_dedup_auto_bundles)
run_once(migrate_unify_users_contacts)
run_once(migrate_add_email_thread_id)
run_once(migrate_add_email_esc_quick_exit)
run_once(migrate_cleanup_email_notifications)
run_once(migrate_backup_config)
migrate_tags_to_id_system()
run_once(migrate_seed_extended_colors)
run_once(migrate_add_badges_table)
run_once(migrate_add_badge_event_date)
run_once(migrate_purge_false_positive_badges)
run_once(migrate_purge_false_positive_badges, name="migrate_purge_false_positive_badges_v2")
run_once(migrate_purge_false_positive_badges, name="migrate_purge_false_positive_badges_v3")  # after billing-email exclusion
run_once(migrate_purge_false_positive_badges, name="migrate_purge_false_positive_badges_v4")  # backfill event_date
run_once(migrate_unarchive_badges)  # finished badges show in Complete instead of being hidden
run_once(migrate_add_location_vault_toggle)
run_once(migrate_reset_omni_layout_new_default)
run_once(migrate_add_multiple_locations)
run_once(migrate_add_settings_modified_datetime)
migrate_add_sync_version_triggers()
migrate_repair_sync_state()  # keep last: guards the sync version counter after all migrations
seed_version_info()

# Seed standard custom objects for all active users (if not already seeded)
try:
    import sqlite3 as _sqlite3_seed
    _seed_conn = _sqlite3_seed.connect(DB_PATH)
    _seed_cur = _seed_conn.cursor()
    _seed_cur.execute("SELECT id FROM contacts WHERE username IS NOT NULL AND is_active = 1")
    _user_rows = _seed_cur.fetchall()
    _seed_conn.close()
    for _user_row in _user_rows:
        seed_custom_objects(_user_row[0])
        migrate_indicators_zone_init(_user_row[0])
        run_once(lambda _uid=_user_row[0]: migrate_health_data_to_uuids(_uid),
                 name=f"migrate_health_data_to_uuids:{_user_row[0]}")
except Exception as _se:
    logger.warning(f"Custom objects seed failed: {_se}")

# One-time cleanup: fix sent emails that still have CWOC_System/Email/Drafts tag
run_once(migrate_fix_sent_email_draft_tags)
run_once(migrate_add_sound_library)
run_once(migrate_standardize_quick_reminder_alerts)
run_once(migrate_resync_chits_with_attachments)
run_once(migrate_resync_chits_with_attachments_v2)
run_once(migrate_materialize_parent_tags)


# ═══════════════════════════════════════════════════════════════════════════
# Register Route Modules
# ═══════════════════════════════════════════════════════════════════════════

from src.backend.routes.auth import auth_router
from src.backend.routes.users import users_router
from src.backend.routes.chits import router as chits_router
from src.backend.routes.chits_search import router as chits_search_router
from src.backend.routes.chits_import import router as chits_import_router
from src.backend.routes.trash import router as trash_router
from src.backend.routes.settings import router as settings_router
from src.backend.routes.tags import router as tags_router
from src.backend.routes.contacts import router as contacts_router
from src.backend.routes.audit import router as audit_router
from src.backend.routes.health import router as health_router
from src.backend.routes.sharing import sharing_router
from src.backend.routes.notifications import notifications_router
from src.backend.routes.network_access import router as network_access_router
from src.backend.routes.push import push_router
from src.backend.routes.ntfy import ntfy_router
from src.backend.routes.ics_import import router as ics_import_router
from src.backend.routes.tasks_import import router as tasks_import_router
from src.backend.routes.keep_import import router as keep_import_router
from src.backend.routes.email import email_router
from src.backend.routes.attachments import attachments_router
from src.backend.routes.rules import router as rules_router
from src.backend.routes.ha import ha_router
from src.backend.routes.admin import admin_router
from src.backend.routes.bundles import bundles_router
from src.backend.routes.custom_objects import router as custom_objects_router
from src.backend.routes.custom_zones import router as custom_zones_router
from src.backend.routes.devices import devices_router
from src.backend.routes.sync import sync_router
from src.backend.routes.docs import router as docs_router
from src.backend.routes.client_log import router as client_log_router
from src.backend.routes.backup import router as backup_router, start_backup_scheduler
from src.backend.routes.badges import router as badges_router
from src.backend.routes.sounds import router as sounds_router

app.include_router(auth_router)
app.include_router(users_router)
app.include_router(chits_router)
app.include_router(chits_search_router)
app.include_router(chits_import_router)
app.include_router(trash_router)
app.include_router(sharing_router)
app.include_router(notifications_router)
app.include_router(settings_router)
app.include_router(tags_router)
app.include_router(contacts_router)
app.include_router(audit_router)
app.include_router(health_router)
app.include_router(ntfy_router)
app.include_router(network_access_router)
app.include_router(push_router)
app.include_router(ics_import_router)
app.include_router(tasks_import_router)
app.include_router(keep_import_router)
app.include_router(email_router)
app.include_router(attachments_router)
app.include_router(rules_router)
app.include_router(ha_router)
app.include_router(admin_router)
app.include_router(bundles_router)
app.include_router(custom_objects_router)
app.include_router(custom_zones_router)
app.include_router(devices_router)
app.include_router(sync_router)
app.include_router(docs_router)
app.include_router(client_log_router)
app.include_router(backup_router)
app.include_router(badges_router)
app.include_router(sounds_router)

# ── Bundle reclassification is triggered by rule changes, not on startup ──
# Triggers: rule update (PUT), rule association (POST), bundle delete (DELETE)
# New emails are classified individually during email sync.


# ═══════════════════════════════════════════════════════════════════════════
# PWA File Serving
# ═══════════════════════════════════════════════════════════════════════════

# Resolve the PWA directory path (works both locally and in /app/ container)
_PWA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), "src", "pwa")


@app.get("/sw.js", include_in_schema=False)
async def serve_service_worker():
    """Serve the service worker at root scope with correct headers."""
    return FileResponse(
        os.path.join(_PWA_DIR, "sw.js"),
        media_type="application/javascript",
        headers={"Service-Worker-Allowed": "/"},
    )


@app.get("/manifest.json", include_in_schema=False)
async def serve_manifest():
    """Serve the web app manifest with correct content type."""
    return FileResponse(
        os.path.join(_PWA_DIR, "manifest.json"),
        media_type="application/json",
    )


@app.get("/static/cwoc-icon-192.png", include_in_schema=False)
async def serve_icon_192():
    """Serve 192x192 PWA icon (referenced by manifest and apple-touch-icon)."""
    return FileResponse(
        os.path.join(_PWA_DIR, "cwoc-icon-192.png"),
        media_type="image/png",
    )


@app.get("/static/cwoc-icon-512.png", include_in_schema=False)
async def serve_icon_512():
    """Serve 512x512 PWA icon (referenced by manifest)."""
    return FileResponse(
        os.path.join(_PWA_DIR, "cwoc-icon-512.png"),
        media_type="image/png",
    )


# ═══════════════════════════════════════════════════════════════════════════
# Static File Serving
# ═══════════════════════════════════════════════════════════════════════════

# Serve frontend files from organized subdirectories under src/frontend/
app.mount("/frontend/html", StaticFiles(directory="/app/src/frontend/html"), name="frontend_html")
app.mount("/frontend/js", StaticFiles(directory="/app/src/frontend/js"), name="frontend_js")
app.mount("/frontend/css", StaticFiles(directory="/app/src/frontend/css"), name="frontend_css")

# Serve all files from /static/ (e.g., images, audio)
app.mount("/static", StaticFiles(directory="/app/src/static"), name="static")

# Serve contact profile pictures from data/contacts/
app.mount("/data/contacts", StaticFiles(directory="/app/data/contacts"), name="data_contacts")

# Serve user profile pictures from data/users/
app.mount("/data/users", StaticFiles(directory="/app/data/users"), name="data_users")

# Serve attachment files from data/attachments/
try:
    os.makedirs("/app/data/attachments", exist_ok=True)
    app.mount("/data/attachments", StaticFiles(directory="/app/data/attachments"), name="data_attachments")
except Exception:
    pass  # Directory may not exist in dev environment

# Serve PWA files (pwa-register.js, offline.html, etc.) from src/pwa/
app.mount("/pwa", StaticFiles(directory="/app/src/pwa"), name="pwa")


# ═══════════════════════════════════════════════════════════════════════════
# Startup Events
# ═══════════════════════════════════════════════════════════════════════════

from src.backend.schedulers import start_weather_schedulers, start_rules_scheduler
from src.backend.ha_bridge import start_ha_polling_scheduler

@app.on_event("startup")
async def on_startup():
    await start_weather_schedulers()
    await start_rules_scheduler()
    await start_ha_polling_scheduler()
    await start_backup_scheduler()
    # Warm the chit cache in the background so the first page load is instant
    asyncio.get_event_loop().run_in_executor(None, _warm_chit_cache)


def _warm_chit_cache():
    """Pre-build the /api/chits cache for all users at startup."""
    import json as _json
    from src.backend.db import DB_PATH, chit_cache, get_db_connection
    try:
        conn = get_db_connection()
        cursor = conn.cursor()
        # Get all distinct owner_ids that have non-deleted chits
        cursor.execute("SELECT DISTINCT owner_id FROM chits WHERE (deleted = 0 OR deleted IS NULL) AND owner_id IS NOT NULL")
        owner_ids = [row[0] for row in cursor.fetchall()]
        conn.close()
        for user_id in owner_ids:
            from src.backend.routes.chits import _build_chit_list_for_user
            chits = _build_chit_list_for_user(user_id)
            json_bytes = _json.dumps(chits, default=str).encode("utf-8")
            chit_cache.set_json(user_id, json_bytes)
        logger.info(f"[Startup] Chit cache warmed for {len(owner_ids)} user(s)")
    except Exception as e:
        logger.warning(f"[Startup] Chit cache warm-up failed (non-fatal): {e}")
