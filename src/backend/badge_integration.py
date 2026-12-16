"""
badge_integration.py — Badge detection integration for the email ingestion pipeline.

Hooks badge detection into email chit creation/update flows:
  - Runs detect_badges() against email chit text
  - UPSERTs matches into the badges table (dedup by provider_name + code)
  - Implements email-based completion for Package badges (delivery keywords)

Called from:
  - routes/email.py (_do_email_sync) — when new emails are synced via IMAP
  - routes/chits.py (create_chit, update_chit) — when email chits are created/updated via API
"""

import logging
import re
import sqlite3
from datetime import datetime, timezone
from uuid import uuid4

from src.backend.db import DB_PATH, get_db_connection

logger = logging.getLogger(__name__)


# ═══════════════════════════════════════════════════════════════════════════
# Delivery Keywords for Package Completion
# ═══════════════════════════════════════════════════════════════════════════

DELIVERY_KEYWORDS = [
    "delivered",
    "delivery complete",
    "has been delivered",
    "was delivered",
]

# Every badge is kept until this many days after the date of the thing:
#   - flights, hotels, rentals, events, restaurants, rides: the latest date
#     mentioned in the email (check-out, return, event day), see badge_dates.py
#   - delivered packages: the delivery date
#   - everything else (undelivered packages, orders, no date found): the
#     newest email's sent date
BADGE_KEEP_DAYS = 30


def _email_time_utc(chit_data: dict):
    """Return the email's sent time as a UTC ISO string, or None if unknown.

    Badge ages are based on when the email was sent, not when it was
    (re)processed, so re-synced or edited old emails don't look new.
    """
    raw = chit_data.get("email_date")
    if not raw:
        return None
    try:
        sent = datetime.fromisoformat(str(raw).replace("Z", "+00:00"))
    except (ValueError, TypeError):
        return None
    if sent.tzinfo is None:
        sent = sent.replace(tzinfo=timezone.utc)
    return sent.astimezone(timezone.utc).isoformat()


def _is_past_keep_window(reference_time) -> bool:
    """True if reference_time (UTC ISO) is more than BADGE_KEEP_DAYS ago."""
    if not reference_time:
        return False
    ref = datetime.fromisoformat(reference_time)
    if ref.tzinfo is None:
        ref = ref.replace(tzinfo=timezone.utc)
    return (datetime.now(timezone.utc) - ref).days >= BADGE_KEEP_DAYS


def _badge_event_date(category: str, text: str, email_time):
    """Date of the thing for dated categories (flight, hotel...), else None."""
    from src.backend.badge_dates import EVENT_DATE_CATEGORIES, extract_event_date
    if category not in EVENT_DATE_CATEGORIES:
        return None
    return extract_event_date(text, email_time)


def _process_matches(cursor, chit_data: dict, matches: list) -> int:
    """Upsert each detected match for one email chit. Returns count upserted.

    Skips matches whose thing-date (event date, or email date) is already
    past the keep window, so re-synced old mail doesn't create badges.
    """
    subject = chit_data.get("email_subject") or chit_data.get("title") or ""
    body_text = chit_data.get("email_body_text") or ""
    combined_text = subject + " " + body_text
    has_delivery = _check_delivery_completion(combined_text)
    email_time = _email_time_utc(chit_data)
    upserted = 0
    for match in matches:
        event_date = _badge_event_date(match["category"], combined_text, email_time)
        if _is_past_keep_window(event_date or email_time):
            continue
        if match["category"] == "Package" and has_delivery:
            match["_is_completed"] = True
        match["_event_date"] = event_date
        _upsert_badge(cursor, chit_data["id"], match, subject, email_time)
        upserted += 1
    return upserted


# Phrases that contain "delivered" but describe a future or failed delivery.
# They are stripped before the keyword check to avoid completing live packages.
_NOT_DELIVERED_PHRASES = re.compile(
    r"\b(?:un|not\s+|never\s+|to\s+be\s+|will\s+be\s+|be\s+|once\s+|when\s+(?:it\s+is\s+)?|if\s+)delivered\b"
    r"|\bnot\s+(?:been\s+)?delivered\b|\bundelivered\b",
    re.IGNORECASE,
)


def _check_delivery_completion(text: str) -> bool:
    """Check if email text contains delivery-related keywords.

    Future/negated phrasing ("will be delivered", "not delivered",
    "undelivered") is ignored.

    Args:
        text: Combined email text (subject + body) to scan.

    Returns:
        True if any delivery keyword is found (case-insensitive).
    """
    if not text:
        return False
    text_lower = _NOT_DELIVERED_PHRASES.sub(" ", text).lower()
    return any(re.search(r"\b" + re.escape(kw) + r"\b", text_lower) for kw in DELIVERY_KEYWORDS)


# ═══════════════════════════════════════════════════════════════════════════
# Badge UPSERT Logic
# ═══════════════════════════════════════════════════════════════════════════

