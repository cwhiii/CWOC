"""Health, version, sync, geocode, and page-serving routes for the CWOC backend.

Provides health check, instance ID, version info, health data aggregation,
update log/run, geocode proxy, WebSocket sync hub, HTTP polling sync,
and root/editor page serving.
"""

import asyncio
import json
import logging
import os
import re
import sqlite3
import time
import urllib.request
import urllib.parse
from datetime import datetime
from typing import Optional

from fastapi import APIRouter, HTTPException, Query, Request, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, RedirectResponse, StreamingResponse

from src.backend.db import (
    DB_PATH, _update_lock, deserialize_json_field,
    get_or_create_instance_id, get_version_info, update_version_info,
    is_tag_id,
)
from src.backend.routes.audit import insert_audit_entry, get_current_actor
from src.backend.sharing import _deserialize_chit_fields


logger = logging.getLogger(__name__)
router = APIRouter()


# ═══════════════════════════════════════════════════════════════════════════
# Geocode Proxy
# ═══════════════════════════════════════════════════════════════════════════

_geocode_cache = {}       # key (lowercase query) → {"lat": float, "lon": float, "country_code": str|None, "ts": float}
_geocode_last_req = 0.0   # timestamp of last Nominatim request (rate-limit to 1/sec)
_geocode_lock = asyncio.Lock()


def _sync_geocode_fetch(url):
    """Blocking fetch — runs in thread pool to avoid blocking the event loop."""
    req = urllib.request.Request(url, headers={"User-Agent": "CWOC-Weather/1.0"})
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read().decode())


@router.get("/api/geocode")
async def geocode_proxy(q: str = Query(..., min_length=1)):
    global _geocode_last_req
    key = q.lower().strip()
    # Return cached result if < 24 hours old
    if key in _geocode_cache and (time.time() - _geocode_cache[key]["ts"]) < 86400:
        cached = _geocode_cache[key]
        result = {"lat": cached["lat"], "lon": cached["lon"]}
        if cached.get("country_code"):
            result["country_code"] = cached["country_code"]
        return {"results": [result]}

    async with _geocode_lock:
        # Re-check cache (another request may have populated it while we waited)
        if key in _geocode_cache and (time.time() - _geocode_cache[key]["ts"]) < 86400:
            cached = _geocode_cache[key]
            result = {"lat": cached["lat"], "lon": cached["lon"]}
            if cached.get("country_code"):
                result["country_code"] = cached["country_code"]
            return {"results": [result]}

        # Rate-limit: wait if less than 1.1 seconds since last request
        elapsed = time.time() - _geocode_last_req
        if elapsed < 1.1:
            await asyncio.sleep(1.1 - elapsed)

        url = "https://nominatim.openstreetmap.org/search?format=json&limit=3&addressdetails=1&q=" + urllib.parse.quote(q)
        try:
            _geocode_last_req = time.time()
            loop = asyncio.get_event_loop()
            data = await loop.run_in_executor(None, _sync_geocode_fetch, url)
            if data and len(data) > 0:
                lat = float(data[0]["lat"])
                lon = float(data[0]["lon"])
                country_code = None
                if "address" in data[0] and "country_code" in data[0]["address"]:
                    country_code = data[0]["address"]["country_code"].upper()
                _geocode_cache[key] = {"lat": lat, "lon": lon, "country_code": country_code, "ts": time.time()}
                result = {"lat": lat, "lon": lon}
                if country_code:
                    result["country_code"] = country_code
                return {"results": [result]}
            return {"results": []}
        except Exception as e:
            logger.error(f"Geocode proxy error: {e}")
            raise HTTPException(status_code=502, detail="Geocoding service unavailable")


# ═══════════════════════════════════════════════════════════════════════════
# Weather Forecasts (for mobile app — requirement 8.4)
# ═══════════════════════════════════════════════════════════════════════════


def _geocode_query_variants(address):
    """Progressive fallback queries, mirroring _geocodeAddress() in shared-geocoding.js:
    full address, no zip, periods->commas, comma-split tails, then city/state(+zip)."""
    queries = [address]
    no_zip = re.sub(r"\s*\d{5}(-\d{4})?\s*$", "", address).strip()
    if no_zip and no_zip != address:
        queries.append(no_zip)
    normalized = re.sub(r"\.\s+", ", ", address)
    if normalized != address:
        queries.append(normalized)
    parts = normalized.split(",")
    if len(parts) >= 2:
        queries.append(",".join(parts[1:]).strip())
    if len(parts) >= 3:
        queries.append(",".join(parts[-2:]).strip())
    state_match = re.search(r"([A-Za-z\s]+),?\s+([A-Z]{2})\s*(\d{5})?", address)
    if state_match:
        city_state = state_match.group(1).strip() + ", " + state_match.group(2)
        if state_match.group(3):
            queries.append(city_state + " " + state_match.group(3))
        queries.append(city_state)
    seen = set()
    unique = []
    for query in queries:
        key = query.lower().strip()
        if not key or key in seen:
            continue
        seen.add(key)
        unique.append(query)
    return unique


