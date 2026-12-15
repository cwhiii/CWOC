"""Tag routes for CWOC.

POST /api/tags/merge  — merge one tag (and its sub-tags) into another tag.
"""
import logging
import sqlite3
from datetime import datetime

from fastapi import APIRouter, HTTPException, Request

from src.backend.db import (
    DB_PATH, serialize_json_field, deserialize_json_field,
    get_next_sync_version, chit_cache, ensure_parent_tags,
)

logger = logging.getLogger(__name__)
router = APIRouter()


def _plan_merge(registry: list, source: dict, target: dict):
    """Work out what happens to every tag in the source's subtree.

    The source tag and each sub-tag ("one", "one/two") move under the target
    ("other" -> "other", "other/two"). If a tag already exists at the new path
    the two are combined; otherwise the sub-tag is renamed and keeps its ID.
    Returns (id_map, removed_ids, renames): id_map is old tag ID -> surviving
    tag ID, removed_ids are registry entries to drop, renames is id -> new name.
    """
    sname, tname = source["name"], target["name"]
    sprefix = sname.lower() + "/"
    by_name = {(t.get("name") or "").lower(): t for t in registry if isinstance(t, dict)}
    affected = [t for t in registry if isinstance(t, dict) and (
        (t.get("name") or "").lower() == sname.lower()
        or (t.get("name") or "").lower().startswith(sprefix))]
    affected_ids = {t["id"] for t in affected}
    id_map, removed_ids, renames = {}, set(), {}
    for tag in sorted(affected, key=lambda t: len(t["name"])):
        new_name = tname + tag["name"][len(sname):]
        existing = by_name.get(new_name.lower())
        if existing and existing["id"] not in affected_ids:
            id_map[tag["id"]] = existing["id"]
            removed_ids.add(tag["id"])
        else:
            renames[tag["id"]] = new_name
    return id_map, removed_ids, renames


def _merge_shared_tags(shared_tags: list, id_map: dict) -> list:
    """Move sharing entries of merged tags onto the surviving tag (its own shares win)."""
    result, by_tag = [], {}
    for entry in shared_tags:
        if isinstance(entry, dict):
            by_tag[entry.get("tag")] = entry
    for entry in shared_tags:
        if not isinstance(entry, dict):
            continue
        dest_id = id_map.get(entry.get("tag"), entry.get("tag"))
        if dest_id == entry.get("tag"):
            result.append(entry)
            continue
        dest = by_tag.get(dest_id)
        if dest is None:
            entry["tag"] = dest_id
            by_tag[dest_id] = entry
            result.append(entry)
            continue
        known = {s.get("user_id") for s in (dest.get("shares") or [])}
        dest.setdefault("shares", []).extend(
            s for s in (entry.get("shares") or []) if s.get("user_id") not in known)
    return result


@router.post("/api/tags/merge")
def merge_tags(body: dict, request: Request):
    """Move every chit from source tag into target tag, then remove the source.

    Body: {"source_id": uuid, "target_id": uuid}. Sub-tags of the source are
    moved under the target (combined with same-named tags already there).
    """
    user_id = request.state.user_id
    source_id, target_id = body.get("source_id"), body.get("target_id")
    if not source_id or not target_id:
        raise HTTPException(status_code=400, detail="source_id and target_id are required")
    if source_id == target_id:
        raise HTTPException(status_code=400, detail="Cannot merge a tag into itself")
    conn = None
    try:
        conn = sqlite3.connect(DB_PATH)
        conn.execute("PRAGMA busy_timeout=5000")
        cursor = conn.cursor()
        cursor.execute("SELECT tags, shared_tags, recent_tags FROM settings WHERE user_id = ?", (user_id,))
        row = cursor.fetchone()
        registry = (deserialize_json_field(row[0]) if row and row[0] else None) or []
        source = next((t for t in registry if isinstance(t, dict) and t.get("id") == source_id), None)
        target = next((t for t in registry if isinstance(t, dict) and t.get("id") == target_id), None)
        if not source or not target:
            raise HTTPException(status_code=404, detail="Tag not found")
        if target["name"].lower().startswith(source["name"].lower() + "/"):
            raise HTTPException(status_code=400, detail="Cannot merge a tag into one of its own sub-tags")
        logger.info(f"[TagMerge] user={user_id} '{source['name']}' ({source_id}) -> '{target['name']}' ({target_id})")

        id_map, removed_ids, renames = _plan_merge(registry, source, target)
        new_registry = []
        for tag in registry:
            if not isinstance(tag, dict) or tag.get("id") in removed_ids:
                continue
            if tag.get("id") in renames:
                tag["name"] = renames[tag["id"]]
            new_registry.append(tag)
        ensure_parent_tags(new_registry)

        # Re-point chits (all of this user's chits, including archived and trashed)
        now = datetime.utcnow().isoformat()
        chits_changed = 0
        cursor.execute("SELECT id, tags FROM chits WHERE owner_id = ?", (user_id,))
        for chit_id, tags_raw in cursor.fetchall():
            chit_tags = deserialize_json_field(tags_raw) if tags_raw else None
            if not isinstance(chit_tags, list) or not any(t in id_map for t in chit_tags):
                continue
            merged = []
            for t in chit_tags:
                t = id_map.get(t, t)
                if t not in merged:
                    merged.append(t)
            cursor.execute(
                "UPDATE chits SET tags = ?, modified_datetime = ?, sync_version = ? WHERE id = ?",
                (serialize_json_field(merged), now, get_next_sync_version(cursor), chit_id))
            chits_changed += 1

        shared = deserialize_json_field(row[1]) if row[1] else None
        recent = deserialize_json_field(row[2]) if row[2] else None
        shared = _merge_shared_tags(shared, id_map) if isinstance(shared, list) else shared
        if isinstance(recent, list):
            recent = list(dict.fromkeys(id_map.get(t, t) for t in recent))
        cursor.execute(
            "UPDATE settings SET tags = ?, shared_tags = ?, recent_tags = ?, sync_version = ? WHERE user_id = ?",
            (serialize_json_field(new_registry),
             serialize_json_field(shared) if shared is not None else row[1],
             serialize_json_field(recent) if recent is not None else row[2],
             get_next_sync_version(cursor), user_id))
        conn.commit()
        chit_cache.invalidate(user_id)
        logger.info(f"[TagMerge] done: {chits_changed} chit(s) updated, {len(removed_ids)} tag(s) removed, "
                    f"{len(renames)} sub-tag(s) renamed")
        return {"status": "ok", "chits_updated": chits_changed,
                "tags_removed": len(removed_ids), "tags_renamed": len(renames)}
    except HTTPException:
        raise
    except Exception as e:
        if conn:
            conn.rollback()
        logger.error(f"[TagMerge] failed: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Failed to merge tags: {e}")
    finally:
        if conn:
            conn.close()
