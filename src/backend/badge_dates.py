"""
badge_dates.py — Find the date of the "thing" a badge refers to.

Badges are kept until 30 days after the date of the thing (the flight,
hotel stay, rental, event, reservation). That date is usually not the
email's date: a reservation booked in May for July should stay until
30 days after the July date. This module scans email text for dates and
returns the latest plausible one.

Used by badge_integration.py (on ingest) and migrations.py (backfill).
Depends on: re, datetime (stdlib only)
"""
import re
from datetime import datetime, timedelta, timezone

# Categories whose badge refers to a dated thing mentioned in the email.
# Packages use their delivery date; orders use the email date.
EVENT_DATE_CATEGORIES = {"Flight", "Hotel", "Rental", "Event", "Restaurant", "Transit"}

# Dates more than this far before the email are history (e.g. "member since").
_MAX_DAYS_BEFORE_EMAIL = 2
# Dates more than this far after the email are not the reservation (e.g.
# card expiry, "offer valid through 2030").
_MAX_DAYS_AFTER_EMAIL = 400

_MONTHS = {
    "jan": 1, "feb": 2, "mar": 3, "apr": 4, "may": 5, "jun": 6,
    "jul": 7, "aug": 8, "sep": 9, "oct": 10, "nov": 11, "dec": 12,
}
_MONTH_RE = r"(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?"

# "July 12, 2026" / "Jul 12" / "Sat, Jul 12th 2026"
_MONTH_DAY = re.compile(_MONTH_RE + r"\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(\d{4}))?\b", re.IGNORECASE)
# "12 July 2026" / "12 Jul"
_DAY_MONTH = re.compile(r"\b(\d{1,2})(?:st|nd|rd|th)?\s+" + _MONTH_RE + r"(?:,?\s+(\d{4}))?\b", re.IGNORECASE)
# "07/12/2026" / "7/12/26" (US month/day order)
_NUMERIC = re.compile(r"\b(\d{1,2})/(\d{1,2})/(\d{4}|\d{2})\b")
# "2026-07-12"
_ISO = re.compile(r"\b(\d{4})-(\d{2})-(\d{2})\b")


def _make_date(year, month, day):
    try:
        return datetime(year, month, day, 23, 59, 59, tzinfo=timezone.utc)
    except ValueError:
        return None


def _resolve_year(month, day, year, ref):
    """Build a date; when the year is missing pick the one nearest after ref."""
    if year is not None:
        return _make_date(year, month, day)
    candidate = _make_date(ref.year, month, day)
    if candidate and candidate < ref - timedelta(days=_MAX_DAYS_BEFORE_EMAIL):
        candidate = _make_date(ref.year + 1, month, day)
    return candidate


def _candidate_dates(text, ref):
    """Yield every date found in text (year inferred relative to ref)."""
    for m in _MONTH_DAY.finditer(text):
        year = int(m.group(3)) if m.group(3) else None
        yield _resolve_year(_MONTHS[m.group(1)[:3].lower()], int(m.group(2)), year, ref)
    for m in _DAY_MONTH.finditer(text):
        year = int(m.group(3)) if m.group(3) else None
        yield _resolve_year(_MONTHS[m.group(2)[:3].lower()], int(m.group(1)), year, ref)
    for m in _NUMERIC.finditer(text):
        year = int(m.group(3))
        if year < 100:
            year += 2000
        yield _make_date(year, int(m.group(1)), int(m.group(2)))
    for m in _ISO.finditer(text):
        yield _make_date(int(m.group(1)), int(m.group(2)), int(m.group(3)))


def extract_event_date(text, email_time=None):
    """Return the latest plausible date of the thing as a UTC ISO string, or None.

    Only dates from shortly before the email up to ~13 months after it are
    considered; the latest wins (check-out, return flight, rental return).

    Args:
        text: Email subject + body.
        email_time: UTC ISO sent time of the email (defaults to now).
    """
    if not text:
        return None
    try:
        ref = datetime.fromisoformat(email_time) if email_time else datetime.now(timezone.utc)
    except (ValueError, TypeError):
        ref = datetime.now(timezone.utc)
    if ref.tzinfo is None:
        ref = ref.replace(tzinfo=timezone.utc)
    earliest = ref - timedelta(days=_MAX_DAYS_BEFORE_EMAIL)
    latest = ref + timedelta(days=_MAX_DAYS_AFTER_EMAIL)
    best = None
    for dt in _candidate_dates(text, ref):
        if dt is None or dt < earliest or dt > latest:
            continue
        if best is None or dt > best:
            best = dt
    return best.isoformat() if best else None