async def _geocode_one_query(query):
    """Geocode one query via the shared cache + rate-limited Nominatim. Returns (lat, lon) or None."""
    global _geocode_last_req
    key = query.lower().strip()
    cached = _geocode_cache.get(key)
    if cached and (time.time() - cached["ts"]) < 86400:
        return cached["lat"], cached["lon"]
    async with _geocode_lock:
        cached = _geocode_cache.get(key)
        if cached and (time.time() - cached["ts"]) < 86400:
            return cached["lat"], cached["lon"]
        elapsed = time.time() - _geocode_last_req
        if elapsed < 1.1:
            await asyncio.sleep(1.1 - elapsed)
        url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" + urllib.parse.quote(query)
        try:
            _geocode_last_req = time.time()
            loop = asyncio.get_event_loop()
            data = await loop.run_in_executor(None, _sync_geocode_fetch, url)
        except Exception as e:
            logger.error(f"Geocode error for '{query}': {e}")
            return None
        if not data:
            return None
        lat = float(data[0]["lat"])
        lon = float(data[0]["lon"])
        _geocode_cache[key] = {"lat": lat, "lon": lon, "country_code": None, "ts": time.time()}
        return lat, lon


async def _geocode_with_fallback(address):
    """Try each fallback query for an address until one geocodes. Returns (lat, lon) or None."""
    for query in _geocode_query_variants(address):
        coords = await _geocode_one_query(query)
        if coords:
            logger.info(f"Geocode '{address}' resolved via query '{query}'")
            return coords
    return None


def _sync_weather_fetch_for_forecasts(url):
    """Blocking fetch for weather API — runs in thread pool."""
    req = urllib.request.Request(url, headers={"User-Agent": "CWOC-Weather/1.0"})
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode())


@router.get("/api/weather/forecasts")
async def get_weather_forecasts(request: Request):
    """Return 16-day weather forecasts for all saved locations.

    Reads saved_locations from the user's settings, geocodes each location,
    fetches 16-day daily forecasts from Open-Meteo, and returns the combined data.

    Response format:
    {
        "locations": [
            {
                "label": "Home",
                "address": "123 Main St, City",
                "daily": {
                    "time": ["2025-01-01", ...],
                    "temperature_2m_max": [5.2, ...],
                    "temperature_2m_min": [-1.3, ...],
                    "precipitation_sum": [0.0, ...],
                    "weathercode": [3, ...],
                    "wind_speed_10m_max": [12.5, ...]
                }
            },
            ...
        ]
    }
    """
    global _geocode_last_req

    user_id = getattr(request.state, "user_id", None)
    if not user_id:
        raise HTTPException(status_code=401, detail="Authentication required")

    # Load saved locations from settings
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        row = conn.execute(
            "SELECT saved_locations FROM settings WHERE user_id = ?", (user_id,)
        ).fetchone()
    finally:
        if conn:
            conn.close()

    if not row or not row["saved_locations"]:
        return {"locations": []}

    saved_locations = deserialize_json_field(row["saved_locations"])
    if not isinstance(saved_locations, list) or len(saved_locations) == 0:
        return {"locations": []}

    # Fetch forecasts for each location
    results = []
    for loc in saved_locations:
        if not isinstance(loc, dict):
            continue
        label = loc.get("label", "")
        address = loc.get("address", "") or label
        if not address:
            continue

        # Geocode the location (use lat/lon if already stored)
        lat = loc.get("lat")
        lon = loc.get("lon")
        if lat is None or lon is None:
            coords = await _geocode_with_fallback(address)
            if coords:
                lat, lon = coords
            else:
                logger.warning(f"Weather forecasts: geocode failed for '{address}' (all fallback queries)")
        if lat is None or lon is None:
            continue

        # Fetch 16-day forecast from Open-Meteo
        weather_url = (
            f"https://api.open-meteo.com/v1/forecast"
            f"?latitude={lat}&longitude={lon}"
            f"&daily=weathercode,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max"
            f"&timezone=auto&forecast_days=16"
        )
        try:
            loop = asyncio.get_event_loop()
            forecast_data = await loop.run_in_executor(None, _sync_weather_fetch_for_forecasts, weather_url)
            if forecast_data and "daily" in forecast_data:
                results.append({
                    "label": label,
                    "address": address,
                    "daily": forecast_data["daily"]
                })
            else:
                logger.warning(f"Weather forecasts: no daily data for '{label}'")
        except Exception as e:
            logger.error(f"Weather forecasts: fetch error for '{label}': {e}")

    return {"locations": results}