def _upsert_badge(cursor, chit_id: str, match: dict, email_subject: str, email_time=None):
    """UPSERT a single badge into the badges table.

    Uses INSERT ... ON CONFLICT(provider_name, code) DO UPDATE for dedup.
    last_updated_at is the email's sent time (falls back to now). On conflict
    the newest email wins: last_updated_at only moves forward, and the
    subject/chit only change when this email is at least as new.
    Package badges flagged _is_completed are marked completed; archived
    badges stay archived and an existing completed_at is kept.

    Args:
        cursor: Active SQLite cursor (caller manages transaction).
        chit_id: The source email chit ID.
        match: Dict from detect_badges() with category, provider_name, code, url, icon, label.
        email_subject: The email subject line for last_email_subject field.
        email_time: UTC ISO sent time of the email, or None.
    match["_event_date"] (optional) is the date of the thing; the newest
    email's date wins on conflict so reschedules are picked up.
    """
    now = datetime.now(timezone.utc).isoformat()
    seen_at = email_time or now
    is_completed = match.get("_is_completed", False)
    event_date = match.get("_event_date")
    newer = "excluded.last_updated_at >= badges.last_updated_at"
    if is_completed:
        status_sql = "CASE WHEN badges.status = 'archived' THEN 'archived' ELSE 'completed' END"
        completed_sql = ("CASE WHEN badges.status IN ('completed', 'archived') "
                         "THEN badges.completed_at ELSE excluded.completed_at END")
        insert_status = "completed"
        completed_at = seen_at
    else:
        status_sql = "badges.status"
        completed_sql = "badges.completed_at"
        insert_status = "active"
        completed_at = None
    cursor.execute(
        f"""INSERT INTO badges (id, chit_id, category, provider_name, code, url, icon, label,
                               status, detected_at, last_updated_at, completed_at, last_email_subject,
                               event_date)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT(provider_name, code) DO UPDATE SET
               last_email_subject = CASE WHEN {newer} THEN excluded.last_email_subject ELSE badges.last_email_subject END,
               chit_id = CASE WHEN {newer} THEN excluded.chit_id ELSE badges.chit_id END,
               last_updated_at = MAX(badges.last_updated_at, excluded.last_updated_at),
               event_date = CASE WHEN {newer} AND excluded.event_date IS NOT NULL
                                 THEN excluded.event_date ELSE badges.event_date END,
               status = {status_sql},
               completed_at = {completed_sql}
        """,
        (
            str(uuid4()), chit_id, match["category"], match["provider_name"],
            match["code"], match["url"], match["icon"], match["label"],
            insert_status, now, seen_at, completed_at, email_subject,
            event_date,
        ),
    )


# ═══════════════════════════════════════════════════════════════════════════
# Main Integration Function
# ═══════════════════════════════════════════════════════════════════════════

def process_badges_for_chit(chit_data: dict, owner_id: str, cursor=None):
    """Run badge detection on an email chit and UPSERT matches into the badges table.

    This is the main entry point called from email ingestion and chit CRUD routes.
    Only processes chits that are email chits (have email_message_id or email_status).

    Args:
        chit_data: Dict with chit fields (email_subject, email_body_text, email_from, id, title).
        owner_id: The user/owner ID (used to load settings for detector config).
        cursor: Optional active SQLite cursor. If None, creates its own connection.

    Returns:
        Number of badges upserted (0 if not an email chit or no matches).
    """
    # Only process email chits
    if not chit_data.get("email_message_id") and not chit_data.get("email_status"):
        return 0

    chit_id = chit_data.get("id")
    if not chit_id:
        return 0

    # Load user settings for smart_actions_config
    own_conn = False
    conn = None
    try:
        if cursor is None:
            conn = get_db_connection()
            cursor = conn.cursor()
            own_conn = True

        # Fetch settings for this user
        cursor.execute(
            "SELECT smart_actions_config FROM settings WHERE user_id = ?",
            (owner_id,),
        )
        row = cursor.fetchone()
        settings = {"smart_actions_config": row[0] if row else None}

        # Run detection
        from src.backend.badge_detectors import detect_badges
        matches = detect_badges(chit_data, settings)

        if not matches:
            return 0

        upserted = _process_matches(cursor, chit_data, matches)

        if own_conn:
            conn.commit()

        if upserted > 0:
            logger.info(
                "[Badges] Detected %d badge(s) for chit %s (owner %s)",
                upserted, chit_id, owner_id,
            )

        return upserted

    except Exception as e:
        logger.error("[Badges] Error processing badges for chit %s: %s", chit_id, e)
        return 0
    finally:
        if own_conn and conn:
            conn.close()


def process_badges_batch(email_chits: list, owner_id: str):
    """Process badge detection for a batch of email chits (used during sync).

    More efficient than calling process_badges_for_chit individually —
    uses a single DB connection for the entire batch.

    Args:
        email_chits: List of chit data dicts from the email sync.
        owner_id: The user/owner ID.

    Returns:
        Total number of badges upserted across all chits.
    """
    if not email_chits:
        return 0

    conn = None
    total_upserted = 0
    try:
        conn = get_db_connection()
        cursor = conn.cursor()

        # Load settings once for the batch
        cursor.execute(
            "SELECT smart_actions_config FROM settings WHERE user_id = ?",
            (owner_id,),
        )
        row = cursor.fetchone()
        settings = {"smart_actions_config": row[0] if row else None}

        from src.backend.badge_detectors import detect_badges

        for chit_data in email_chits:
            chit_id = chit_data.get("id")
            if not chit_id:
                continue

            try:
                matches = detect_badges(chit_data, settings)
                if not matches:
                    continue

                total_upserted += _process_matches(cursor, chit_data, matches)
            except Exception as e:
                logger.warning("[Badges] Error processing chit %s in batch: %s", chit_id, e)
                continue

        conn.commit()

        if total_upserted > 0:
            logger.info(
                "[Badges] Batch: detected %d badge(s) across %d email(s) for owner %s",
                total_upserted, len(email_chits), owner_id,
            )

        return total_upserted

    except Exception as e:
        logger.error("[Badges] Batch processing error: %s", e)
        return 0
    finally:
        if conn:
            conn.close()