# ═══════════════════════════════════════════════════════════════════════════
# Sync Hub (WebSocket + HTTP polling fallback)
# ═══════════════════════════════════════════════════════════════════════════

# ── Sync constants ──
SYNC_PING_INTERVAL = 25   # seconds between pings
SYNC_PONG_TIMEOUT = 15    # seconds to wait for pong response
_SYNC_MESSAGE_TTL = 300   # 5 minutes message retention

# ── HTTP polling sync queue ──
_sync_messages = []  # list of { id: int, data: dict, ts: float }
_sync_next_id = 1
_sync_max_messages = 200  # keep last 200 messages

# ── Event loop reference for cross-thread broadcast ──
_sync_event_loop = None  # Set when the first WebSocket connects


class _SyncHub:
    """Manages WebSocket connections and broadcasts sync messages to all clients."""
    def __init__(self):
        self.connections: list = []

    def has_connections(self) -> bool:
        """Return True if at least one WebSocket client is connected."""
        return len(self.connections) > 0

    async def connect(self, ws: WebSocket):
        await ws.accept()
        self.connections.append(ws)
        logger.info(f"WS client connected ({len(self.connections)} total)")

    def disconnect(self, ws: WebSocket):
        if ws in self.connections:
            self.connections.remove(ws)
        logger.info(f"WS client disconnected ({len(self.connections)} total)")

    async def broadcast(self, message: dict, msg_id: int = None, exclude: WebSocket = None):
        """Send a JSON message to all connected clients except the sender.

        If msg_id is provided, includes __sync_id in the payload so clients
        can track the last received message ID for catch-up sync.
        """
        payload = message
        if msg_id is not None:
            payload = {**message, "__sync_id": msg_id}
        dead = []
        for ws in self.connections:
            if ws is exclude:
                continue
            try:
                await ws.send_json(payload)
            except Exception:
                dead.append(ws)
        for ws in dead:
            self.disconnect(ws)

_sync_hub = _SyncHub()


def broadcast_sync_from_thread(payload: dict) -> None:
    """Queue a sync message for polling clients and push it to WebSocket clients.

    Safe to call from synchronous (threadpool) route handlers: the WebSocket
    send is scheduled on the main event loop. Best-effort — never raises.
    """
    global _sync_next_id
    try:
        msg = {"id": _sync_next_id, "data": payload, "ts": time.time()}
        _sync_next_id += 1
        _sync_messages.append(msg)
        if len(_sync_messages) > _sync_max_messages:
            _sync_messages[:] = _sync_messages[-_sync_max_messages:]
        if _sync_event_loop is not None:
            asyncio.run_coroutine_threadsafe(_sync_hub.broadcast(payload, msg_id=msg["id"]), _sync_event_loop)
        else:
            logger.info(f"Sync broadcast queued for polling only (no event loop yet): {payload.get('type')}")
    except Exception as e:
        logger.warning(f"Sync broadcast failed (best-effort): {e}")


async def _ws_ping_loop(ws: WebSocket):
    """Send {"type": "__ping"} every SYNC_PING_INTERVAL seconds.

    If the client does not respond with a __pong within SYNC_PONG_TIMEOUT,
    the connection is considered dead and will be closed by the caller.
    """
    try:
        while True:
            await asyncio.sleep(SYNC_PING_INTERVAL)
            await ws.send_json({"type": "__ping"})
    except Exception:
        # Connection closed or send failed — let the main loop handle cleanup
        pass


@router.post("/api/sync/send")
async def sync_send_message(body: dict):
    """Post a sync message. All other polling clients will receive it."""
    global _sync_next_id, _sync_event_loop
    # Store the event loop so background threads can schedule broadcasts
    if _sync_event_loop is None:
        _sync_event_loop = asyncio.get_event_loop()
    msg = {"id": _sync_next_id, "data": body, "ts": time.time()}
    _sync_next_id += 1
    _sync_messages.append(msg)
    # Trim old messages
    if len(_sync_messages) > _sync_max_messages:
        _sync_messages[:] = _sync_messages[-_sync_max_messages:]
    # Also broadcast to WebSocket clients (include msg_id for __sync_id tracking)
    await _sync_hub.broadcast(body, msg_id=msg["id"])
    return {"ok": True, "id": msg["id"]}


@router.get("/api/sync/poll")
def sync_poll(after: int = Query(0)):
    """Get sync messages after the given ID.

    Performs time-based eviction (removes messages older than 5 min),
    returns missed: true when the requested after ID is older than the
    oldest message in the queue, and returns last_id: 0 when queue is empty.
    """
    # Time-based eviction: remove messages older than _SYNC_MESSAGE_TTL
    now = time.time()
    _sync_messages[:] = [m for m in _sync_messages if (now - m["ts"]) < _SYNC_MESSAGE_TTL]

    # Empty queue
    if not _sync_messages:
        return {"messages": [], "last_id": 0}

    # Check if requested position is older than our oldest retained message
    oldest_id = _sync_messages[0]["id"]
    missed = after > 0 and after < oldest_id

    results = [m["data"] for m in _sync_messages if m["id"] > after]
    last_id = _sync_messages[-1]["id"]

    response = {"messages": results, "last_id": last_id}
    if missed:
        response["missed"] = True
    return response


@router.websocket("/ws/sync")
async def websocket_sync(ws: WebSocket):
    global _sync_next_id, _sync_event_loop
    # Store the event loop so background threads can schedule broadcasts
    if _sync_event_loop is None:
        _sync_event_loop = asyncio.get_event_loop()
    await _sync_hub.connect(ws)
    ping_task = asyncio.create_task(_ws_ping_loop(ws))
    # Use 2x ping interval + pong timeout for generous receive window.
    # The client should respond to a ping well within one ping cycle, but
    # network jitter, CPU throttling, or GC pauses can delay things.
    receive_timeout = (SYNC_PING_INTERVAL * 2) + SYNC_PONG_TIMEOUT
    try:
        while True:
            try:
                data = await asyncio.wait_for(
                    ws.receive_json(),
                    timeout=receive_timeout
                )
            except asyncio.TimeoutError:
                # Client did not send anything within the timeout window — close connection
                logger.info("WS client timed out (no pong in %ds), closing connection", receive_timeout)
                await ws.close(code=1001)
                break

            # Filter out __pong responses (client responding to our __ping)
            if isinstance(data, dict) and data.get("type") == "__pong":
                continue

            # Regular sync message — add to polling queue and broadcast
            msg = {"id": _sync_next_id, "data": data, "ts": time.time()}
            _sync_next_id += 1
            _sync_messages.append(msg)
            if len(_sync_messages) > _sync_max_messages:
                _sync_messages[:] = _sync_messages[-_sync_max_messages:]
            await _sync_hub.broadcast(data, msg_id=msg["id"], exclude=ws)
    except WebSocketDisconnect:
        logger.debug("WS client disconnected normally")
    except Exception as e:
        logger.warning("WS connection error: %s", e)
    finally:
        ping_task.cancel()
        _sync_hub.disconnect(ws)


# ═══════════════════════════════════════════════════════════════════════════
# Health Data Aggregation
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/health-data")
def get_health_data(since: Optional[str] = Query(None), until: Optional[str] = Query(None)):
    """Return all health data points from chits, sorted by date."""
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        cursor = conn.cursor()

        # Check if health_data column exists
        cursor.execute("PRAGMA table_info(chits)")
        columns = {row[1] for row in cursor.fetchall()}
        if "health_data" not in columns:
            logger.info("health_data column not found — returning empty")
            return []

        # Build query
        query = """SELECT id, title, start_datetime, due_datetime, created_datetime, health_data 
                   FROM chits 
                   WHERE (deleted = 0 OR deleted IS NULL) 
                   AND health_data IS NOT NULL 
                   AND health_data != '' 
                   AND health_data != 'null'
                   AND health_data != '{}'"""
        params = []

        if since:
            query += " AND (start_datetime >= ? OR due_datetime >= ? OR created_datetime >= ?)"
            params.extend([since, since, since])
        if until:
            query += " AND (start_datetime <= ? OR due_datetime <= ? OR created_datetime <= ?)"
            params.extend([until, until, until])

        query += " ORDER BY COALESCE(start_datetime, due_datetime, created_datetime) ASC"
        
        cursor.execute(query, params)
        rows = cursor.fetchall()

        results = []
        for row in rows:
            try:
                raw = row["health_data"]
                if not raw or raw in ('', 'null', '{}'):
                    continue
                hd = json.loads(raw) if isinstance(raw, str) else raw
                # Handle double-encoded JSON (string inside string)
                if isinstance(hd, str):
                    hd = json.loads(hd)
                if not isinstance(hd, dict) or not any(v is not None for v in hd.values()):
                    continue
                date_str = row["start_datetime"] or row["due_datetime"] or row["created_datetime"] or ""
                entry = {
                    "date": date_str[:10] if date_str else "",
                    "datetime": date_str,
                    "chit_id": row["id"],
                    "chit_title": row["title"] or "(Untitled)",
                }
                entry.update(hd)
                results.append(entry)
            except (json.JSONDecodeError, TypeError, KeyError) as e:
                logger.warning(f"Skipping bad health_data for chit {row['id']}: {e}")
                continue

        return results
    except Exception as e:
        logger.error(f"Error fetching health data: {str(e)}")
        # Return empty array instead of 500 to avoid breaking the UI
        return []
    finally:
        if conn:
            conn.close()


# ═══════════════════════════════════════════════════════════════════════════
# Page Serving
# ═══════════════════════════════════════════════════════════════════════════

# Root route to serve index.html as the main page
@router.get("/")
async def root():
    return FileResponse("/app/src/frontend/html/index.html")

# Login route to serve login.html (excluded from auth middleware)
@router.get("/login")
async def login_page():
    return FileResponse("/app/src/frontend/html/login.html")

# Profile route — serves the unified contact-editor page in profile mode.
# The ?mode=profile param is added client-side by the redirect.
@router.get("/profile")
async def profile_page():
    from fastapi.responses import RedirectResponse
    return RedirectResponse(url="/frontend/html/contact-editor.html?mode=profile", status_code=302)

# User Admin route to serve user-admin.html
@router.get("/user-admin")
async def user_admin_page():
    return FileResponse("/app/src/frontend/html/user-admin.html")

# Admin Chit Tool route
@router.get("/admin-chits")
async def admin_chits_page():
    return FileResponse("/app/src/frontend/html/admin-chits.html")

# Editor route to serve editor.html and handle chit data
@router.get("/editor")
async def editor(id: str = None):
    if id:
        # Serve editor.html; data will be fetched via /api/chit/{id}
        return FileResponse("/app/src/frontend/html/editor.html")
    return FileResponse("/app/src/frontend/html/editor.html")

# Attachments gallery page
@router.get("/attachments")
async def attachments_page():
    return FileResponse("/app/src/frontend/html/attachments.html")


# ═══════════════════════════════════════════════════════════════════════════
# Kiosk
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/kiosk")
def get_kiosk(tags: str = Query("", description="Comma-separated Tag_IDs (UUIDs) to filter by")):
    """Return combined non-deleted, non-stealth chits that have any of the specified tags.

    Unauthenticated endpoint — no request.state.user_id available.
    Accepts Tag_IDs (UUIDs) as comma-separated query param.
    Filters chits by direct ID match + hierarchical name resolution.

    Hierarchical matching: if filter Tag_ID resolves to "Work", also matches
    chits tagged with "Work/Projects", "Work/Projects/CWOC", etc.

    Response: {
        "chits": [ ...chit objects with owner_display_name... ],
        "tags": [ "uuid1", "uuid2", ... ]
    }
    """
    if not tags or not tags.strip():
        raise HTTPException(status_code=400, detail="No tags provided. Pass ?tags=TagID1,TagID2")

    raw_tags = [t.strip() for t in tags.split(",") if t.strip()]
    if not raw_tags:
        raise HTTPException(status_code=400, detail="No tags provided. Pass ?tags=TagID1,TagID2")

    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        cursor = conn.cursor()

        # Load tag registry from settings (single-user app, grab first row)
        tag_registry = []
        reg_row = cursor.execute("SELECT tags FROM settings LIMIT 1").fetchone()
        if reg_row and reg_row["tags"]:
            raw_reg = reg_row["tags"]
            tag_registry = json.loads(raw_reg) if isinstance(raw_reg, str) else raw_reg
            if not isinstance(tag_registry, list):
                tag_registry = []

        # Build lookup: id → tag object
        registry_by_id = {}
        for tag_obj in tag_registry:
            if isinstance(tag_obj, dict) and tag_obj.get("id"):
                registry_by_id[tag_obj["id"]] = tag_obj

        # Resolve filter Tag_IDs to their names for hierarchical matching
        filter_tag_ids = set(raw_tags)
        filter_tag_names_lower = {}  # tag_id → lowercase name (for hierarchical prefix matching)
        for tag_id in raw_tags:
            if is_tag_id(tag_id):
                tag_obj = registry_by_id.get(tag_id)
                if tag_obj and tag_obj.get("name"):
                    filter_tag_names_lower[tag_id] = tag_obj["name"].lower()
            else:
                # Fallback: treat non-UUID values as legacy name strings (case-insensitive)
                filter_tag_names_lower[tag_id] = tag_id.lower()

        # Fetch all non-deleted, non-stealth chits that have tags
        cursor.execute(
            """SELECT * FROM chits
                WHERE (deleted = 0 OR deleted IS NULL)
                  AND (stealth = 0 OR stealth IS NULL)
                  AND tags IS NOT NULL
                  AND tags != '' AND tags != '[]' AND tags != 'null'"""
        )
        rows = cursor.fetchall()

        chits = []
        for row in rows:
            chit = dict(row)
            _deserialize_chit_fields(chit)
            chit["assigned_to"] = chit.get("assigned_to")
            chit["owner_display_name"] = chit.get("owner_display_name", "")
            # Check if chit has any of the requested tags
            chit_tags = chit.get("tags") or []
            if isinstance(chit_tags, list):
                matched = False
                for chit_tag in chit_tags:
                    if not isinstance(chit_tag, str) or not chit_tag:
                        continue
                    # Direct ID match: chit has the exact filter Tag_ID
                    if chit_tag in filter_tag_ids:
                        matched = True
                        break
                    # Hierarchical match: resolve chit tag to name and check prefix
                    chit_tag_name_lower = None
                    if is_tag_id(chit_tag):
                        chit_tag_obj = registry_by_id.get(chit_tag)
                        if chit_tag_obj and chit_tag_obj.get("name"):
                            chit_tag_name_lower = chit_tag_obj["name"].lower()
                    else:
                        # System tag or legacy name string
                        chit_tag_name_lower = chit_tag.lower()

                    if chit_tag_name_lower:
                        for filter_name_lower in filter_tag_names_lower.values():
                            if chit_tag_name_lower.startswith(filter_name_lower + '/'):
                                matched = True
                                break
                    if matched:
                        break
                if matched:
                    chits.append(chit)

        return {"chits": chits, "tags": raw_tags}
    except HTTPException:
        raise
    except Exception as e:
        logger.error(f"Error fetching kiosk data: {str(e)}")
        raise HTTPException(status_code=500, detail=f"Failed to fetch kiosk data: {str(e)}")
    finally:
        if conn:
            conn.close()


@router.get("/api/kiosk/config")
def get_kiosk_config():
    """Return the saved kiosk tag list and week_start_day from settings. Unauthenticated endpoint.
    Returns { "tags": ["Tag1", "Tag2", ...], "week_start_day": 0 }

    Prioritises the settings row that actually has kiosk tags configured.
    Falls back to the first row for week_start_day if no row has tags.
    """
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row

        # Try to find a row that has kiosk_users configured first
        row = conn.execute(
            """SELECT kiosk_users, week_start_day FROM settings
               WHERE kiosk_users IS NOT NULL AND kiosk_users != '' AND kiosk_users != '[]' AND kiosk_users != 'null'
               LIMIT 1"""
        ).fetchone()

        # Fall back to any row (for week_start_day)
        if not row:
            row = conn.execute("SELECT kiosk_users, week_start_day FROM settings LIMIT 1").fetchone()

        if not row:
            return {"tags": [], "week_start_day": 0}
        raw = row["kiosk_users"] if row["kiosk_users"] else None
        tags = []
        if raw:
            tags = json.loads(raw) if isinstance(raw, str) else raw
            if not isinstance(tags, list):
                tags = []
        wsd = 0
        try:
            wsd = int(row["week_start_day"]) if row["week_start_day"] else 0
        except (ValueError, TypeError):
            pass
        return {"tags": tags, "week_start_day": wsd}
    except Exception as e:
        logger.error(f"Error fetching kiosk config: {e}")
        return {"tags": [], "week_start_day": 0}
    finally:
        if conn:
            conn.close()


@router.get("/about")
async def about_page():
    return FileResponse("/app/src/frontend/html/about.html")


@router.get("/maps")
async def maps_page():
    return FileResponse("/app/src/frontend/html/maps.html")


@router.get("/kiosk")
async def kiosk_page():
    return FileResponse("/app/src/frontend/html/kiosk.html")


# Legacy redirects for old /wall-station URLs
@router.get("/wall-station")
async def wall_station_redirect(request: Request):
    query = str(request.url.query)
    target = "/kiosk" + ("?" + query if query else "")
    return RedirectResponse(url=target, status_code=301)


@router.get("/api/wall-station")
def wall_station_api_redirect(request: Request):
    query = str(request.url.query)
    target = "/api/kiosk" + ("?" + query if query else "")
    return RedirectResponse(url=target, status_code=301)


# ═══════════════════════════════════════════════════════════════════════════
# Instance ID, Version, Health Check
# ═══════════════════════════════════════════════════════════════════════════

@router.get("/api/instance-id")
def get_instance_id():
    return {"instance_id": get_or_create_instance_id()}

@router.get("/api/version")
def get_version():
    return get_version_info()

@router.get("/health")
def health_check():
    return {"status": "healthy"}


@router.get("/api/disk-usage")
def get_disk_usage():
    """Return disk usage stats: total, used, free (in bytes) for the data partition,
    plus CWOC-specific storage broken down into app data vs backups."""
    import shutil
    try:
        # Use the data directory (where the DB lives) to get the relevant partition
        data_dir = os.path.dirname(DB_PATH) if DB_PATH else "/app/data"
        if not os.path.isdir(data_dir):
            data_dir = "/"
        usage = shutil.disk_usage(data_dir)

        # Calculate CWOC storage: sum of all files in /app/data/
        cwoc_storage = 0
        backup_storage = 0
        cwoc_data_dir = "/app/data" if os.path.isdir("/app/data") else data_dir
        backup_dir = os.path.join(cwoc_data_dir, "backups")

        for dirpath, dirnames, filenames in os.walk(cwoc_data_dir):
            for f in filenames:
                try:
                    fp = os.path.join(dirpath, f)
                    if os.path.isfile(fp):
                        size = os.path.getsize(fp)
                        cwoc_storage += size
                        # Track backup storage separately
                        if fp.startswith(backup_dir + os.sep) or fp == backup_dir:
                            backup_storage += size
                except OSError:
                    pass

        return {
            "total": usage.total,
            "used": usage.used,
            "free": usage.free,
            "cwoc_storage": cwoc_storage,
            "backup_storage": backup_storage,
            "app_storage": cwoc_storage - backup_storage,
        }
    except Exception as e:
        logger.error(f"Error getting disk usage: {str(e)}")
        raise HTTPException(status_code=500, detail=f"Failed to get disk usage: {str(e)}")


# ═══════════════════════════════════════════════════════════════════════════
# SSL Certificate Download
# ═══════════════════════════════════════════════════════════════════════════

_SSL_CA_CERT_PATH = "/etc/ssl/cwoc/cwoc-ca.crt"
_SSL_CERT_PATH = "/etc/ssl/cwoc/cwoc.crt"  # fallback for legacy single-cert setups


@router.get("/api/ssl-cert")
def download_ssl_cert():
    """Download the server's CA certificate for device trust.

    Returns the CA certificate (PEM-encoded) that users install on their
    phones/tablets to trust the CWOC server. This enables PWA installation
    over HTTPS with a self-signed certificate chain.

    Prefers the CA cert (cwoc-ca.crt) from the new two-cert setup.
    Falls back to the server cert (cwoc.crt) for legacy single-cert installs.
    No authentication required — the CA cert is public by nature.
    """
    # Prefer the CA cert (new setup)
    if os.path.isfile(_SSL_CA_CERT_PATH):
        return FileResponse(
            _SSL_CA_CERT_PATH,
            media_type="application/x-pem-file",
            filename="cwoc-ca.crt",
            headers={"Content-Disposition": "attachment; filename=cwoc-ca.crt"},
        )
    # Fall back to server cert (legacy single-cert setup)
    if os.path.isfile(_SSL_CERT_PATH):
        return FileResponse(
            _SSL_CERT_PATH,
            media_type="application/x-pem-file",
            filename="cwoc-server.crt",
            headers={"Content-Disposition": "attachment; filename=cwoc-server.crt"},
        )
    raise HTTPException(status_code=404, detail="SSL certificate not found on this server")


# ═══════════════════════════════════════════════════════════════════════════
# Version Management & Update Streaming
# ═══════════════════════════════════════════════════════════════════════════

CONFIGURINATOR_PATH = "/app/install/configurinator.sh"
UPDATE_LOG_PATH = "/app/data/update.log"

# Directories to scan for daily release notes files (release_notes-YYYYMMDD.md)
_RELEASE_NOTES_DIRS = [
    "/app/documents/release_notes",
    "documents/release_notes",
]


def _find_release_notes():
    """Scan for daily release_notes-YYYYMMDD.md files, return sorted list of (date, content) tuples (newest first)."""
    import glob as _glob
    import re as _re

    found = {}  # date -> content
    for directory in _RELEASE_NOTES_DIRS:
        pattern = os.path.join(directory, "release_notes-*.md")
        for filepath in _glob.glob(pattern):
            basename = os.path.basename(filepath)
            # Match daily files: release_notes-YYYYMMDD.md (no time component)
            m = _re.match(r"release_notes-(\d{8})\.md$", basename)
            if not m:
                continue
            date_str = m.group(1)
            if date_str not in found:
                try:
                    with open(filepath, "r") as f:
                        found[date_str] = f.read()
                except (IOError, OSError):
                    continue
        if found:
            break  # Use first directory that has files
    # Sort by date descending (newest first)
    return sorted(found.items(), key=lambda x: x[0], reverse=True)


@router.get("/api/release-notes")
def get_release_notes():
    """Return all daily release notes as a list of {date, content} objects, newest first."""
    notes = _find_release_notes()
    return {"notes": [{"date": d, "content": c} for d, c in notes]}


@router.get("/api/update/log")
def get_update_log():
    try:
        with open(UPDATE_LOG_PATH, "r") as f:
            return {"log": f.read()}
    except (FileNotFoundError, IOError):
        return {"log": None}


@router.get("/api/update/run")
async def run_update():
    async def event_stream():
        process = None
        log_lines = []
        try:
            # Check if an update is already running
            if _update_lock.locked():
                yield 'data: {"type":"error","message":"Update already in progress"}\n\n'
                return

            async with _update_lock:
                # Check if the configurinator script exists
                if not os.path.isfile(CONFIGURINATOR_PATH):
                    yield 'data: {"type":"error","message":"Configurinator script not found"}\n\n'
                    return

                # Read the current version before the update starts (for audit)
                old_version = None
                try:
                    audit_pre_conn = sqlite3.connect(DB_PATH)
                    audit_pre_cursor = audit_pre_conn.cursor()
                    audit_pre_cursor.execute("SELECT value FROM instance_meta WHERE key = 'version'")
                    row = audit_pre_cursor.fetchone()
                    if row:
                        old_version = row[0]
                    audit_pre_conn.close()
                except Exception:
                    pass

                try:
                    process = await asyncio.create_subprocess_exec(
                        "sudo", "bash", CONFIGURINATOR_PATH,
                        stdout=asyncio.subprocess.PIPE,
                        stderr=asyncio.subprocess.STDOUT,
                    )
                except (OSError, PermissionError) as e:
                    yield f'data: {json.dumps({"type":"error","message":str(e)})}\n\n'
                    return

                # Emit timestamp as the first log line, right after the banner
                import time as _time
                _tz_name = _time.strftime("%Z") or "UTC"
                _now_str = datetime.now().strftime("%Y-%m-%d %H:%M:%S") + " " + _tz_name
                _ts_line = f"  Started: {_now_str}"
                log_lines.append(_ts_line)
                yield f'data: {json.dumps({"type":"log","line":_ts_line})}\n\n'

                # Stream each line from the subprocess
                while True:
                    line = await process.stdout.readline()
                    if not line:
                        break
                    decoded = line.decode("utf-8", errors="replace").rstrip()
                    log_lines.append(decoded)
                    yield f'data: {json.dumps({"type":"log","line":decoded})}\n\n'

                exit_code = await process.wait()

                if exit_code == 0:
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
                    update_version_info(version, installed_datetime)

                    # Audit: log the upgrade if version changed
                    try:
                        if old_version is not None and old_version != version:
                            audit_conn = sqlite3.connect(DB_PATH)
                            actor = get_current_actor()
                            changes = [{"field": "version", "old": old_version, "new": version}]
                            insert_audit_entry(audit_conn, "system", "version", "updated", actor, changes=changes)
                            audit_conn.commit()
                            audit_conn.close()
                    except Exception as e:
                        logger.error(f"Audit: failed to log version change in run_update: {str(e)}")

                    log_lines.append("[OK] Update complete! Version: " + version)
                    yield f'data: {json.dumps({"type":"done","exit_code":0,"version":version})}\n\n'

                    # Schedule a service restart after a short delay so the
                    # SSE response has time to reach the client
                    async def _deferred_restart():
                        await asyncio.sleep(3)
                        try:
                            proc = await asyncio.create_subprocess_exec(
                                "sudo", "systemctl", "restart", "cwoc",
                                stdout=asyncio.subprocess.DEVNULL,
                                stderr=asyncio.subprocess.DEVNULL,
                            )
                            await proc.wait()
                        except Exception:
                            pass
                    asyncio.create_task(_deferred_restart())
                else:
                    log_lines.append("[ERROR] Update failed (exit code " + str(exit_code) + ")")
                    yield f'data: {json.dumps({"type":"done","exit_code":exit_code})}\n\n'

                # Save log to file
                try:
                    with open(UPDATE_LOG_PATH, "w") as f:
                        f.write("\n".join(log_lines))
                except Exception:
                    pass

        except asyncio.CancelledError:
            # Client disconnected — terminate subprocess gracefully
            if process and process.returncode is None:
                try:
                    process.terminate()
                    await process.wait()
                except Exception:
                    pass
            return

    return StreamingResponse(event_stream(), media_type="text/event-stream")


# ═══════════════════════════════════════════════════════════════════════════
# Restart Service (admin only)
# ═══════════════════════════════════════════════════════════════════════════

@router.post("/api/restart")
async def restart_service(request: Request):
    """Restart the CWOC systemd service. Admin only."""
    # Check admin
    user_id = getattr(request.state, "user_id", None)
    if not user_id:
        raise HTTPException(status_code=401, detail="Authentication required")

    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        conn.row_factory = sqlite3.Row
        row = conn.execute(
            "SELECT is_admin FROM contacts WHERE id = ? AND username IS NOT NULL", (user_id,)
        ).fetchone()
        if not row:
            raise HTTPException(status_code=401, detail="Authentication required")
        if not row["is_admin"]:
            raise HTTPException(status_code=403, detail="Admin access required")
    finally:
        if conn:
            conn.close()

    # Schedule the restart after a short delay so the response reaches the client
    async def _deferred_restart():
        await asyncio.sleep(2)
        try:
            proc = await asyncio.create_subprocess_exec(
                "sudo", "systemctl", "restart", "cwoc",
                stdout=asyncio.subprocess.DEVNULL,
                stderr=asyncio.subprocess.DEVNULL,
            )
            await proc.wait()
        except Exception:
            pass

    asyncio.create_task(_deferred_restart())
    return {"status": "restarting"}
